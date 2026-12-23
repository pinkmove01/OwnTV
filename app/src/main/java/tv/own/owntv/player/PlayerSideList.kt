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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import tv.own.owntv.R
import tv.own.owntv.core.database.entity.EpisodeEntity
import tv.own.owntv.core.database.entity.MovieEntity
import tv.own.owntv.core.database.entity.SeriesEntity
import tv.own.owntv.features.movies.MovieViewModel
import tv.own.owntv.features.series.SeriesViewModel
import tv.own.owntv.ui.components.OwnTVSpinner
import tv.own.owntv.ui.stage.StageFocus
import tv.own.owntv.ui.stage.StageSurface
import tv.own.owntv.ui.stage.drawInnerRing
import tv.own.owntv.ui.stage.stageRimBrush
import tv.own.owntv.ui.theme.hudAccent
import tv.own.owntv.ui.theme.hudGlassRim
import tv.own.owntv.ui.theme.hudInk
import tv.own.owntv.ui.theme.hudShade
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText

/**
 * Custom TV버전05: the mobile-style video/episode list of the full screen player (the owner's
 * `work/owntv-mobile` PlayerSideList, brought to the television): a left translucent vertical panel
 * over the picture, no title pill, the highlighted/playing row carrying the purple→pink rim and
 * mint text, and the highlighted item's poster preview just beside it near the top.
 *
 * Two-step picking like the phone: the first OK / click on another row only moves the highlight
 * there and shows its poster preview while the current video keeps playing; a second OK / click on
 * the highlighted row (or clicking/OK on the preview) switches playback to it.
 *
 * A single OK on the picture with the controls hidden (or a mouse click on the picture) opens the
 * panel — the shell wires that to [PlayerHud]'s `onOpenVideoList`.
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

/** The side panel's width in dp (about the phone's 28–30 % of a 1920-wide picture). */
val PlayerSideListWidth: Dp = 340.dp

/**
 * The list of episodes of the show playing, in watching order. Its flows are collected only while
 * the panel is on screen (the caller composes this inside the open-panel branch).
 */
@Composable
internal fun rememberSeriesSideItems(seriesVm: SeriesViewModel, show: SeriesEntity?): List<PlayerSideItem> {
    val episodes by seriesVm.episodes.collectAsStateWithLifecycle()
    val suffix = stringResource(R.string.player_side_episode_suffix)
    val ordered = remember(episodes) {
        episodes.sortedWith(tv.own.owntv.core.content.EpisodeOrder.episodes)
    }
    val multiSeason = remember(ordered) { ordered.map { it.seasonNumber }.distinct().size > 1 }
    return ordered.map { ep: EpisodeEntity ->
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
 * Returns (loaded, items): not loaded yet shows the spinner.
 */
@Composable
internal fun rememberMovieSideItems(movieVm: MovieViewModel, movie: MovieEntity?): Pair<Boolean, List<PlayerSideItem>> {
    val loaded by produceState<Pair<String?, List<MovieEntity>>?>(null, movie?.categoryId, movieVm) {
        value = runCatching { movieVm.sideMovies(movie?.categoryId) }.getOrNull()
    }
    val state = loaded
    if (state == null) return false to emptyList()
    return true to state.second.map { m ->
        val year = m.year
        PlayerSideItem(
            id = m.id,
            kind = PlayerSideKind.MOVIE,
            title = if (year != null) stringResource(R.string.player_side_movie_title, m.name, year) else m.name,
            detail = null,
            posterUrl = m.posterUrl,
        )
    }
}

/**
 * The side list panel and its poster preview, drawn over the picture. [modifier] fills the player.
 */
@Composable
internal fun PlayerSideListOverlay(
    rows: List<PlayerSideItem>,
    playingId: Long?,
    highlightedId: Long?,
    preview: PlayerSidePreview?,
    loading: Boolean,
    emptyText: String,
    onPickRow: (PlayerSideItem) -> Unit,
    onPlayPreview: () -> Unit,
    onDismiss: () -> Unit,
    listFocus: FocusRequester,
    previewFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val rowFocusers = remember(rows.size) { List(rows.size) { FocusRequester() } }
    val highlightIndex = remember(rows, highlightedId) {
        rows.indexOfFirst { it.id == highlightedId }.takeIf { it >= 0 } ?: 0
    }
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(20.dp)
    BackHandler { onDismiss() }
    // The list takes focus as the panel opens, on the highlighted (playing) row.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (rows.isNotEmpty()) runCatching { listFocus.requestFocus() }
    }
    LaunchedEffect(rows.size, highlightIndex) {
        if (highlightIndex in rows.indices) runCatching { listState.scrollToItem(highlightIndex) }
    }
    Box(modifier.fillMaxSize()) {
        // Left translucent panel — colourless glass at black 0.72, a white hairline rim, no header pill.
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
                        .focusProperties {
                            // Entering the panel lands on the highlighted row, not the top of a long list.
                            onEnter = {
                                val target = rowFocusers.getOrNull(highlightIndex)
                                if (target == null || !runCatching { target.requestFocus() }.getOrDefault(false)) {
                                    scope.launch {
                                        runCatching { listState.scrollToItem(highlightIndex.coerceAtLeast(0)) }
                                        withFrameNanos { }
                                        runCatching { rowFocusers.getOrNull(highlightIndex)?.requestFocus() }
                                    }
                                }
                            }
                        }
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
                                        // ▶ on a row goes to its poster preview when one is up.
                                        Key.DirectionRight -> {
                                            if (preview != null && runCatching { previewFocus.requestFocus() }.isSuccess) true else false
                                        }
                                        // ◀ leaves the panel, back to the picture and the controls.
                                        Key.DirectionLeft -> { onDismiss(); true }
                                        else -> false
                                    }
                                },
                        )
                    }
                }
            }
        }
        // The highlighted item's poster card, just right of the panel near the top (the phone's
        // SidePreviewCard). OK / click on it plays that item.
        if (preview != null) {
            SidePreviewCard(
                preview = preview,
                onPlay = onPlayPreview,
                focusRequester = previewFocus,
                onExitLeft = {
                    scope.launch {
                        withFrameNanos { }
                        runCatching { listFocus.requestFocus() }
                    }
                },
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
                    style = stageText(16, if (highlighted) 700 else 600).copy(textAlign = TextAlign.End, fontFeatureSettings = "tnum"),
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
        }
    }
}

/** The purple → pink rim of the highlighted row (the same quiet rim the phone's side list draws). */
private fun Modifier.sideRowRim(radius: Dp): Modifier = drawBehind {
    drawInnerRing(stageRimBrush(0.9f), 2.5f.dp.toPx(), radius.toPx())
}

/** The floating 2:3 poster card beside the list; OK / click starts that item. */
@Composable
private fun SidePreviewCard(
    preview: PlayerSidePreview,
    onPlay: () -> Unit,
    focusRequester: FocusRequester,
    onExitLeft: () -> Unit,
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
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft) {
                    onExitLeft()
                    true
                } else false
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
