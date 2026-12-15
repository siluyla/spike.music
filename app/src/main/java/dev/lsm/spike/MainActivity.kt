package dev.lsm.spike

import android.Manifest
import android.content.ComponentName
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.lsm.spike.core.Session
import dev.lsm.spike.data.*
import dev.lsm.spike.playback.*
import dev.lsm.spike.ui.components.*
import dev.lsm.spike.ui.screens.*
import dev.lsm.spike.ui.theme.SpikeTheme

fun Track.toMediaItem(): MediaItem {
    val uri = Uri.parse(streamUrl)
    return MediaItem.Builder().setMediaId(id).setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setArtist(artist)
                .setArtworkUri(artworkUrl?.let(Uri::parse)).build()
        )
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .build()
}

private val destinations = listOf(
    "Home" to Icons.Home,
    "Search" to Icons.Search,
    "Library" to Icons.Library,
    "Servers" to Icons.Server
)

@Composable
private fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        destinations.forEachIndexed { index, (label, icon) ->
            NavigationBarItem(
                selected = selected == index,
                onClick = { onSelect(index) },
                icon = { Icon(icon, contentDescription = null) },
                label = { Text(label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                )
            )
        }
    }
}

@UnstableApi
class MainActivity : ComponentActivity() {
    private lateinit var future: ListenableFuture<MediaController>
    private var player by mutableStateOf<MediaController?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Session.init(this)
        ServerStore.activate(this)?.let { Session.add(it) }
        Session.autoplayEnabled = Session.PlaybackSettings.autoplayEnabled(this)
        Session.add("App opened · server=${Session.base.ifEmpty { "none" }}")
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 37) add("android.permission.ACCESS_LOCAL_NETWORK")
        }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), 1)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            runCatching { future.get() }
                .onSuccess { player = it }
                .onFailure {
                    Session.add("Media controller failed: ${it.message ?: it.javaClass.simpleName}")
                }
        }, { runOnUiThread(it) })
        setContent { SpikeTheme { App() } }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Composable
    private fun App() {
        var tab by remember { mutableIntStateOf(if (Session.base.isEmpty()) 3 else 0) }
        var expanded by remember { mutableStateOf(false) }
        var autoplayEnabled by remember { mutableStateOf(Session.autoplayEnabled) }
        val search = remember { SearchState() }
        val searchScope = rememberCoroutineScope()
        BackHandler(expanded) { expanded = false }
        val p = player
        val playback = rememberPlaybackUiState(p)

        SharedTransitionLayout(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = expanded && p != null,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    if (targetState) {
                        (slideInVertically(tween(360, easing = FastOutSlowInEasing)) { it } +
                            fadeIn(tween(180))) togetherWith fadeOut(tween(140))
                    } else {
                        fadeIn(tween(180)) togetherWith
                            (slideOutVertically(tween(300, easing = FastOutSlowInEasing)) { it } +
                                fadeOut(tween(180)))
                    }
                },
                label = "player-expand"
            ) { showPlayer ->
                if (showPlayer && p != null) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        PlayerScreen(
                            player = p,
                            playback = playback,
                            autoplayEnabled = autoplayEnabled,
                            onAutoplayChange = {
                                autoplayEnabled = it
                                Session.PlaybackSettings.setAutoplayEnabled(this@MainActivity, it)
                            },
                            onClose = { expanded = false },
                            sharedScope = this@SharedTransitionLayout,
                            animatedScope = this@AnimatedContent
                        )
                    }
                } else {
                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        bottomBar = {
                            Column {
                                AnimatedVisibility(
                                    visible = p != null && playback.hasMedia,
                                    enter = fadeIn(tween(160)) +
                                        slideInVertically(tween(240)) { it / 2 },
                                    exit = fadeOut(tween(100)) +
                                        slideOutVertically(tween(140)) { it / 2 }
                                ) {
                                    p?.let {
                                        MiniPlayer(
                                            player = it,
                                            playback = playback,
                                            onExpand = { expanded = true },
                                            sharedScope = this@SharedTransitionLayout,
                                            animatedScope = this@AnimatedContent
                                        )
                                    }
                                }
                                BottomBar(tab) { tab = it }
                            }
                        }
                    ) { padding ->
                        Box(Modifier.padding(padding)) {
                            AnimatedContent(
                                targetState = tab,
                                transitionSpec = {
                                    val direction = if (targetState > initialState) 1 else -1
                                    (fadeIn(tween(160)) +
                                        slideInHorizontally(tween(220)) { it / 24 * direction }) togetherWith
                                        (fadeOut(tween(100)) +
                                            slideOutHorizontally(tween(160)) { -it / 24 * direction })
                                },
                                label = "main-navigation"
                            ) { destination ->
                                when (destination) {
                                    0 -> HomeScreen(
                                        p, playback, { tab = 1 }, { tab = 3 },
                                        onOpenPlayer = { expanded = true }
                                    )
                                    1 -> SearchScreen(search, p, searchScope)
                                    2 -> LibraryScreen(p)
                                    else -> ServersScreen(
                                        onSwitch = {
                                            NodeLink.forget()
                                            player?.stop()
                                            player?.clearMediaItems()
                                            // Drop in-flight searches too: their results belong to
                                            // the previous server and must not reappear.
                                            search.invalidate()
                                            search.results = emptyList()
                                            search.message = ""
                                            search.hasSearched = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        MediaController.releaseFuture(future)
        super.onDestroy()
    }
}
