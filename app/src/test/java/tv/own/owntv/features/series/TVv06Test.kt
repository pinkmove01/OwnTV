package tv.own.owntv.features.series

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.features.live.LiveRailItem
import tv.own.owntv.features.shell.components.RailTab
import java.io.File

/**
 * Custom TV버전06 guards: the rail's nine entries, the 드라마/예능 lens keyword matching, and
 * source-level checks for the player side-list D-pad focus and the deferred engine stop on Back.
 */
class TVv06Test {

    @Test
    fun `rail has the owner's nine entries in order`() {
        assertEquals(
            listOf("SEARCH", "HOME", "LIVE_TV", "MOVIES", "DRAMA", "VARIETY", "DOWNLOADS", "FILES", "MORE"),
            RailTab.entries.map { it.name },
        )
    }

    @Test
    fun `drama lens matches Korean and English drama category names`() {
        assertTrue(seriesLensMatches("한국드라마", SeriesLens.DRAMA))
        assertTrue(seriesLensMatches("K-Drama", SeriesLens.DRAMA))
        assertTrue(seriesLensMatches("미드", SeriesLens.DRAMA))
        assertFalse(seriesLensMatches("한국영화", SeriesLens.DRAMA))
        assertFalse(seriesLensMatches("예전예능", SeriesLens.DRAMA))
    }

    @Test
    fun `variety lens matches variety category names only`() {
        assertTrue(seriesLensMatches("예전예능", SeriesLens.VARIETY))
        assertTrue(seriesLensMatches("Variety Show", SeriesLens.VARIETY))
        assertTrue(seriesLensMatches("토크쇼", SeriesLens.VARIETY))
        assertFalse(seriesLensMatches("한국드라마", SeriesLens.VARIETY))
    }

    @Test
    fun `lens category ids narrow to the matching folders and ALL is null`() {
        val items = listOf(
            LiveRailItem(LiveKey.Favorites),
            LiveRailItem(LiveKey.All),
            LiveRailItem(LiveKey.Folder(10L), title = "한국드라마"),
            LiveRailItem(LiveKey.Folder(11L), title = "예전예능"),
            LiveRailItem(LiveKey.Folder(12L), title = "미드"),
        )
        assertEquals(setOf(10L, 12L), seriesLensCategoryIds(items, SeriesLens.DRAMA))
        assertEquals(setOf(11L), seriesLensCategoryIds(items, SeriesLens.VARIETY))
        assertNull(seriesLensCategoryIds(items, SeriesLens.ALL))
        // A lens matching nothing returns null so nothing is hidden (graceful fallback).
        assertNull(seriesLensCategoryIds(listOf(LiveRailItem(LiveKey.Folder(1L), title = "해외영화")), SeriesLens.VARIETY))
    }

    @Test
    fun `side list attaches focus to the row itself and exits on Left`() {
        val src = File("src/main/java/tv/own/owntv/player/PlayerSideList.kt").readText()
        // Focus must be requested on the per-row requester (the TV버전05 bug requested the bare list).
        assertTrue(src.contains("rowFocusers.getOrNull(highlightIndex)?.requestFocus()"))
        assertTrue(src.contains(".focusRequester(rowFocusers[index])"))
        assertTrue(src.contains("Key.DirectionLeft -> { onDismiss(); true }"))
        assertTrue(src.contains("onPreviewKeyEvent"))
    }

    @Test
    fun `back exit leaves the player composition before stopping the engine`() {
        val src = File("src/main/java/tv/own/owntv/features/shell/OwnTVShell.kt").readText()
        val exit = src.indexOf("val exitPlayer =")
        assertTrue(exit > 0)
        val exitBody = src.substring(exit, exit + 2200)
        // The exit path must not call player.stop() itself any more; the disposed player block does.
        assertFalse(exitBody.contains("player.stop()"))
        assertTrue(exitBody.contains("pendingEngineStop = true"))
        assertTrue(src.contains("DisposableEffect(Unit)"))
        assertTrue(src.contains("stopEngineAfterPlayerExit(liveVm, player)"))
        assertTrue(src.contains("compareAndSet(false, true)"))
    }

    @Test
    fun `exo-first migration runs once and clears per-source overrides`() {
        val src = File("src/main/java/tv/own/owntv/OwnTVApp.kt").readText()
        assertTrue(src.contains("setVodEnginePreference(tv.own.owntv.core.player.EnginePreference.EXO_FIRST)"))
        assertTrue(src.contains("setLiveEnginePreference(tv.own.owntv.core.player.EnginePreference.EXO_FIRST)"))
        assertTrue(src.contains("updateVodEnginePreference(src.id, null)"))
        assertTrue(src.contains("updateLiveEnginePreference(src.id, null)"))
    }

    @Test
    fun `rail focus preview debounces and skips search`() {
        val src = File("src/main/java/tv/own/owntv/features/shell/OwnTVShell.kt").readText()
        assertTrue(src.contains("RAIL_FOCUS_PREVIEW_MS = 150L"))
        assertTrue(src.contains("if (tab != RailTab.SEARCH && playerMode == PlayerMode.NONE)"))
    }

    @Test
    fun `category lists preview on focus and live rail opens all channels`() {
        val stage = File("src/main/java/tv/own/owntv/features/live/LiveStage.kt").readText()
        assertTrue(stage.contains("CATEGORY_FOCUS_PREVIEW_MS = 150L"))
        assertTrue(stage.contains("onRowFocusPreview?.invoke(idx)"))
        val live = File("src/main/java/tv/own/owntv/features/live/LiveViewModel.kt").readText()
        assertTrue(live.contains("fun openAllChannels()"))
        assertTrue(live.contains("show(LiveKey.All)"))
    }

    @Test
    fun `subtitle sheet has the search pill row and position slider range up to 50 percent`() {
        val src = File("src/main/java/tv/own/owntv/player/SubtitleTuningStore.kt").readText()
        assertTrue(src.contains("MAX_BOTTOM_PERCENT = 50"))
        val dialogs = File("src/main/java/tv/own/owntv/player/PlayerHudDialogs.kt").readText()
        assertTrue(dialogs.contains("SubtitleTopSearchRow"))
        assertTrue(dialogs.contains("SubtitlePositionRow"))
        assertTrue(dialogs.contains("onStep(delta)"))
    }

    @Test
    fun `episode order store defaults to oldest first`() {
        val src = File("src/main/java/tv/own/owntv/features/series/EpisodeOrderStore.kt").readText()
        assertTrue(src.contains("getBoolean(KEY_SEASONS_DESCENDING, false)"))
        assertTrue(src.contains("getBoolean(KEY_EPISODES_DESCENDING, false)"))
    }
}
