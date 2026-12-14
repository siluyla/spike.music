package dev.lsm.spike.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import dev.lsm.spike.core.time
import dev.lsm.spike.data.*
import dev.lsm.spike.playback.*
import dev.lsm.spike.ui.components.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
private fun rememberPlayerPosition(player: Player, isPlaying: Boolean): Long {
    var position by remember(player) {
        mutableLongStateOf(player.currentPosition.coerceAtLeast(0L))
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                position = player.currentPosition.coerceAtLeast(0L)
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player, isPlaying) {
        while (isPlaying) {
            delay(500)
            position = player.currentPosition.coerceAtLeast(0L)
        }
    }
    return position
}

@Composable
private fun MiniPlayerProgress(player: Player, playback: PlaybackUiState) {
    val position = rememberPlayerPosition(player, playback.isPlaying)
    val fraction = if (playback.durationMs > 0) {
        (position.toFloat() / playback.durationMs).coerceIn(0f, 1f)
    } else 0f
    val animatedFraction by animateFloatAsState(fraction, tween(280), label = "mini-player-progress")

    Box(
        Modifier.fillMaxWidth().height(2.dp)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.24f))
    ) {
        Box(
            Modifier.fillMaxWidth(animatedFraction).fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}

@Composable
private fun PlayerSeekControls(player: Player, playback: PlaybackUiState) {
    val position = rememberPlayerPosition(player, playback.isPlaying)
    var scrub by remember(playback.title) { mutableStateOf<Float?>(null) }
    val duration = playback.durationMs

    Column(Modifier.appear(3), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SeekBar(
            value = scrub ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
            onValueChange = { scrub = it },
            onValueChangeFinished = {
                scrub?.let { player.seekTo((it * duration).toLong()) }
                scrub = null
            },
            enabled = playback.isSeekable && duration > 0
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                time(scrub?.let { (it * duration).toLong() } ?: position),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                time(duration),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MiniPlayerButton(player: Player, playback: PlaybackUiState) {
    IconButton(
        onClick = { if (playback.isPlaying) player.pause() else player.play() },
        modifier = Modifier.size(44.dp)
    ) {
        if (playback.isBuffering) {
            CircularProgressIndicator(
                Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onSurface
            )
        } else {
            PlayPauseIcon(playback.isPlaying, Modifier.size(28.dp))
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MiniPlayer(
    player: Player,
    playback: PlaybackUiState,
    onExpand: () -> Unit,
    sharedScope: SharedTransitionScope,
    animatedScope: AnimatedVisibilityScope
) {
    val dao = Library.dao(LocalContext.current)
    val scope = rememberCoroutineScope()
    val song = player.currentMediaItem?.toSong()
    val liked by remember(song?.id) { dao.isLiked(song?.id ?: "") }.collectAsState(0)
    val likeScale by animateFloatAsState(
        if (liked > 0) 1.18f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "mini-like-scale"
    )

    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onExpand)
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                with(sharedScope) {
                    Artwork(
                        playback.artworkUrl,
                        Modifier.size(44.dp).sharedBounds(
                            rememberSharedContentState(key = "player-artwork"),
                            animatedVisibilityScope = animatedScope
                        ),
                        RoundedCornerShape(4.dp),
                        playback.title
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    AnimatedContent(
                        targetState = playback.title.ifBlank { "Nothing playing" },
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(110)) },
                        label = "mini-title"
                    ) { title ->
                        Text(
                            title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                    AnimatedContent(
                        targetState = playback.artist.ifBlank { "Unknown artist" },
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(110)) },
                        label = "mini-artist"
                    ) { artist ->
                        Text(
                            artist,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (song != null) {
                    IconButton(
                        onClick = {
                            scope.launch {
                                dao.add(song)
                                dao.setLiked(song.id, if (liked > 0) null else System.currentTimeMillis())
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Heart,
                            contentDescription = if (liked > 0) "Unlike" else "Like",
                            tint = if (liked > 0) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp).graphicsLayer {
                                scaleX = likeScale
                                scaleY = likeScale
                            }
                        )
                    }
                }
                MiniPlayerButton(player, playback)
            }
            MiniPlayerProgress(player, playback)
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun PlayerScreen(
    player: Player,
    playback: PlaybackUiState,
    autoplayEnabled: Boolean,
    onAutoplayChange: (Boolean) -> Unit,
    onClose: () -> Unit,
    sharedScope: SharedTransitionScope,
    animatedScope: AnimatedVisibilityScope
) {
    var picking by remember { mutableStateOf<Song?>(null) }
    var menu by remember { mutableStateOf(false) }
    val dao = Library.dao(LocalContext.current)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val song = player.currentMediaItem?.toSong()
    val liked by remember(song?.id) { dao.isLiked(song?.id ?: "") }.collectAsState(0)
    val likeColor by animateColorAsState(
        if (liked > 0) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        tween(180),
        label = "like-color"
    )
    val likeScale by animateFloatAsState(
        if (liked > 0) 1.08f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh),
        label = "like-scale"
    )
    val tint = MaterialTheme.colorScheme.primaryContainer
    val shuffleTint by animateColorAsState(
        targetValue = if (playback.shuffleEnabled) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "shuffle-tint"
    )
    val repeatTint by animateColorAsState(
        targetValue = if (playback.repeatMode != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "repeat-tint"
    )
    // Key rows by media id (with an occurrence suffix for duplicates) so pruning or
    // reordering the timeline does not recreate every row and replay its animation.
    val queueKeys = remember(playback.queue) {
        val seen = HashMap<String, Int>()
        playback.queue.map { item ->
            val base = item.id.ifBlank { "${item.title}\u0000${item.artist}" }
            val occurrence = (seen[base] ?: 0) + 1
            seen[base] = occurrence
            if (occurrence == 1) base else "$base#$occurrence"
        }
    }
    fun clearUpcoming() {
        val current = player.currentMediaItemIndex
        if (current < 0 || current >= player.mediaItemCount - 1) return
        player.removeMediaItems(current + 1, player.mediaItemCount)
    }
    picking?.let { PlaylistPicker(it) { picking = null } }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                listOf(
                    tint.copy(alpha = 0.85f),
                    tint.copy(alpha = 0.35f),
                    MaterialTheme.colorScheme.background
                ),
                endY = 1400f
            )
        ).safeDrawingPadding(),
        contentPadding = PaddingValues(start = 24.dp, top = 4.dp, end = 24.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().height(48.dp).appear(0),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Down, contentDescription = "Close player")
                }
                Text(
                    "NOW PLAYING",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                IconButton(
                    onClick = {
                        scope.launch {
                            val target = listState.layoutInfo.totalItemsCount - playback.queue.size - 1
                            if (target > 0) listState.animateScrollToItem(target)
                        }
                    },
                    enabled = playback.queue.isNotEmpty()
                ) {
                    Icon(Icons.Queue, contentDescription = "Jump to queue")
                }
            }
        }

        if (!playback.hasMedia) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 60.dp).appear(1),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Artwork(null, Modifier.size(180.dp), RoundedCornerShape(24.dp))
                    Spacer(Modifier.height(4.dp))
                    Text("Nothing playing", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Search for a song to start listening.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            item {
                Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                    with(sharedScope) {
                        Artwork(
                            playback.artworkUrl,
                            Modifier.fillMaxSize().padding(horizontal = 4.dp).sharedBounds(
                                rememberSharedContentState(key = "player-artwork"),
                                animatedVisibilityScope = animatedScope
                            ),
                            RoundedCornerShape(8.dp),
                            playback.title
                        )
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().appear(2), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        AnimatedContent(
                            targetState = playback.title,
                            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
                            label = "player-title"
                        ) { title ->
                            Text(
                                title.ifBlank { "Unknown track" },
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.headlineSmall
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            playback.artist.ifBlank { "Unknown artist" },
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (song != null) {
                        IconButton(onClick = {
                            scope.launch {
                                dao.add(song)
                                dao.setLiked(song.id, if (liked > 0) null else System.currentTimeMillis())
                            }
                        }) {
                            Icon(
                                Icons.Heart,
                                contentDescription = if (liked > 0) "Unlike" else "Like",
                                tint = likeColor,
                                modifier = Modifier.graphicsLayer {
                                    scaleX = likeScale
                                    scaleY = likeScale
                                }
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.More, contentDescription = "More options")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Add to playlist") },
                                enabled = song != null,
                                onClick = { menu = false; picking = song }
                            )
                            DropdownMenuItem(
                                text = { Text("Clear upcoming") },
                                enabled = playback.currentIndex in 0 until playback.queue.lastIndex,
                                onClick = {
                                    clearUpcoming()
                                    menu = false
                                }
                            )
                        }
                    }
                }
            }

            if (playback.error != null) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth().appear(2),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Can't play this track",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            TextButton(onClick = { player.prepare(); player.play() }) { Text("Retry") }
                        }
                    }
                }
            }

            item {
                PlayerSeekControls(player, playback)
            }

            item {
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp).appear(4),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { player.shuffleModeEnabled = !playback.shuffleEnabled }) {
                        Icon(
                            Icons.Shuffle,
                            contentDescription = "Shuffle",
                            tint = shuffleTint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(onClick = {
                        if (player.currentPosition > 3_000) player.seekTo(0)
                        else if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
                    }) {
                        Icon(
                            Icons.Prev, contentDescription = "Previous",
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Box(
                        Modifier.size(60.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurface)
                            .scaleClick { if (playback.isPlaying) player.pause() else player.play() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (playback.isBuffering) {
                            CircularProgressIndicator(
                                Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.surface
                            )
                        } else {
                            PlayPauseIcon(
                                playback.isPlaying,
                                Modifier.size(30.dp),
                                tint = MaterialTheme.colorScheme.surface
                            )
                        }
                    }
                    IconButton(onClick = { player.seekToNextMediaItem() }) {
                        Icon(
                            Icons.Next, contentDescription = "Next",
                            tint = if (player.hasNextMediaItem()) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    IconButton(onClick = { player.repeatMode = (playback.repeatMode + 1) % 3 }) {
                        Icon(
                            if (playback.repeatMode == Player.REPEAT_MODE_ONE) Icons.RepeatOne else Icons.Repeat,
                            contentDescription = "Repeat mode",
                            tint = repeatTint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            item {
                Row(Modifier.fillMaxWidth().appear(5), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Autoplay", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (autoplayEnabled) "Similar songs keep playing when the queue ends"
                            else "Playback stops when the queue ends",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = autoplayEnabled, onCheckedChange = onAutoplayChange)
                }
            }

            item {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            item {
                Row(Modifier.fillMaxWidth().appear(6), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Queue", style = MaterialTheme.typography.titleLarge)
                        AnimatedContent(
                            targetState = playback.queue.size,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "queue-size"
                        ) { count ->
                            Text(
                                "$count tracks",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    TextButton(
                        enabled = playback.currentIndex in 0 until playback.queue.lastIndex,
                        onClick = { clearUpcoming() }
                    ) { Text("Clear") }
                }
            }

            itemsIndexed(
                playback.queue,
                key = { index, _ -> queueKeys.getOrElse(index) { "queue-$index" } }
            ) { index, item ->
                var itemMenu by remember(index, item.title) { mutableStateOf(false) }
                TrackRow(
                    title = item.title.ifBlank { "Unknown track" },
                    subtitle = item.artist.ifBlank { " " },
                    artworkUrl = item.artworkUrl,
                    selected = index == playback.currentIndex,
                    onClick = {
                        if (index in 0 until player.mediaItemCount) {
                            player.seekTo(index, 0)
                            player.prepare()
                            player.play()
                        }
                    },
                    modifier = Modifier.animateItem(),
                    trailing = {
                        Box {
                            IconButton(onClick = { itemMenu = true }) {
                                Icon(
                                    Icons.More, contentDescription = "Queue options",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(expanded = itemMenu, onDismissRequest = { itemMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Move up") },
                                    enabled = index > 0,
                                    onClick = {
                                        if (index in 1 until player.mediaItemCount) {
                                            runCatching { player.moveMediaItem(index, index - 1) }
                                        }
                                        itemMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Move down") },
                                    enabled = index < playback.queue.lastIndex,
                                    onClick = {
                                        if (index in 0 until player.mediaItemCount - 1) {
                                            runCatching { player.moveMediaItem(index, index + 1) }
                                        }
                                        itemMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Remove from queue") },
                                    enabled = index != playback.currentIndex,
                                    onClick = {
                                        if (index in 0 until player.mediaItemCount &&
                                            index != player.currentMediaItemIndex
                                        ) {
                                            runCatching { player.removeMediaItem(index) }
                                        }
                                        itemMenu = false
                                    }
                                )
                            }
                        }
                    }
                )
            }
        }
    }
}
