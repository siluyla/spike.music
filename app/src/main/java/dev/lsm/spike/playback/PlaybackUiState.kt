package dev.lsm.spike.playback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.media3.common.Player

data class QueueTrack(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?
)

data class PlaybackUiState(
    val hasMedia: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String? = null,
    val durationMs: Long = 0,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isSeekable: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val currentIndex: Int = -1,
    val queue: List<QueueTrack> = emptyList(),
    val error: String? = null
)

private fun Player.readUiState(): PlaybackUiState {
    val metadata = mediaMetadata
    val duration = duration.takeIf { it > 0 } ?: 0L
    val queue = List(mediaItemCount) { index ->
        val item = getMediaItemAt(index)
        val metadata = item.mediaMetadata
        QueueTrack(
            id = item.mediaId,
            title = metadata.title?.toString().orEmpty(),
            artist = metadata.artist?.toString().orEmpty(),
            artworkUrl = metadata.artworkUri?.toString()
        )
    }
    return PlaybackUiState(
        hasMedia = mediaItemCount > 0,
        title = metadata.title?.toString().orEmpty(),
        artist = metadata.artist?.toString().orEmpty(),
        artworkUrl = metadata.artworkUri?.toString(),
        durationMs = duration,
        isPlaying = isPlaying,
        isBuffering = playbackState == Player.STATE_BUFFERING,
        isSeekable = isCurrentMediaItemSeekable && duration > 0,
        shuffleEnabled = shuffleModeEnabled,
        repeatMode = repeatMode,
        currentIndex = currentMediaItemIndex,
        queue = queue,
        error = playerError?.errorCodeName
    )
}

@Composable
fun rememberPlaybackUiState(player: Player?): PlaybackUiState {
    var state by remember(player) {
        mutableStateOf(player?.let { runCatching { it.readUiState() }.getOrElse { _ -> PlaybackUiState() } }
            ?: PlaybackUiState())
    }

    DisposableEffect(player) {
        if (player == null) {
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    state = player.readUiState()
                }
            }
            player.addListener(listener)
            state = player.readUiState()
            onDispose { player.removeListener(listener) }
        }
    }

    return state
}
