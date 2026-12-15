package dev.lsm.spike.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.lsm.spike.MainActivity
import dev.lsm.spike.core.Session
import dev.lsm.spike.core.clampQueueIndex
import dev.lsm.spike.core.queueWindow
import dev.lsm.spike.core.selectAutoplayCandidate
import dev.lsm.spike.data.*
import dev.lsm.spike.toMediaItem
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

@UnstableApi
private object AudioCache {
    private var cache: SimpleCache? = null

    @Synchronized
    fun get(context: Context): SimpleCache = cache ?: SimpleCache(
        File(context.cacheDir, "audio"),
        LeastRecentlyUsedCacheEvictor(256L * 1024 * 1024),
        StandaloneDatabaseProvider(context.applicationContext)
    ).also { cache = it }

    /** Frees the folder lock so the service can be recreated without crashing. */
    @Synchronized
    fun release() {
        runCatching { cache?.release() }
        cache = null
    }
}

@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var cache: SimpleCache
    private var playerInitialized = false

    @Volatile private var stopped = false
    private var failures = 0
    private var autoplayInFlight = false
    private var autoplayJob: Job? = null
    private var autoplayAttempts = 0
    private var retryToken = 0

    /** Recently auto-queued ids; helps the radio drift instead of looping two songs. */
    private val recentAutoplay = ArrayDeque<String>()

    private val serviceIo = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("queue", MODE_PRIVATE) }
    private val persistSeek = Runnable { if (!stopped && playerInitialized) persist() }

    override fun onCreate() {
        super.onCreate()
        Session.init(this)
        ServerStore.activate(this)?.let { Session.add(it) }
        Session.autoplayEnabled = Session.PlaybackSettings.autoplayEnabled(this)
        Session.add("Playback service started · server=${Session.base.ifEmpty { "none" }}")

        val http = DefaultHttpDataSource.Factory().setReadTimeoutMs(30_000)
        val authed = ResolvingDataSource.Factory(http) { spec ->
            // Only send the password to the configured server.
            val connection = Session.connection
            val target = if (spec.uri.scheme != "lsm") spec else try {
                val reference = spec.uri.getQueryParameter("q")
                    ?: throw java.io.IOException("Missing track reference")
                spec.withUri(Uri.parse(NodeLink.resolve(reference, connection)))
            } catch (e: java.io.IOException) {
                throw e
            } catch (e: Exception) {
                throw java.io.IOException(e.message)
            }
            if (target.uri.toString().startsWith(Session.base + "/"))
                target.withRequestHeaders(mapOf("Authorization" to Session.password))
            else target
        }
        cache = runCatching { AudioCache.get(this) }.getOrElse { error ->
            // A cache left behind by a killed process can occasionally fail to open. Reset it
            // rather than crashing the playback service at startup.
            Session.add("Audio cache reset: ${error.message ?: error.javaClass.simpleName}")
            AudioCache.release()
            runCatching { File(cacheDir, "audio").deleteRecursively() }
            AudioCache.get(this)
        }
        val key = CacheKeyFactory { Session.base + "|" + it.uri }
        val cached = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(authed)
            .setCacheKeyFactory(key).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(cached))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        playerInitialized = true

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                item?.let {
                    Session.add("Now: ${it.mediaMetadata.title} — ${it.mediaMetadata.artist}")
                }
                consecutiveReset()
                handler.post { if (!stopped) pruneQueue() }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    failures = 0
                    autoplayAttempts = 0
                    var line = "READY duration=${player.duration / 1000}s " +
                        "position=${player.currentPosition / 1000}s seekable=${player.isCurrentMediaItemSeekable}"
                    if (Session.seekStartedAt > 0) {
                        line += " seekTook=${SystemClock.elapsedRealtime() - Session.seekStartedAt}ms"
                        Session.seekStartedAt = 0
                    }
                    Session.add(line)
                }
                if (state == Player.STATE_ENDED) {
                    Session.add("ENDED queue")
                    maybeAutoplay("track ended")
                }
            }

            override fun onPositionDiscontinuity(
                old: Player.PositionInfo, new: Player.PositionInfo, reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
                    Session.add("FINISHED: ${old.mediaItem?.mediaMetadata?.title}")
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    handler.removeCallbacks(persistSeek)
                    handler.postDelayed(persistSeek, 250)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val status = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                NodeLink.forget()
                Session.add(
                    "PLAYER ERROR ${error.errorCodeName} ${status ?: ""} " +
                        (error.message?.take(160) ?: "")
                )
                // A half-cached file may not match what the server now sends.
                player.currentMediaItem?.localConfiguration?.uri?.let {
                    runCatching { cache.removeResource(Session.base + "|" + it) }
                }
                // Skip broken tracks. After repeated failures, wait and let autoplay try fresh music.
                if (++failures < 4) {
                    if (player.hasNextMediaItem()) {
                        player.seekToNextMediaItem()
                        player.prepare()
                    } else if (Session.autoplayEnabled) {
                        maybeAutoplay("error recovery")
                    }
                } else {
                    failures = 0
                    Session.add("Playback failing repeatedly; retrying autoplay in 20s")
                    handler.postDelayed({ if (!stopped) maybeAutoplay("recovery retry") }, 20_000)
                }
            }
        })

        restore()
        player.addListener(object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED
                    )
                ) persist()
            }
        })

        val saver = object : Runnable {
            override fun run() {
                if (player.isPlaying) persist()
                handler.postDelayed(this, 10_000)
            }
        }
        handler.postDelayed(saver, 10_000)

        // Prefetch the next radio track shortly before the current one ends, so autoplay
        // is seamless instead of waiting for STATE_ENDED and a fresh network round-trip.
        val radioTicker = object : Runnable {
            override fun run() {
                if (stopped) return
                if (Session.autoplayEnabled &&
                    player.isPlaying &&
                    player.repeatMode == Player.REPEAT_MODE_OFF &&
                    !player.hasNextMediaItem()
                ) {
                    val duration = player.duration
                    val remaining = duration - player.currentPosition
                    if (duration > 0 && remaining >= 0 && remaining <= 45_000) {
                        maybeAutoplay("prefetch")
                    }
                }
                handler.postDelayed(this, 3_000)
            }
        }
        handler.postDelayed(radioTicker, 3_000)

        player.addListener(object : Player.Listener {
            private var logged: String? = null
            override fun onEvents(p: Player, events: Player.Events) {
                val song = p.currentMediaItem?.toSong() ?: return
                if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) logged = null
                if (!p.isPlaying || logged == song.id) return
                logged = song.id
                serviceIo.launch {
                    runCatching {
                        val dao = Library.dao(this@PlaybackService)
                        dao.add(song)
                        dao.log(Play(song.id, System.currentTimeMillis()))
                    }
                }
            }
        })

        session = MediaSession.Builder(this, player)
            .setSessionActivity(PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE))
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: List<MediaItem>
                ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { item ->
                        val uri = item.requestMetadata.mediaUri ?: item.localConfiguration?.uri
                        if (uri == null) item else item.buildUpon().setUri(uri).build()
                    })
            })
            .build()
    }

    // ------------------------------------------------------------------ autoplay

    private fun consecutiveReset() {
        // A real transition means the previous item is behind us; attempt counters start over.
        autoplayAttempts = 0
    }

    /**
     * Endless radio. Called at the end of the queue, shortly before a track ends, and after
     * playback errors. It never gives up while the user is still playing: when every search
     * result has been heard it recycles the least recently played one.
     */
    private fun maybeAutoplay(reason: String) {
        if (stopped || !Session.autoplayEnabled || autoplayInFlight) return
        val p = player
        if (p.mediaItemCount == 0) return
        if (p.repeatMode != Player.REPEAT_MODE_OFF) return
        // While a track is still playing we only prefetch when nothing is queued next.
        if (p.playbackState != Player.STATE_ENDED && p.hasNextMediaItem()) return

        val current = p.currentMediaItem ?: return
        val currentId = current.mediaId
        val artist = current.mediaMetadata.artist?.toString()?.trim().orEmpty()
        val title = current.mediaMetadata.title?.toString()?.trim().orEmpty()
        if (artist.isEmpty() && title.isEmpty()) {
            // Better to keep playing something than to stop the radio because metadata is thin.
            Session.add("AUTOPLAY current track has no metadata; using a generic seed")
        }

        val upcoming = HashSet<String>()
        for (i in p.currentMediaItemIndex + 1 until p.mediaItemCount) {
            upcoming.add(p.getMediaItemAt(i).mediaId)
        }
        val played = synchronized(recentAutoplay) { recentAutoplay.toList() }
        val connection = Session.connection

        autoplayInFlight = true
        Session.add("AUTOPLAY ($reason) finding music like $artist/$title")
        autoplayJob = serviceIo.launch {
            val result = try {
                Result.success(
                    withTimeout(35_000) {
                        pickNextTrack(artist, title, currentId, upcoming, played, connection)
                    }
                )
            } catch (error: TimeoutCancellationException) {
                Result.failure(error)
            } catch (error: CancellationException) {
                handler.post { if (!stopped) autoplayInFlight = false }
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
            handler.post {
                autoplayInFlight = false
                if (stopped || !Session.autoplayEnabled) return@post
                if (Session.connection != connection) return@post
                if (p.currentMediaItem?.mediaId != currentId) return@post
                result.onSuccess { next ->
                    if (next == null) {
                        Session.add("AUTOPLAY found nothing suitable")
                        scheduleAutoplayRetry()
                    } else {
                        addAutoplayTrack(p, next)
                    }
                }.onFailure { error ->
                    Session.add("AUTOPLAY failed: ${error.message ?: error.javaClass.simpleName}")
                    scheduleAutoplayRetry()
                }
            }
        }
    }

    /** Tries artist, track, and mix searches until something fresh appears. */
    internal suspend fun pickNextTrack(
        artist: String,
        title: String,
        currentId: String,
        upcoming: Set<String>,
        played: List<String>,
        connection: dev.lsm.spike.core.ServerConnection = Session.connection,
        random: Random = Random.Default
    ): Track? {
        val seeds = ArrayList<String>()
        if (artist.isNotEmpty()) {
            seeds.add(artist)
            if (played.size % 3 == 2) seeds.add("$artist mix")
            if (title.isNotEmpty()) seeds.add("$artist $title")
        }
        if (title.isNotEmpty()) seeds.add("$title radio")
        if (title.isNotEmpty()) seeds.add(title)
        if (seeds.isEmpty()) seeds.add("music")

        val pool = LinkedHashMap<String, Track>()
        for (seed in seeds.distinct()) {
            val results = try {
                withTimeout(8_000) { NodeLink.search(seed, 25, connection) }
            } catch (error: TimeoutCancellationException) {
                if (!currentCoroutineContext().isActive) throw error
                Session.add("AUTOPLAY search timed out for seed: ${seed.take(60)}")
                continue
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Session.add("AUTOPLAY search failed: ${error.message ?: error.javaClass.simpleName}")
                continue
            }
            val usable = results.filter { it.isGoodRadioTrack() && it.id != currentId }
            if (usable.isEmpty()) continue
            usable.forEach { pool.putIfAbsent(it.id, it) }
            val selected = selectAutoplayCandidate(usable, Track::id, currentId, upcoming, played, random)
            if (selected != null && selected.id !in played) return selected
        }

        return selectAutoplayCandidate(pool.values.toList(), Track::id, currentId, upcoming, played, random)
    }

    private fun Track.isGoodRadioTrack(): Boolean =
        durationMs <= 0 || durationMs in 30_000..1_800_000

    private fun addAutoplayTrack(p: Player, track: Track) {
        runCatching {
            if (track.id == p.currentMediaItem?.mediaId ||
                (0 until p.mediaItemCount).any { p.getMediaItemAt(it).mediaId == track.id }
            ) {
                Session.add("AUTOPLAY skipped already queued track ${track.id}")
                scheduleAutoplayRetry()
                return
            }
            val needsStart = p.playbackState == Player.STATE_ENDED ||
                p.playbackState == Player.STATE_IDLE
            p.addMediaItem(track.toMediaItem())
            synchronized(recentAutoplay) {
                recentAutoplay.addLast(track.id)
                while (recentAutoplay.size > 60) recentAutoplay.removeFirst()
            }
            autoplayAttempts = 0
            if (needsStart) {
                p.seekToNextMediaItem()
                p.prepare()
                p.play()
            }
            Session.add("AUTOPLAY ∞ ${track.title} — ${track.artist}")
        }.onFailure {
            val where = it.stackTrace.firstOrNull()
                ?.let { f -> " @ ${f.className.substringAfterLast('.')}.${f.methodName}" }
                .orEmpty()
            Session.add(
                "AUTOPLAY could not queue track: " +
                    "${it.message ?: it.javaClass.simpleName}$where".take(240)
            )
            scheduleAutoplayRetry()
        }
    }

    private fun scheduleAutoplayRetry() {
        if (stopped || !Session.autoplayEnabled) return
        if (player.playbackState != Player.STATE_ENDED) return
        val attempt = ++autoplayAttempts
        val delayMs = (8_000L * attempt.coerceAtMost(4)).coerceAtMost(30_000L)
        if (attempt <= 3 || attempt % 10 == 0) {
            Session.add("AUTOPLAY retry #$attempt in ${delayMs / 1000}s")
        }
        val token = ++retryToken
        handler.postDelayed({
            if (!stopped && token == retryToken) maybeAutoplay("retry $attempt")
        }, delayMs)
    }

    /**
     * Keeps the timeline small while playing forever. Without this an endless queue would
     * eventually make persistence, the UI state snapshot, and media notifications crawl.
     */
    private fun pruneQueue() {
        val index = player.currentMediaItemIndex
        if (index < 30 || player.mediaItemCount < 60) return
        val cut = index - 20
        if (cut <= 0) return
        runCatching {
            player.removeMediaItems(0, cut)
            Session.add("Queue pruned to ${player.mediaItemCount} items")
        }
    }

    // --------------------------------------------------------------- persistence

    private fun persist() {
        val p = player
        val count = p.mediaItemCount
        if (count == 0) {
            prefs.edit().clear().apply()
            return
        }
        // Store a window around the current item, never a timeline that grows without bound.
        val window = queueWindow(count, p.currentMediaItemIndex)
        val currentPosition = p.currentPosition.coerceAtLeast(0L)
        val repeatMode = p.repeatMode
        val shuffleEnabled = p.shuffleModeEnabled
        val items = JSONArray()
        for (i in window.first until window.lastExclusive) {
            val item = p.getMediaItemAt(i)
            val meta = item.mediaMetadata
            items.put(
                JSONObject().put("id", item.mediaId).put("title", meta.title).put("artist", meta.artist)
                    .put("art", meta.artworkUri?.toString())
                    .put("url", item.localConfiguration?.uri?.toString())
            )
        }
        prefs.edit().putString("items", items.toString())
            .putInt("index", window.currentIndex - window.first)
            .putLong("position", currentPosition).putInt("repeat", repeatMode)
            .putBoolean("shuffle", shuffleEnabled).apply()
    }

    /** Restores the queue without preparing, so nothing plays or loads until asked. */
    private fun restore() = runCatching {
        val array = JSONArray(prefs.getString("items", "[]"))
        if (array.length() == 0) return@runCatching
        val items = List(array.length()) { i ->
            val o = array.getJSONObject(i)
            val urlText = o.optString("url")
            if (urlText.isBlank() || urlText == "null") return@List null
            val url = Uri.parse(urlText)
            val art = o.optString("art").takeIf { it.isNotBlank() && it != "null" }
            MediaItem.Builder().setUri(url).setMediaId(o.optString("id"))
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(url).build())
                .setMediaMetadata(
                    MediaMetadata.Builder().setTitle(o.optString("title"))
                        .setArtist(o.optString("artist"))
                        .setArtworkUri(art?.let(Uri::parse)).build()
                )
                .build()
        }.filterNotNull()
        if (items.isEmpty()) return@runCatching
        val index = clampQueueIndex(prefs.getInt("index", 0), items.size)
        player.setMediaItems(items, index, prefs.getLong("position", 0))
        player.repeatMode = prefs.getInt("repeat", Player.REPEAT_MODE_OFF)
        player.shuffleModeEnabled = prefs.getBoolean("shuffle", false)
        Session.add("Queue restored: ${items.size} items at #$index")
    }.onFailure {
        Session.add("Queue restore skipped: ${it.message ?: it.javaClass.simpleName}")
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!stopped) {
            val playing = runCatching { player.isPlaying }.getOrDefault(false)
            Session.add("Task removed · playing=$playing")
            if (!playing) stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stopped = true
        Session.add("Playback service stopped")
        retryToken++
        handler.removeCallbacksAndMessages(null)
        if (playerInitialized) runCatching { persist() }
        serviceIo.cancel()
        autoplayJob?.cancel()
        autoplayJob = null
        session?.let { runCatching { it.release() } }
        session = null
        if (playerInitialized) {
            runCatching { player.release() }
            playerInitialized = false
        }
        AudioCache.release()
        super.onDestroy()
    }
}
