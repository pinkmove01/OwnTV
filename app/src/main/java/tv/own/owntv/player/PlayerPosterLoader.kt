package tv.own.owntv.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import tv.own.owntv.ui.components.OwnTVSpinner

/** How long a film's or episode's poster stays over the picture as playback begins (Custom TV버전01). */
internal const val POSTER_HOLD_MS = 3_000L

/** The soft fade from the poster into the picture. */
internal const val POSTER_FADE_MS = 420

/**
 * The loading poster (Custom TV버전01, the TV twin of the phone's 버전05 loader): the film's or
 * show's poster centred in a framed card over a darkened, blurred copy of itself, with a compact
 * spinner underneath. The card is about 70 % of the viewport's height (up to half the width, so a
 * 2:3 poster fills roughly half a 16:9 screen), started by [VodPosterOverlay] when a film or
 * episode begins playing.
 *
 * Drawn only while [posterUrl] is a real address — a title without one goes straight to the picture.
 */
@Composable
internal fun PlayerPosterLoader(
    posterUrl: String,
    title: String,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier.background(Color(0xFF07090B)),
        contentAlignment = Alignment.Center,
    ) {
        // About 70 % of the screen tall, never wider than half the screen, keeping the poster's 2:3 shape.
        val posterHeight = minOf(maxHeight * 0.70f, maxWidth * 0.50f * 3f / 2f)
        val posterWidth = posterHeight * 2f / 3f
        // Soft dark backdrop from the poster itself.
        AsyncImage(
            model = posterUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().blur(28.dp),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.62f), Color.Black.copy(alpha = 0.82f)),
                    ),
                ),
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val shape = RoundedCornerShape(20.dp)
            Box(
                Modifier
                    .width(posterWidth)
                    .height(posterHeight)
                    .clip(shape)
                    .background(Color(0xFF14181B))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), shape),
            ) {
                AsyncImage(
                    model = posterUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            OwnTVSpinner(
                sizeDp = 30,
                color = Color.White,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

/** Whether the loading poster is on screen (Custom TV버전01) — read by the HUD so its own buffering
 *  spinner stays hidden behind the poster instead of drawing over it. */
@Stable
internal class VodPosterState {
    var showing by mutableStateOf(false)
}

/**
 * Custom TV버전01: when a film or episode starts, its poster (with a spinner) is held over the
 * picture for ~3 seconds — or for as long as the stream is still buffering — then fades into
 * playback. A title without a poster goes straight to the picture. Keyed on the playing item, so
 * the next episode shows its own poster and leaving the player drops it at once.
 */
@Composable
internal fun VodPosterOverlay(
    engine: PlaybackEngine,
    posterUrl: String?,
    title: String,
    enabled: Boolean,
    state: VodPosterState,
    modifier: Modifier = Modifier,
) {
    val meta by engine.currentMeta.collectAsStateWithLifecycle()
    val buffering by engine.buffering.collectAsStateWithLifecycle()
    val error by engine.error.collectAsStateWithLifecycle()
    val itemKey = meta.contentKey ?: meta.title
    val url = posterUrl?.takeIf { it.isNotBlank() }
    val posterAlpha = remember { Animatable(0f) }
    val bufferingNow by rememberUpdatedState(buffering)
    val failedNow by rememberUpdatedState(error != null)
    LaunchedEffect(enabled, itemKey, url) {
        if (!enabled || url == null) {
            state.showing = false
            posterAlpha.snapTo(0f)
            return@LaunchedEffect
        }
        state.showing = true
        posterAlpha.snapTo(1f)
        delay(POSTER_HOLD_MS)
        // Buffering longer than the hold keeps the poster up until the picture arrives (or fails).
        while (bufferingNow && !failedNow) delay(50)
        posterAlpha.animateTo(0f, tween(durationMillis = POSTER_FADE_MS))
        state.showing = false
    }
    if (state.showing && enabled && url != null) {
        PlayerPosterLoader(
            posterUrl = url,
            title = title,
            modifier = modifier.graphicsLayer { alpha = posterAlpha.value },
        )
    }
}
