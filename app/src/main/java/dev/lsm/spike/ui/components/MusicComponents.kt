package dev.lsm.spike.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val TARGET_ARTWORK_PX = 512
private const val MAX_ARTWORK_BYTES = 12 * 1024 * 1024

private val imageCache = object : LruCache<String, ImageBitmap>(
    (Runtime.getRuntime().maxMemory() / 8).coerceIn(8L * 1024 * 1024, 48L * 1024 * 1024).toInt()
) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
}

/**
 * Artwork used to be decoded at full resolution and cached by count, which can exhaust the
 * heap after a long autoplay session. Downsample to a sane size and evict by bytes instead.
 */
private fun loadBitmap(url: String): ImageBitmap? {
    imageCache.get(url)?.let { return it }
    var connection: HttpURLConnection? = null
    return try {
        connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Spike/1.0 (Android)")
        }
        val bytes = connection.inputStream.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
                total += read
                if (total >= MAX_ARTWORK_BYTES) break
            }
            out.toByteArray()
        }
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= TARGET_ARTWORK_PX &&
            bounds.outHeight / (sample * 2) >= TARGET_ARTWORK_PX
        ) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        )
        bitmap?.asImageBitmap()?.also { imageCache.put(url, it) }
    } catch (_: OutOfMemoryError) {
        imageCache.evictAll()
        null
    } catch (_: Throwable) {
        null
    } finally {
        connection?.disconnect()
    }
}

@Composable
private fun bitmap(url: String?): ImageBitmap? {
    val cached = url?.let { imageCache.get(it) }
    val image by produceState(cached, url) {
        val target = url
        if (target == null) {
            value = null
            return@produceState
        }
        val hit = imageCache.get(target)
        if (hit != null) {
            value = hit
            return@produceState
        }
        // The producer outlives key changes, so explicitly drop the previous artwork before
        // waiting for the new download. Otherwise a new URL could keep showing/keeping alive
        // the old bitmap.
        value = null
        value = withContext(Dispatchers.IO) { loadBitmap(target) }
    }
    return image
}

@Composable
fun Artwork(
    url: String?,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(8.dp),
    contentDescription: String? = null
) {
    val image = bitmap(url)
    Box(
        modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center
    ) {
        Crossfade(targetState = image, animationSpec = androidx.compose.animation.core.tween(180), label = "artwork") { current ->
            if (current != null) {
                Image(current, contentDescription, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(
                    Icons.Music,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

/** Thin, draggable seek bar with a thumb that only appears while scrubbing. */
@Composable
fun SeekBar(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    var scrubbing by remember { mutableStateOf(false) }
    val change by rememberUpdatedState(onValueChange)
    val finished by rememberUpdatedState(onValueChangeFinished)
    val active = MaterialTheme.colorScheme.onSurface
    val track = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.26f)
    val fraction = value.coerceIn(0f, 1f)

    Box(
        modifier.fillMaxWidth().height(30.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    scrubbing = true
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    change((down.position.x / width).coerceIn(0f, 1f))
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!pointer.pressed) {
                            pointer.consume()
                            break
                        }
                        change((pointer.position.x / width).coerceIn(0f, 1f))
                        pointer.consume()
                    }
                    scrubbing = false
                    finished()
                }
            }
            .drawBehind {
                val centerY = size.height / 2f
                val height = 4.dp.toPx()
                drawRoundRect(
                    color = track,
                    topLeft = Offset(0f, centerY - height / 2f),
                    size = Size(size.width, height),
                    cornerRadius = CornerRadius(height / 2f)
                )
                drawRoundRect(
                    color = active,
                    topLeft = Offset(0f, centerY - height / 2f),
                    size = Size(size.width * fraction, height),
                    cornerRadius = CornerRadius(height / 2f)
                )
                if (scrubbing) {
                    drawCircle(active, radius = 6.dp.toPx(), center = Offset(size.width * fraction, centerY))
                }
            }
    )
}

/** Gentle one-shot entrance used across screens. Kept fast so navigation still feels instant. */
@Composable
fun Modifier.appear(index: Int = 0, distance: Dp = 10.dp): Modifier {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay((index * 28L).coerceAtMost(260L))
        shown = true
    }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "appear-$index"
    )
    return graphicsLayer {
        alpha = progress
        translationY = (1f - progress) * distance.toPx()
    }
}

/** Press feedback for tiles and the main play button without removing the ripple. */
@Composable
fun Modifier.scaleClick(onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "scale-click"
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clickable(
        interactionSource = interaction,
        indication = LocalIndication.current,
        onClick = onClick
    )
}

@Composable
fun PlayPauseIcon(
    playing: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current
) {
    AnimatedContent(
        targetState = playing,
        transitionSpec = {
            (fadeIn(tween(110)) + scaleIn(tween(150), initialScale = 0.72f)) togetherWith
                (fadeOut(tween(80)) + scaleOut(tween(120), targetScale = 0.72f))
        },
        label = "play-pause"
    ) { isPlaying ->
        Icon(
            if (isPlaying) Icons.Pause else Icons.Play,
            contentDescription = if (isPlaying) "Pause" else "Play",
            modifier = modifier,
            tint = tint
        )
    }
}

@Composable
fun TrackRow(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh
        else Color.Transparent
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leading != null) {
                Box(Modifier.width(38.dp), contentAlignment = Alignment.Center) { leading() }
            } else {
                Artwork(artworkUrl, Modifier.size(52.dp), RoundedCornerShape(8.dp), title)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            trailing()
        }
    }
}
