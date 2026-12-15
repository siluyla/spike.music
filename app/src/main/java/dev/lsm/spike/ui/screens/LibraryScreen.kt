package dev.lsm.spike.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import dev.lsm.spike.core.Session
import dev.lsm.spike.data.*
import dev.lsm.spike.playback.*
import dev.lsm.spike.toMediaItem
import dev.lsm.spike.ui.components.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Playlist name") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    if (name.isNotBlank()) onSave(name.trim())
                })
            )
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim()) }) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun PlaylistPicker(song: Song, onDismiss: () -> Unit) {
    val dao = Library.dao(LocalContext.current)
    val scope = rememberCoroutineScope()
    val lists by remember { dao.playlists() }.collectAsState(emptyList())
    var creating by remember { mutableStateOf(false) }

    suspend fun addTo(id: Long) {
        dao.add(song)
        dao.insert(Entry(id, song.id, System.currentTimeMillis()))
        onDismiss()
    }

    if (creating) {
        NameDialog("New playlist", "", onDismiss) { name ->
            scope.launch { addTo(dao.create(Playlist(name))) }
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Add to playlist") },
            text = {
                if (lists.isEmpty()) {
                    Text("Create a playlist to keep this track close.")
                } else {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(lists, key = { it.id }) { playlist ->
                            ListItem(
                                leadingContent = { Icon(Icons.Library, contentDescription = null) },
                                modifier = Modifier.clickable {
                                    scope.launch { addTo(playlist.id) }
                                },
                                colors = ListItemDefaults.colors(
                                    containerColor = Color.Transparent
                                )
                            ) { Text(playlist.name) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { creating = true }) { Text("New playlist") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
        )
    }
}

@Composable
private fun LibraryRow(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    icon: ImageVector,
    tint: Color,
    iconTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .scaleClick(onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(tint),
            contentAlignment = Alignment.Center
        ) {
            if (artworkUrl != null) {
                Artwork(artworkUrl, Modifier.fillMaxSize(), RoundedCornerShape(8.dp))
            } else {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(22.dp))
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

@Composable
fun LibraryScreen(player: Player?) {
    val dao = Library.dao(LocalContext.current)
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<String?>(null) }
    var list by remember { mutableStateOf<Playlist?>(null) }
    var naming by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var confirmingClearHistory by remember { mutableStateOf(false) }
    var historyError by remember { mutableStateOf<String?>(null) }
    val playlists by remember { dao.playlists() }.collectAsState(emptyList())
    val liked by remember { dao.liked() }.collectAsState(emptyList())
    val recent by remember { dao.recent() }.collectAsState(emptyList())
    val songs by remember(open) {
        when (open) {
            "Liked songs" -> dao.liked()
            "Recently played" -> dao.recent()
            else -> flowOf(emptyList())
        }
    }.collectAsState(emptyList())
    val playlistItems by remember(list?.id) {
        list?.let { dao.items(it.id) } ?: flowOf(emptyList())
    }.collectAsState(emptyList())
    BackHandler(open != null || list != null) { open = null; list = null }

    fun play(all: List<Song>, index: Int, shuffle: Boolean = false) {
        player?.run {
            shuffleModeEnabled = shuffle
            setMediaItems(all.map { it.toMediaItem() }, index, 0)
            prepare()
            play()
        }
    }

    if (naming) {
        NameDialog(if (list == null) "New playlist" else "Rename playlist",
            list?.name.orEmpty(), { naming = false }) { name ->
            scope.launch {
                val current = list
                if (current == null) dao.create(Playlist(name))
                else {
                    dao.rename(current.copy(name = name))
                    list = current.copy(name = name)
                }
                naming = false
            }
        }
    }
    if (confirmingDelete && list != null) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete playlist?") },
            text = { Text("“${list?.name}” and its saved tracks will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    val removed = list ?: return@TextButton
                    list = null
                    confirmingDelete = false
                    scope.launch { dao.clear(removed.id); dao.delete(removed) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") }
            }
        )
    }
    if (confirmingClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmingClearHistory = false },
            title = { Text("Clear listening history?") },
            text = { Text("Recently played and most played history will be removed. Likes and playlists will be kept.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmingClearHistory = false
                    scope.launch {
                        try {
                            dao.clearHistory()
                            historyError = null
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            historyError = "Could not clear listening history: " +
                                (error.message ?: error.javaClass.simpleName)
                        }
                    }
                }) { Text("Clear history", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingClearHistory = false }) { Text("Cancel") }
            }
        )
    }

    val currentSongs = when {
        list != null -> playlistItems.map { it.song }
        open != null -> songs
        else -> emptyList()
    }
    val destinationKey = list?.id?.let { "playlist:$it" } ?: open

    AnimatedContent(
        targetState = destinationKey,
        transitionSpec = {
            if (targetState != null) {
                (slideInHorizontally(tween(260)) { it / 4 } + fadeIn(tween(180))) togetherWith
                    (fadeOut(tween(120)))
            } else {
                (fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(240)) { it / 4 } + fadeOut(tween(160)))
            }
        },
        label = "library-content"
    ) { destination ->
        if (destination == null) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 24.dp)
            ) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp).appear(0),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Your Library",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.headlineMedium
                        )
                        IconButton(onClick = { naming = true }) {
                            Icon(Icons.Add, contentDescription = "Create playlist")
                        }
                    }
                }
                item {
                    LibraryRow(
                        "Liked Songs",
                        "${liked.size} songs",
                        null,
                        Icons.Heart,
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.onPrimary,
                        onClick = { open = "Liked songs" },
                        modifier = Modifier.appear(1)
                    )
                }
                item {
                    Column(Modifier.fillMaxWidth().appear(2)) {
                        LibraryRow(
                            "Recently played",
                            "${recent.size} songs",
                            recent.firstOrNull()?.artworkUrl,
                            Icons.Repeat,
                            MaterialTheme.colorScheme.surfaceContainerHighest,
                            MaterialTheme.colorScheme.onSurface,
                            onClick = { open = "Recently played" }
                        )
                        if (historyError != null) {
                            Text(
                                historyError.orEmpty(),
                                Modifier.padding(horizontal = 8.dp),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        TextButton(
                            onClick = { confirmingClearHistory = true },
                            enabled = recent.isNotEmpty()
                        ) { Text("Clear listening history") }
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp).appear(3),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Playlists", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { naming = true }) { Text("New") }
                    }
                }
                if (playlists.isEmpty()) {
                    item {
                        Text(
                            "Playlists you create will appear here.",
                            Modifier.padding(8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    itemsIndexed(playlists, key = { _, playlist -> playlist.id }) { index, playlist ->
                        LibraryRow(
                            playlist.name,
                            "Playlist",
                            null,
                            Icons.Library,
                            MaterialTheme.colorScheme.surfaceContainerHighest,
                            MaterialTheme.colorScheme.onSurface,
                            onClick = { list = playlist },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }
        } else {
            val title = list?.name ?: open.orEmpty()
            val artwork = currentSongs.firstOrNull()?.artworkUrl
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 28.dp)
            ) {
                item {
                    Row(
                        Modifier.fillMaxWidth().height(52.dp).appear(0),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { open = null; list = null }) {
                            Icon(Icons.Back, contentDescription = "Back to library")
                        }
                        Spacer(Modifier.weight(1f))
                        if (list != null) {
                            IconButton(onClick = { naming = true }) {
                                Icon(Icons.More, contentDescription = "Playlist options")
                            }
                        }
                    }
                }
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 8.dp).appear(1),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Artwork(artwork, Modifier.size(112.dp), RoundedCornerShape(12.dp), title)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    if (list != null) "PLAYLIST" else "COLLECTION",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    title,
                                    style = MaterialTheme.typography.headlineSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${currentSongs.size} tracks",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilledIconButton(
                                enabled = currentSongs.isNotEmpty(),
                                onClick = { play(currentSongs, 0) },
                                modifier = Modifier.size(56.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                )
                            ) {
                                Icon(
                                    Icons.Play, contentDescription = "Play",
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            IconButton(
                                enabled = currentSongs.isNotEmpty(),
                                onClick = {
                                    play(currentSongs, currentSongs.indices.random(), true)
                                }
                            ) {
                                Icon(
                                    Icons.Shuffle, contentDescription = "Shuffle",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (list != null) {
                                TextButton(onClick = { naming = true }) { Text("Rename") }
                                TextButton(onClick = { confirmingDelete = true }) {
                                    Text("Delete", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
                if (currentSongs.isEmpty()) {
                    item {
                        Text(
                            "Nothing here yet. Add tracks from Search.",
                            Modifier.padding(vertical = 24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                itemsIndexed(
                    currentSongs,
                    key = { index, song ->
                        (if (list != null) playlistItems.getOrNull(index)?.n else null)
                            ?: "song-${song.id}-$index"
                    }
                ) { index, song ->
                    val leading: (@Composable () -> Unit)? = if (list != null) {
                        {
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else null
                    TrackRow(
                        title = song.title,
                        subtitle = song.artist,
                        artworkUrl = song.artworkUrl,
                        onClick = { play(currentSongs, index) },
                        modifier = Modifier.animateItem(),
                        selected = player?.currentMediaItem?.mediaId == song.id,
                        leading = leading,
                        trailing = {
                            if (list != null) {
                                IconButton(
                                    onClick = {
                                        val currentItems = playlistItems
                                        val item = currentItems.getOrNull(index) ?: return@IconButton
                                        scope.launch { dao.remove(item.n) }
                                    }
                                ) { Icon(Icons.Clear, contentDescription = "Remove from playlist") }
                            }
                        }
                    )
                }
            }
        }
    }
}
