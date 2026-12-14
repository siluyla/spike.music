package dev.lsm.spike.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import dev.lsm.spike.core.friendly
import dev.lsm.spike.core.time
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import dev.lsm.spike.core.Session
import dev.lsm.spike.data.*
import dev.lsm.spike.toMediaItem
import dev.lsm.spike.ui.components.*

class SearchState {
    var query by mutableStateOf("")
    var results by mutableStateOf(emptyList<Track>())
    var message by mutableStateOf("")
    var isSearching by mutableStateOf(false)
    var hasSearched by mutableStateOf(false)

    /** Bumped when results must be invalidated (for example a server switch). */
    var generation = 0

    fun invalidate() {
        generation++
        isSearching = false
    }
}

@Composable
fun SearchScreen(state: SearchState, player: Player?, scope: CoroutineScope) {
    val dao = Library.dao(LocalContext.current)
    val recent by remember { dao.recent() }.collectAsState(emptyList())

    fun updateQuery(query: String) {
        if (state.query == query) return
        state.query = query
        state.invalidate()
        state.results = emptyList()
        state.message = ""
        state.hasSearched = false
    }

    fun search() {
        val query = state.query.trim()
        if (query.isEmpty() || state.isSearching) return
        if (Session.base.isEmpty()) {
            state.message = "Add a NodeLink server before searching."
            state.hasSearched = true
            return
        }
        state.isSearching = true
        state.hasSearched = true
        state.message = ""
        state.results = emptyList()
        val generation = state.generation
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    // The screen can leave composition while this is running, and a dead
                    // connection should never leave the UI spinning forever.
                    runCatching { withTimeout(45_000) { NodeLink.search(query, 30) } }
                }
                // A server switch or a different query makes this response stale.
                if (state.generation != generation || state.query.trim() != query) return@launch
                result.onSuccess {
                    state.results = it
                    state.message = if (it.isEmpty()) "No results found for “$query”." else ""
                }.onFailure {
                    if (it is TimeoutCancellationException) {
                        state.message = "The search timed out. Try again."
                        Session.add("Search timed out: \"$query\"")
                    } else if (it is CancellationException) {
                        return@onFailure
                    } else {
                        state.message = friendly(it)
                        Session.add("Search failed: ${it.message ?: it.javaClass.simpleName}")
                    }
                }
            } finally {
                if (state.generation == generation) state.isSearching = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Search", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.appear(0))

        TextField(
            value = state.query,
            onValueChange = { updateQuery(it) },
            modifier = Modifier.fillMaxWidth().appear(1),
            placeholder = { Text("What do you want to listen to?") },
            leadingIcon = { Icon(Icons.Search, contentDescription = null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = {
                        updateQuery("")
                    }) {
                        Icon(Icons.Clear, contentDescription = "Clear search")
                    }
                }
            },
            shape = MaterialTheme.shapes.medium,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent
            )
        )

        AnimatedVisibility(state.isSearching, enter = fadeIn(), exit = fadeOut()) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.Transparent
            )
        }

        when {
            state.results.isNotEmpty() -> {
                Row(
                    Modifier.fillMaxWidth().appear(2),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Songs", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${state.results.size} results",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledIconButton(
                        onClick = {
                            player?.run {
                                setMediaItems(state.results.map { it.toMediaItem() }, 0, 0)
                                prepare()
                                play()
                            }
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.Play, contentDescription = "Play all results")
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    itemsIndexed(state.results, key = { index, track -> "$index:${track.id}" }) { index, track ->
                        var menu by remember(track.id) { mutableStateOf(false) }
                        var picking by remember(track.id) { mutableStateOf(false) }
                        if (picking) {
                            track.toMediaItem().toSong()?.let { PlaylistPicker(it) { picking = false } }
                        }
                        TrackRow(
                            title = track.title,
                            subtitle = "${track.artist} · ${time(track.durationMs)}",
                            artworkUrl = track.artworkUrl,
                            onClick = {
                                player?.setMediaItems(
                                    state.results.map { it.toMediaItem() }, index, 0
                                )
                                player?.prepare()
                                player?.play()
                            },
                            modifier = Modifier.animateItem(),
                            trailing = {
                                Box {
                                    IconButton(onClick = { menu = true }) {
                                        Icon(
                                            Icons.More, contentDescription = "Track options",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menu,
                                        onDismissRequest = { menu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Play next") },
                                            onClick = {
                                                player?.let {
                                                    val at = if (it.mediaItemCount == 0) 0
                                                    else it.currentMediaItemIndex + 1
                                                    it.addMediaItem(at, track.toMediaItem())
                                                    it.prepare()
                                                }
                                                menu = false
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Add to queue") },
                                            onClick = {
                                                player?.let {
                                                    it.addMediaItem(track.toMediaItem())
                                                    it.prepare()
                                                }
                                                menu = false
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Add to playlist") },
                                            onClick = { menu = false; picking = true }
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
            }

            state.isSearching || (state.hasSearched && state.results.isEmpty()) -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.appear(2),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            if (state.isSearching) "Searching…" else state.message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        if (!state.isSearching && state.hasSearched && state.query.isNotBlank()) {
                            TextButton(onClick = { search() }) { Text("Try again") }
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp).appear(2),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                if (recent.isEmpty()) "Search your server"
                                else "Back in your rotation",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                if (recent.isEmpty()) "Find a track by title, artist, or a supported link."
                                else "Your recently played tracks stay on this device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    itemsIndexed(recent.take(8), key = { _, song -> song.id }) { index, song ->
                        TrackRow(
                            title = song.title,
                            subtitle = song.artist,
                            artworkUrl = song.artworkUrl,
                            modifier = Modifier.animateItem(),
                            onClick = {
                                player?.setMediaItems(recent.map { it.toMediaItem() }, index, 0)
                                player?.prepare()
                                player?.play()
                            }
                        )
                    }
                }
            }
        }
    }
}
