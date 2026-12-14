package dev.lsm.spike.data

import dev.lsm.spike.core.Session
import dev.lsm.spike.core.ServerConnection
import android.net.Uri
import android.os.SystemClock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Track(
    val title: String, val source: String, val streamUrl: String,
    val artist: String, val durationMs: Long, val artworkUrl: String?, val id: String
)

/** Blocking calls: run off the main thread. */
object NodeLink {
    private const val MAX_CACHED_STREAMS = 512
    private val streams = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile private var readyBase = ""
    @Volatile private var readyAt = 0L

    private fun get(path: String, connection: ServerConnection): JSONObject {
        val started = SystemClock.elapsedRealtime()
        val c = URL(connection.base + path).openConnection() as HttpURLConnection
        c.setRequestProperty("Authorization", connection.password)
        c.connectTimeout = connection.timeoutMs
        c.readTimeout = 30_000
        c.instanceFollowRedirects = false
        try {
            val code = c.responseCode
            check(code != 401 && code != 403) { "Wrong password" }
            check(code == 200) { "HTTP $code from ${path.substringBefore('?')}" }
            Session.add("HTTP 200 ${path.substringBefore('?')} (${SystemClock.elapsedRealtime() - started}ms)")
            return JSONObject(c.inputStream.bufferedReader().readText())
        } catch (e: Exception) {
            Session.add("HTTP failed ${path.substringBefore('?')}: ${e.message ?: e.javaClass.simpleName}")
            throw e
        } finally {
            c.disconnect()
        }
    }

    private fun nodeLinkInfo(connection: ServerConnection): JSONObject {
        val info = get("/v4/info", connection)
        check(info.optBoolean("isNodelink")) { "Only NodeLink servers are supported." }
        return info
    }

    /** NodeLink must have /v4/loadstream enabled for playback. */
    private fun hasLoadStream(connection: ServerConnection): Boolean {
        val c = URL(connection.base + "/v4/loadstream").openConnection() as HttpURLConnection
        c.setRequestProperty("Authorization", connection.password)
        c.connectTimeout = connection.timeoutMs
        c.readTimeout = connection.timeoutMs
        c.instanceFollowRedirects = false
        return try { c.responseCode != 404 } finally { c.disconnect() }
    }

    fun forget() {
        streams.clear()
        readyBase = ""
        readyAt = 0L
    }

    /**
     * Checks the server capabilities once per session instead of on every search. Without this
     * each autoplay seed costs two extra round-trips, which can make a prefetch miss the end of
     * the track on a slow connection.
     */
    private fun ensureReady(connection: ServerConnection) {
        val base = connection.base
        val now = SystemClock.elapsedRealtime()
        if (base.isNotEmpty() && base == readyBase && now - readyAt < 5 * 60_000) return
        nodeLinkInfo(connection)
        check(hasLoadStream(connection)) { "Enable /v4/loadstream on the NodeLink server." }
        readyBase = base
        readyAt = now
    }

    private fun streamUrl(encoded: String, connection: ServerConnection) =
        "${connection.base}/v4/loadstream?format=passthrough&encodedTrack=" + enc(encoded)

    /** Turns a server-independent track reference into a stream on the active server. */
    fun resolve(ref: String): String = resolve(ref, Session.connection)

    fun resolve(ref: String, connection: ServerConnection): String {
        val key = connection.base + "|" + ref
        streams[key]?.let { return it }
        val started = SystemClock.elapsedRealtime()
        val result = get("/v4/loadtracks?identifier=" + enc(ref), connection)
        val data = when (result.getString("loadType")) {
            "track" -> result.getJSONObject("data")
            "search" -> result.getJSONArray("data").getJSONObject(0)
            else -> throw java.io.IOException("Track not available on this server")
        }
        Session.add("Resolved track (${SystemClock.elapsedRealtime() - started}ms)")
        val resolved = streamUrl(data.getString("encoded"), connection)
        if (streams.size >= MAX_CACHED_STREAMS) streams.clear()
        return streams.putIfAbsent(key, resolved) ?: resolved
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** End to end: server info, a search, then the first bytes of real audio. */
    fun test(): String {
        val connection = Session.connection
        Session.add("Testing server ${connection.base}")
        val info = nodeLinkInfo(connection)
        val version = info.optJSONObject("version")?.optString("semver")
        val track = search("test", 1, connection).firstOrNull()
            ?: error("NodeLink $version: no playable result")
        val reference = Uri.parse(track.streamUrl).getQueryParameter("q")
            ?: error("NodeLink $version: malformed stream reference")
        val c = URL(resolve(reference, connection)).openConnection() as HttpURLConnection
        try {
            c.setRequestProperty("Authorization", connection.password)
            c.setRequestProperty("Range", "bytes=0-4095")
            c.connectTimeout = connection.timeoutMs
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            check(c.responseCode == 200 || c.responseCode == 206) {
                "NodeLink $version: search works, audio failed (HTTP ${c.responseCode})"
            }
            Session.add("Audio stream HTTP ${c.responseCode} · NodeLink $version")
        } finally {
            c.disconnect()
        }
        return "OK: NodeLink $version can search and stream"
    }

    fun search(query: String, limit: Int): List<Track> = search(query, limit, Session.connection)

    private fun search(query: String, limit: Int, connection: ServerConnection): List<Track> {
        val started = SystemClock.elapsedRealtime()
        ensureReady(connection)
        val id = if (query.startsWith("http")) query else "ytsearch:$query"
        val result = get("/v4/loadtracks?identifier=" + enc(id), connection)
        val items = when (val type = result.getString("loadType")) {
            "track" -> listOf(result.getJSONObject("data"))
            "search" -> result.getJSONArray("data").let { a -> List(a.length()) { a.getJSONObject(it) } }
            "playlist" -> result.getJSONObject("data").getJSONArray("tracks")
                .let { a -> List(a.length()) { a.getJSONObject(it) } }
            "empty" -> emptyList()
            else -> error("loadType $type: " + result.optJSONObject("data")?.optString("message"))
        }
        val tracks = items.mapNotNull { item ->
            val info = item.getJSONObject("info")
            val source = info.getString("sourceName")
            if (info.optBoolean("isStream")) return@mapNotNull null
            val identifier = info.getString("identifier")
            val ref = if (info.isNull("uri")) identifier else info.getString("uri")
            val key = connection.base + "|" + ref
            if (streams.size >= MAX_CACHED_STREAMS && !streams.containsKey(key)) streams.clear()
            streams[key] = streamUrl(item.getString("encoded"), connection)
            Track(info.getString("title"), source, "lsm://track?q=" + enc(ref), info.optString("author"),
                info.optLong("length"), if (info.isNull("artworkUrl")) null else info.optString("artworkUrl"),
                "$source:$identifier")
        }.take(limit)
        Session.add(
            "Search \"${query.take(60)}\" → ${tracks.size} tracks " +
                "(${SystemClock.elapsedRealtime() - started}ms)"
        )
        return tracks
    }
}
