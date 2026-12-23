package tv.own.owntv.features.shell.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.core.nav.MainSection
import tv.own.owntv.features.live.LiveCategoryEntry
import tv.own.owntv.features.live.liveCategoryEntries
import tv.own.owntv.features.live.LiveViewModel
import tv.own.owntv.features.movies.MovieViewModel
import tv.own.owntv.features.series.SeriesViewModel
import tv.own.owntv.ui.components.OwnTVSpinner
import tv.own.owntv.ui.components.formatCount
import tv.own.owntv.ui.stage.StagePlaylistMark
import tv.own.owntv.ui.stage.StageSheetItem
import tv.own.owntv.ui.stage.StageTag
import tv.own.owntv.ui.stage.stageGlass
import tv.own.owntv.ui.theme.LocalStageCompact
import tv.own.owntv.ui.theme.LocalStagePalette
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText

/**
 * Custom TV버전05: where the sub-category flyout starts, clear of the rail (24 edge + 236 rail + 12).
 */
val RailFlyoutStart = 272.mpx

/** The flyout's design width. */
private val RailFlyoutWidth = 368.mpx

/**
 * Custom TV버전05: the sub-category list that opens beside the left rail when the cursor is on
 * 실시간 TV · 영화 or 시리즈 — on D-pad focus, on wireless-mouse hover, and (click) while a rail
 * item is selected. It lists that section's own categories (한국영화 · 해외영화 · 한국드라마 ·
 * 예전예능 …) oldest-order, exactly the list the screen's own category column carries: the selected
 * category is mint with a dot, the focused row the purple→pink rim and mint text.
 *
 * ▶ from the rail lands here ([focusRequester] → the selected row); ▲▼ walk the list; OK picks
 * (the shell selects the category and hands focus to the content); ▶ from a row leaves for the
 * content; ◀ or Back returns to the rail. Rows are clickable too, so the mouse works without focus.
 * The section's flows are collected only while the flyout is on screen — a list still loading shows
 * a spinner, never blocks or crashes.
 */
@Composable
fun RailCategoryFlyout(
    section: MainSection,
    liveVm: LiveViewModel,
    movieVm: MovieViewModel,
    seriesVm: SeriesViewModel,
    focusRequester: FocusRequester,
    onPick: (MainSection, LiveKey) -> Unit,
    onExitRight: () -> Unit,
    onExitLeft: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries: List<LiveCategoryEntry>
    val selectedIndex: Int
    when (section) {
        MainSection.LIVE_TV -> {
            val items by liveVm.railItems.collectAsStateWithLifecycle()
            val counts by liveVm.railCounts.collectAsStateWithLifecycle()
            val key by liveVm.selectedKey.collectAsStateWithLifecycle()
            entries = liveCategoryEntries(items, counts).first
            selectedIndex = items.indexOfFirst { it.key == key }.coerceAtLeast(0)
        }
        MainSection.MOVIES -> {
            val items by movieVm.railItems.collectAsStateWithLifecycle()
            val counts by movieVm.railCounts.collectAsStateWithLifecycle()
            val marks by movieVm.playlistMarks.collectAsStateWithLifecycle()
            val key by movieVm.selectedKey.collectAsStateWithLifecycle()
            entries = vodCategoryEntries(items, counts, marks, series = false).first
            selectedIndex = items.indexOfFirst { it.key == key }.coerceAtLeast(0)
        }
        MainSection.SERIES -> {
            val items by seriesVm.railItems.collectAsStateWithLifecycle()
            val counts by seriesVm.railCounts.collectAsStateWithLifecycle()
            val marks by seriesVm.playlistMarks.collectAsStateWithLifecycle()
            val key by seriesVm.selectedKey.collectAsStateWithLifecycle()
            entries = vodCategoryEntries(items, counts, marks, series = true).first
            selectedIndex = items.indexOfFirst { it.key == key }.coerceAtLeast(0)
        }
        else -> {
            entries = emptyList()
            selectedIndex = 0
        }
    }

    val listState = rememberLazyListState()
    val rowFocusers = remember(entries.size) { List(entries.size) { FocusRequester() } }
    val scope = rememberCoroutineScope()
    var hasFocus by remember { mutableStateOf(false) }
    // Keep the open category in view as the section (or the picked category) changes.
    LaunchedEffect(section, entries.size, selectedIndex) {
        if (selectedIndex in entries.indices) runCatching { listState.scrollToItem(selectedIndex) }
    }
    BackHandler(enabled = hasFocus) { onExitLeft() }
    val sectionLabel = androidx.compose.ui.res.stringResource(section.labelRes)
    val palette = LocalStagePalette.current

    Column(
        modifier = modifier
            .width(RailFlyoutWidth)
            .fillMaxHeight()
            .stageGlass(30.mpx, overContent = true)
            .padding(horizontal = 10.mpx, vertical = 12.mpx),
    ) {
        Text(
            sectionLabel,
            style = stageText(13.5f, 800, 0.10.em),
            color = StageColors.Dim,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.mpx, bottom = 8.mpx),
        )
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                OwnTVSpinner(sizeDp = 26, color = palette.muted)
            }
        } else {
            CompositionLocalProvider(LocalStageCompact provides true) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .onFocusChanged {
                            hasFocus = it.hasFocus
                            if (it.hasFocus) onFocused()
                        }
                        .focusProperties {
                            // Entering the flyout lands on the section's open category, not the top row.
                            onEnter = {
                                val target = rowFocusers.getOrNull(selectedIndex)
                                if (target == null || !runCatching { target.requestFocus() }.getOrDefault(false)) {
                                    scope.launch {
                                        runCatching { listState.scrollToItem(selectedIndex.coerceAtLeast(0)) }
                                        withFrameNanos { }
                                        runCatching { rowFocusers.getOrNull(selectedIndex)?.requestFocus() }
                                    }
                                }
                            }
                        }
                        .focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(2.mpx),
                    contentPadding = PaddingValues(vertical = 2.mpx),
                ) {
                    items(entries.size, key = { entries[it].item.key.toString() }) { index ->
                        val entry = entries[index]
                        StageSheetItem(
                            text = entry.label,
                            onClick = { onPick(section, entry.item.key) },
                            icon = entry.icon,
                            count = entry.count?.let { formatCount(it) },
                            selected = index == selectedIndex,
                            maxLines = 2,
                            tags = if (entry.name?.tags.isNullOrEmpty()) null else { _ ->
                                entry.name.tags.forEach { StageTag(it) }
                            },
                            trailing = entry.mark?.let { m -> { _ -> StagePlaylistMark(m) } },
                            modifier = Modifier
                                .focusRequester(rowFocusers[index])
                                .onPreviewKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    when (e.key) {
                                        Key.DirectionRight -> { onExitRight(); true }
                                        Key.DirectionLeft -> { onExitLeft(); true }
                                        else -> false
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
}
