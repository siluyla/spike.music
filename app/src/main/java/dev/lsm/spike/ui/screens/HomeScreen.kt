package dev.lsm.spike.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import dev.lsm.spike.core.Session
import dev.lsm.spike.data.*
import dev.lsm.spike.playback.PlaybackUiState
import dev.lsm.spike.toMediaItem
import dev.lsm.spike.ui.components.*
import java.util.Calendar

private fun greeting(): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        in 18..22 -> "Good evening"
        else -> "Late night"
    }
}

@Composable
private fun Shelf(title: String, songs: List<Song>, player: Player?) {
    if (songs.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Text(
                songs.size.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        songs.take(4).forEachIndexed { index, song ->
            TrackRow(
                title = song.title,
                subtitle = song.artist,
                artworkUrl = song.artworkUrl,
                onClick = {
                    player?.run {
                        setMediaItems(songs.map { it.toMediaItem() }, index, 0)
                        prepare()
                        play()
                    }
                }
            )
        }
    }
}

@Composable
private fun NowPlaying(playback: PlaybackUiState, onOpenPlayer: () -> Unit) {
    Surface(
        onClick = onOpenPlayer,
        modifier = Modifier.fillMaxWidth().appear(1),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Artwork(playback.artworkUrl, Modifier.size(64.dp), RoundedCornerShape(8.dp), playback.title)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("NOW PLAYING", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
                Text(playback.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall)
                Text(playback.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Music, contentDescription = "Open player",
                tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
fun HomeScreen(
    player: Player?,
    playback: PlaybackUiState,
    onSearch: () -> Unit,
    onServers: () -> Unit,
    onOpenPlayer: () -> Unit = {}
) {
    val dao = Library.dao(LocalContext.current)
    val recent by remember { dao.recent() }.collectAsState(emptyList())
    val top by remember { dao.mostPlayed() }.collectAsState(emptyList())
    val liked by remember { dao.liked() }.collectAsState(emptyList())
    val everything = remember(recent, top, liked) {
        (recent + top + liked).distinctBy { it.id }
    }

    fun playAll(songs: List<Song>, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        player?.run {
            shuffleModeEnabled = shuffle
            setMediaItems(songs.map { it.toMediaItem() }, if (shuffle) songs.indices.random() else 0, 0)
            prepare()
            play()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().appear(0),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Spike Music", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "NodeLink library · ${greeting().lowercase()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onServers) {
                    Icon(
                        Icons.Server, contentDescription = "Servers",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (Session.base.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().appear(1)
                ) {
                    Column(
                        Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Connect your NodeLink server", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Add a server with /v4/loadstream enabled to start playing.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(onClick = onServers) { Text("Add server") }
                    }
                }
            }
        } else {
            if (playback.hasMedia) {
                item { NowPlaying(playback, onOpenPlayer) }
            }

            if (everything.isNotEmpty() && player != null) {
                item {
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).appear(3)
                            .clickable { playAll(everything, shuffle = true) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Shuffle, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Shuffle all",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            item { Shelf("Recently played", recent, player) }
            item { Shelf("In regular rotation", top, player) }
            item { Shelf("Liked tracks", liked, player) }

            if (recent.isEmpty() && top.isEmpty() && liked.isEmpty() && !playback.hasMedia) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().appear(3)
                    ) {
                        Column(
                            Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Your library is empty", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Search for a song and it will show up here.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Button(onClick = onSearch) { Text("Find music") }
                        }
                    }
                }
            }
        }
    }
}
