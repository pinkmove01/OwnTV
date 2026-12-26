package tv.own.owntv.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.own.owntv.R
import tv.own.owntv.core.database.entity.EpisodeEntity
import tv.own.owntv.core.database.entity.MovieEntity
import tv.own.owntv.core.database.entity.SeriesEntity
import tv.own.owntv.features.movies.MovieViewModel
import tv.own.owntv.features.series.SeriesViewModel
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.components.OwnTVSpinner
import tv.own.owntv.ui.stage.StageFocus
import tv.own.owntv.ui.stage.StageSurface
import tv.own.owntv.ui.theme.hudAccent
import tv.own.owntv.ui.theme.hudGlassRim
import tv.own.owntv.ui.theme.hudInk
import tv.own.owntv.ui.theme.hudShade
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText

/**
 * Custom TV버전06: the mobile-style video/episode left list of the full-screen player (the owner's
 * photo): a left translucent vertical panel over the picture whose header names the category (or the
 * show) with a 🔍 search icon at its right end, the highlighted/playing row carrying the purple→pink
 * rim and mint text, and the highlighted item's poster preview just beside it near the top.
 *
 * Two-step picking like the phone: the first OK / click on another row only moves the highlight
 * there and shows its poster preview while the current video keeps playing; a second OK / click on
 * the highlighted row (or on the preview) switches playback to it.
 *
 * D-pad (the TV버전05 bug fixed here): opening the panel lands FOCUS on the highlighted row itself
 * (never on the bare LazyColumn), ▲▼ scroll through the rows, OK selects, ▶ goes to the poster
 * preview when one is up, ◀ leaves the panel back to the picture and its controls, and the header's
 * 🔍 is reachable with ▲ from the first row.
 */

/** What an entry of the side list is. */
enum class PlayerSideKind { MOVIE, EPISODE }

/** One row of the side list. [detail] is the small leading label ("1회", "S1 E2"). */
data class PlayerSideItem(
    val id: Long,
    val kind: PlayerSideKind,
    val title: String,
    val detail: String?,
    val posterUrl: String?,
)

/** The floating poster card of the highlighted (not yet playing) item. */
data class PlayerSidePreview(
    val kind: PlayerSideKind,
    val id: Long,
    val title: String,
    val posterUrl: String?,
)

/** The side panel's width (about the phone's 28-30 % of a 1920-wide picture). */
val PlayerSideListWidth: Dp = 340.dp

/**
 * The episodes of the show playing, in watching order (oldest first — Custom TV버전06). Its flows
 * are collected only while the panel is on screen.
 */
@Composable
internal fun rememberSeriesSideItems(seriesVm: SeriesViewModel, show: SeriesEntity?): List<PlayerSideItem> {
    val episodes by produceState<List<EpisodeEntity>?>(null, show?.id, seriesVm) {
        value = show?.let { s -> runCatching { seriesVm.sideEpisodes(s.id) }.getOrNull() } ?: emptyList()
    }
    val list = episodes ?: return emptyList()
    val suffix = stringResource(R.string.player_side_episode_suffix)
    val multiSeason = remember(list) { list.map { it.seasonNumber }.distinct().size > 1 }
    return list.map { ep ->
        PlayerSideItem(
            id = ep.id,
            kind = PlayerSideKind.EPISODE,
            title = ep.name.trim().ifBlank { ep.episodeNumber.toString() },
            detail = if (multiSeason) {
                stringResource(R.string.player_side_season_episode, ep.seasonNumber, ep.episodeNumber)
            } else {
                ep.episodeNumber.toString() + suffix
            },
            posterUrl = ep.imageUrl ?: show?.posterUrl,
        )
    }
}

/**
 * The films of the playing film's category — loaded off the main thread when the panel opens.
 * Returns (loaded, items, category name): not loaded yet shows the spinner.
 */
@Composable
internal fun rememberMovieSideItems(movieVm: MovieViewModel, movie: MovieEntity?): Triple<Boolean, List<PlayerSideItem>, String> {
    val loaded by produceState<Pair<String?, List<MovieEntity>>?>(null, movie?.categoryId, movieVm) {
        value = runCatching { movieVm.sideMovies(movie?.categoryId) }.getOrNull()
    }
    val state = loaded
    if (state == null) return Triple(false, emptyList(), "")
    val title = state.first ?: stringResource(R.string.common_nav_movies)
    return Triple(
        true,
        state.second.map { m ->
            val year = m.year
            PlayerSideItem(
                id = m.id,
                kind = PlayerSideKind.MOVIE,
                title = if (year != null) stringResource(R.string.player_side_movie_title, m.name, year) else m.name,
                detail = null,
                posterUrl = m.posterUrl,
            )
        },
        title,
    )
}

/**
 * The side list panel and its poster preview, drawn over the picture. [modifier] fills the player.
 */
@Composable
internal fun PlayerSideListOverlay(
    title: String,
    rows: List<PlayerSideItem>,
    playingId: Long?,
    highlightedId: Long?,
    preview: PlayerSidePreview?,
    loading: Boolean,
    emptyText: String,
    onPickRow: (PlayerSideItem) -> Unit,
    onPlayPreview: () -> Unit,
    onDismiss: () -> Unit,
    onSearch: () -> Unit,
    listFocus: FocusRequester,
    previewFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val rowFocusers = remember(rows.size) { List(rows.size) { FocusRequester() } }
    val searchFocus = remember { FocusRequester() }
    val highlightIndex = remember(rows, highlightedId) {
        rows.indexOfFirst { it.id == highlightedId }.takeIf { it >= 0 } ?: 0
    }
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(20.dp)
    BackHandler { onDismiss() }
    // The list takes focus as the panel opens — ON THE HIGHLIGHTED ROW itself (not the bare
    // LazyColumn, which is not a focus target: that is why the remote could not reach the list in
    // TV버전05). Retried over a few frames in case the row is still being laid out.
    LaunchedEffect(rows.size, highlightIndex) {
        if (rows.isEmpty()) { runCatching { searchFocus.requestFocus() }; return@LaunchedEffect }
        repeat(12) {
            runCatching { listState.scrollToItem(highlightIndex) }
            withFrameNanos { }
            if (runCatching { rowFocusers.getOrNull(highlightIndex)?.requestFocus() }.getOrNull() == true) return@LaunchedEffect
            delay(40)
        }
        runCatching { listFocus.requestFocus() }
    }
    Box(modifier.fillMaxSize()) {
        // Left translucent panel — colourless glass at black 0.72, a white hairline rim.
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 20.dp, top = 20.dp, bottom = 20.dp)
                .width(PlayerSideListWidth)
                .fillMaxHeight()
                .clip(shape)
                .background(hudShade(0.72f), shape)
                .border(1.dp, hudGlassRim(), shape)
                // Clicks on the panel's empty space stay in the panel instead of reaching the picture,
                // where they would toggle the panel (and the controls) off.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(horizontal = 8.dp, vertical = 10.dp),
        ) {
            // Header: the category (film) or show name on one ellipsised line, 🔍 at the right end.
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    title,
                    style = stageText(19, 800),
                    color = hudInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                StageSurface(
                    onClick = onSearch,
                    radius = 14.dp,
                    focusStyle = StageFocus.FX,
                    accent = hudFocus(ring = hudAccent),
                    modifier = Modifier
                        .size(44.dp)
                        .focusRequester(searchFocus)
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) {
                                val target = rowFocusers.getOrNull(highlightIndex)
                                if (target != null) runCatching { target.requestFocus() }
                                true
                            } else if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft) {
                                onDismiss(); true
                            } else false
                        },
                    contentAlignment = Alignment.Center,
                ) { focused ->
                    OwnTVIcon(OwnTVIcon.SEARCH, if (focused) hudInk else hudInk.copy(alpha = 0.78f), Modifier.size(22.dp))
                }
            }
            when {
                loading || (rows.isEmpty() && emptyText.isBlank()) -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    OwnTVSpinner(sizeDp = 28)
                }
                rows.isEmpty() -> Box(
                    Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        emptyText,
                        style = stageText(20, 500),
                        color = hudInk.copy(alpha = 0.64f),
                        textAlign = TextAlign.Center,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .focusRequester(listFocus)
                        .focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                ) {
                    items(rows.size, key = { rows[it].id }) { index ->
                        val item = rows[index]
                        SideListRow(
                            item = item,
                            highlighted = item.id == highlightedId,
                            playing = playingId != null && item.id == playingId,
                            onClick = { onPickRow(item) },
                            modifier = Modifier
                                .focusRequester(rowFocusers[index])
                                .onPreviewKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    when (e.key) {
                                        // ▶ on a row goes to its poster preview when one is up, else
                                        // leaves the panel to the picture.
                                        Key.DirectionRight -> {
                                            if (preview != null) {
                                                val ok = runCatching { previewFocus.requestFocus() }.getOrDefault(false)
                                                if (ok) true else { onDismiss(); true }
                                            } else { onDismiss(); true }
                                        }
                                        // ◀ leaves the panel, back to the picture and the controls.
                                        Key.DirectionLeft -> { onDismiss(); true }
                                        // ▲ on the first row reaches the header's 🔍 button.
                                        Key.DirectionUp -> {
                                            if (index == 0) {
                                                runCatching { searchFocus.requestFocus() }
                                                true
                                            } else false
                                        }
                                        else -> false
                                    }
                                },
                        )
                    }
                }
            }
        }
        // The highlighted item's poster card, just right of the panel near the top (the phone's
        // SidePreviewCard). OK / click on it plays that item; ◀ returns to the list, ▶ leaves.
        if (preview != null) {
            SidePreviewCard(
                preview = preview,
                onPlay = onPlayPreview,
                focusRequester = previewFocus,
                onExitLeft = {
                    scope.launch {
                        withFrameNanos { }
                        runCatching { rowFocusers.getOrNull(highlightIndex)?.requestFocus() }
                    }
                },
                onExitRight = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 20.dp + PlayerSideListWidth + 12.dp, top = 96.dp)
                    .width(170.dp)
                    .aspectRatio(2f / 3f),
            )
        }
    }
}

/** One row: the purple→pink rim and mint text on the highlighted line, white on the rest. */
@Composable
private fun SideListRow(
    item: PlayerSideItem,
    highlighted: Boolean,
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = stageAccent.accent
    val shape = RoundedCornerShape(12.dp)
    StageSurface(
        onClick = onClick,
        radius = 12.dp,
        focusStyle = StageFocus.FX,
        accent = hudFocus(ring = hudAccent),
        idle = if (highlighted) Modifier.background(Color.White.copy(alpha = 0.05f), shape).then(Modifier.sideRowRim(12.dp)) else Modifier,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        contentAlignment = Alignment.CenterStart,
    ) { focused ->
        val on = highlighted || focused
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item.detail?.let { detail ->
                Text(
                    detail,
                    style = stageText(16, if (highlighted) 700 else 600).copy(textAlign = TextAlign.End),
                    color = if (on) accent else hudInk.copy(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(min = 40.dp),
                )
            }
            Text(
                item.title,
                style = stageText(20, if (highlighted) 800 else 600),
                color = if (on) accent else hudInk,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (playing) {
                Text(
                    stringResource(R.string.player_side_playing),
                    style = stageText(14, 600),
                    color = if (on) accent else hudInk.copy(alpha = 0.55f),
                    maxLines = 1,
                )
            }
        }
    }
}

private val SideRimStart = Color(0xFFA46BFF)
private val SideRimEnd = Color(0xFFFF5FA8)

/** The purple → pink rim of the highlighted row (the phone's quiet rim, drawn locally). */
private fun Modifier.sideRowRim(radius: Dp): Modifier = drawBehind {
    val stroke = 2.5f.dp.toPx()
    val half = stroke / 2f
    drawRoundRect(
        brush = Brush.linearGradient(
            colors = listOf(SideRimStart, SideRimEnd),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        ),
        topLeft = Offset(half, half),
        size = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f)),
        cornerRadius = CornerRadius((radius.toPx() - half).coerceAtLeast(0f)),
        style = Stroke(stroke),
    )
}

/** The floating 2:3 poster card beside the list; OK / click starts that item. */
@Composable
private fun SidePreviewCard(
    preview: PlayerSidePreview,
    onPlay: () -> Unit,
    focusRequester: FocusRequester,
    onExitLeft: () -> Unit,
    onExitRight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    val posterShape = RoundedCornerShape(13.dp)
    StageSurface(
        onClick = onPlay,
        radius = 18.dp,
        focusStyle = StageFocus.FX,
        accent = hudFocus(ring = hudAccent),
        idle = Modifier.background(hudShade(0.72f), shape).border(1.dp, Color.White.copy(alpha = 0.30f), shape),
        modifier = modifier
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { onExitLeft(); true }
                    Key.DirectionRight -> { onExitRight(); true }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center,
    ) { _ ->
        Box(Modifier.fillMaxSize().padding(5.dp), contentAlignment = Alignment.Center) {
            if (!preview.posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = preview.posterUrl,
                    contentDescription = preview.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(posterShape),
                )
            } else {
                Box(
                    Modifier.fillMaxSize().clip(posterShape).background(Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        preview.title.take(2),
                        style = stageText(26, 800),
                        color = Color(0xFF6FF8E4),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
