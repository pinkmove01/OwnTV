package tv.own.owntv.player

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import tv.own.owntv.ui.stage.StageFocus
import tv.own.owntv.ui.stage.StageSurface
import tv.own.owntv.ui.stage.stageGlass
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import tv.own.owntv.ui.components.longPressMenuGuard
import tv.own.owntv.R
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageText
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.components.displayLabel
import tv.own.owntv.ui.format.localizedDecimal

/**
 * Every dialog the HUD opens — tracks, speed, zoom, volume and subtitle timing — plus the scaffold and
 * row they share. Split out of [PlayerHud]; behaviour unchanged.
 */

private val SPEEDS = listOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 2.0)

/** A/V-sync nudge step, kept identical to the Settings stepper so a value found in the player can be
 *  reproduced there exactly. */
private const val AV_SYNC_STEP_MS = 25

/** Subtitle timing: 0.1 s per ◀ ▶, up to a minute either way. */
private const val SUB_DELAY_STEP_MS = 100
private const val SUB_DELAY_MAX_MS = 60_000

@Composable
internal fun TrackDialog(
    title: String?,
    tracks: List<TrackOption>,
    onSelect: (TrackOption) -> Unit,
    onOff: (() -> Unit)?,
    onDismiss: () -> Unit,
    audioDelayMs: Int? = null,
    audioDelayTunneled: Boolean = false,
    onAdjustAudioDelay: ((Int) -> Unit)? = null,
    // Whether this item already has a remembered A/V-sync offset, and the action that remembers or
    // forgets it. Both accompany [onAdjustAudioDelay].
    audioDelayRemembered: Boolean = false,
    onToggleRememberAudioDelay: (() -> Unit)? = null,
    // Non-null on the Subtitles dialog for a movie/episode → an "ADD SUBTITLES" row that opens the
    // OpenSubtitles search. Absent for Live TV and when no item context exists.
    onSearchSubtitles: (() -> Unit)? = null,
    // Non-null on the Subtitles dialog for a movie/episode → "Select local subtitle file".
    onSelectLocalSubtitle: (() -> Unit)? = null,
    // Non-null on the Subtitles dialog for a movie/episode → "Find in folder".
    onFindSubtitleInFolder: (() -> Unit)? = null,
    // Non-null on the Subtitles dialog when timing adjustment applies to the active track →
    // an "ADJUST" section with a "Subtitle timing" row: ◀ ▶ nudge it, OK sets it back to zero.
    subDelayMs: Int = 0,
    onAdjustSubDelay: ((Int) -> Unit)? = null,
    onResetSubDelay: () -> Unit = {},
    // Custom TV버전06: the subtitle sheet (title null) — 꺼짐 under the tracks right above
    // 자막 추가, and the 자막 위아래 위치 slider right below the top search pill row.
    offAtBottom: Boolean = false,
    subPositionPercent: Int? = null,
    onStepSubPosition: ((Int) -> Unit)? = null,
    onResetSubPosition: (() -> Unit)? = null,
) {
    val focus = remember { FocusRequester() }
    BackHandler { onDismiss() }
    // Open with focus on the CURRENTLY-selected track (so re-opening to change it lands on the right row),
    // else the "Off" row if nothing's selected, else the first track. The requestFocus must run from
    // INSIDE the target row (below) — a top-level LaunchedEffect fires before the LazyColumn has composed
    // that row, so requestFocus would throw "not initialized" and focus would fall back to the first item.
    val selectedIndex = tracks.indexOfFirst { it.selected }
    val focusOff = onOff != null && selectedIndex < 0
    // Custom TV버전06: the top pill row (OpenSubtitles 검색 + folder) and the position slider sit
    // above the track list on the subtitle sheet; the item indices below count them.
    val hasAddSection = onSelectLocalSubtitle != null || onFindSubtitleInFolder != null
    val topSearchRow = onSearchSubtitles != null || hasAddSection
    val positionRow = subPositionPercent != null && onStepSubPosition != null
    val headerCount = (if (topSearchRow) 1 else 0) + (if (positionRow) 1 else 0)
    val offCount = if (onOff != null && !offAtBottom) 1 else 0
    val emptyNoteCount = if (tracks.isEmpty() && onOff == null) 1 else 0
    val offItem = if (onOff == null) 0 else if (offAtBottom) headerCount + emptyNoteCount + tracks.size else headerCount
    // Safety net: the per-row one-shot requestFocus below can fire while the dialog window is still
    // mid-transition (seen on HDR/HDR10/DTS streams, whose surface re-layout delays window focus) or
    // before the engine has reported the tracks at all — leaving the dialog with NO focused row and
    // the D-pad locked out. Retry over a few frames, and re-run whenever the track list (re)arrives.
    // The selected row can sit beyond the LazyColumn viewport (e.g. subtitle 11 of 20): it never
    // composes, its focusRequester never attaches, and focus falls back to the first row ("Off").
    // Scroll it into view before requesting focus.
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(tracks.size, selectedIndex, onOff != null, topSearchRow, positionRow) {
        val target = when {
            selectedIndex >= 0 -> headerCount + offCount + selectedIndex
            onOff != null -> offItem
            else -> 0
        }
        repeat(10) {
            androidx.compose.runtime.withFrameNanos { }
            runCatching { listState.scrollToItem(target) }
            if (runCatching { focus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            delay(50)
        }
    }
    DialogScaffold(title = title, onDismiss = onDismiss, state = listState) {
        if (topSearchRow) {
            item(key = "subtitle-top-row") {
                SubtitleTopSearchRow(
                    onSearch = onSearchSubtitles,
                    onFolder = onFindSubtitleInFolder ?: onSelectLocalSubtitle,
                )
            }
        }
        if (positionRow) {
            item(key = "subtitle-position-row") {
                SubtitlePositionRow(
                    percent = subPositionPercent ?: 0,
                    onStep = onStepSubPosition ?: {},
                    onReset = onResetSubPosition,
                )
            }
        }
        if (tracks.isEmpty() && onOff == null) {
            item { Text(stringResource(R.string.player_no_tracks), style = stageText(18, 400), color = StageColors.Muted, modifier = Modifier.padding(vertical = 10.mpx)) }
        }
        if (onOff != null && !offAtBottom) {
            item(key = "off-row") {
                if (focusOff) LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos {}; runCatching { focus.requestFocus() } }
                TrackPillRow(
                    label = stringResource(R.string.common_off),
                    selected = selectedIndex < 0,
                    modifier = if (focusOff) Modifier.focusRequester(focus) else Modifier,
                    onClick = onOff,
                )
            }
        }
        items(tracks.size) { index ->
            val track = tracks[index]
            val focusThis = index == selectedIndex || (selectedIndex < 0 && onOff == null && index == 0)
            if (focusThis) LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos {}; runCatching { focus.requestFocus() } }
            TrackPillRow(
                // Image-based subs (PGS/VOBSUB/DVB) play via the ExoPlayer handoff on VOD — mark them so
                // it's clear they're a different kind of track, but they're fully selectable.
                label = if (!track.image) track.displayLabel() else stringResource(R.string.player_image_track, track.displayLabel()),
                selected = track.selected,
                modifier = if (focusThis) Modifier.focusRequester(focus) else Modifier,
                onClick = { onSelect(track) },
            )
        }
        if (onOff != null && offAtBottom) {
            item(key = "off-row-bottom") {
                if (focusOff) LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos {}; runCatching { focus.requestFocus() } }
                OffSmallRow(
                    label = stringResource(R.string.common_off),
                    checked = selectedIndex < 0,
                    onClick = onOff,
                    modifier = if (focusOff) Modifier.focusRequester(focus) else Modifier,
                )
            }
        }
        // ADD SUBTITLES (subtitles dialog, movie/episode only) — local file / folder. The
        // OpenSubtitles search lives in the top pill row above (Custom TV버전06).
        if (hasAddSection) {
            item { tv.own.owntv.ui.stage.StagePopupLabel(stringResource(R.string.player_add_subtitles), Modifier.padding(top = 12.mpx)) }
            if (onSelectLocalSubtitle != null) {
                item { ActionRow(stringResource(R.string.player_select_local_subtitle), OwnTVIcon.FOLDER, onSelectLocalSubtitle) }
            }
            if (onFindSubtitleInFolder != null) {
                item { ActionRow(stringResource(R.string.player_subtitle_find_in_folder), OwnTVIcon.FOLDER, onFindSubtitleInFolder) }
            }
        }
        // ADJUST (subtitles dialog): timing panel for the active subtitle.
        if (onAdjustSubDelay != null) {
            item { tv.own.owntv.ui.stage.StagePopupLabel(stringResource(R.string.player_adjust), Modifier.padding(top = 12.mpx)) }
            item {
                StepperRow(
                    title = stringResource(R.string.player_subtitle_timing),
                    value = formatSubDelay(subDelayMs),
                    step = SUB_DELAY_STEP_MS,
                    canStep = { it in -SUB_DELAY_MAX_MS..SUB_DELAY_MAX_MS },
                    current = subDelayMs,
                    onStep = onAdjustSubDelay,
                    onClick = onResetSubDelay,
                )
            }
        }
        if (audioDelayTunneled && audioDelayMs != null && (audioDelayRemembered || audioDelayMs != 0)) {
            item {
                Text(
                    stringResource(R.string.player_av_sync_tunneled, formatDelay(audioDelayMs)),
                    style = stageText(16, 500), color = StageColors.Muted,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.mpx),
                )
            }
        } else if (onAdjustAudioDelay != null) {
            item {
                // 25 ms steps, matching Settings: what this corrects is the display's own picture-processing
                // delay, which lands in the tens of milliseconds — 50 ms could bracket it but not hit it.
                StepperRow(
                    title = stringResource(R.string.player_av_sync),
                    value = formatDelay(audioDelayMs ?: 0),
                    step = AV_SYNC_STEP_MS,
                    canStep = { it in -5_000..5_000 },
                    current = audioDelayMs ?: 0,
                    onStep = onAdjustAudioDelay,
                )
            }
            // Lip-sync error belongs to the stream, not to the user: this keeps the offset for THIS
            // film or channel, so it comes back next time without following you onto anything else.
            if (onToggleRememberAudioDelay != null) {
                item {
                    tv.own.owntv.ui.stage.StagePopupOption(
                        title = stringResource(R.string.player_av_sync_remember),
                        onClick = onToggleRememberAudioDelay,
                        leading = { f -> tv.own.owntv.ui.stage.StagePopupCheck(audioDelayRemembered, f) },
                    )
                }
            }
        }
    }
}

/**
 * Custom TV버전06: the subtitle sheet's top pill row — the centred OpenSubtitles 검색 glass pill
 * and a matching glass folder button right beside it (local file / folder picker). Both are
 * focusable Stage surfaces, so the remote reaches them with ▲ from the slider / track list.
 */
@Composable
private fun SubtitleTopSearchRow(onSearch: (() -> Unit)?, onFolder: (() -> Unit)?) {
    val a = stageAccent
    val searchFocus = remember { FocusRequester() }
    val folderFocus = remember { FocusRequester() }
    Row(
        Modifier.fillMaxWidth().padding(bottom = 10.mpx),
        horizontalArrangement = Arrangement.spacedBy(10.mpx, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onSearch != null) {
            val label = stringResource(R.string.player_search_subtitles)
            StageSurface(
                onClick = onSearch,
                radius = 34.mpx,
                focusStyle = StageFocus.FX,
                idle = Modifier.stageGlass(34.mpx, overContent = true),
                modifier = Modifier.height(56.mpx).focusRequester(searchFocus),
            ) { focused ->
                Row(
                    Modifier.padding(horizontal = 26.mpx),
                    horizontalArrangement = Arrangement.spacedBy(10.mpx),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OwnTVIcon(OwnTVIcon.SEARCH, if (focused) a.accent else StageColors.Text, Modifier.size(22.mpx))
                    Text(
                        label,
                        style = stageText(20, 700),
                        color = if (focused) a.accent else StageColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (onFolder != null) {
            val description = stringResource(R.string.player_subtitle_find_in_folder)
            StageSurface(
                onClick = onFolder,
                radius = 34.mpx,
                focusStyle = StageFocus.FX,
                idle = Modifier.stageGlass(34.mpx, overContent = true),
                modifier = Modifier.height(56.mpx).width(84.mpx).focusRequester(folderFocus).semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) { focused ->
                OwnTVIcon(OwnTVIcon.FOLDER, if (focused) a.accent else StageColors.Text, Modifier.size(24.mpx))
            }
        }
    }
}

/**
 * Custom TV버전06: 자막 위아래 위치 — the owner's subtitle popup: title and % readout, the one-line
 * explanation, and a horizontal bar. ◀ ▶ move the subtitle down/up by [SubtitleTuningStore.BOTTOM_STEP_PERCENT]
 * (0 % = bottom edge); OK resets to 0 %. Full D-pad focus: it is an ordinary row in the dialog's list.
 */
@Composable
private fun SubtitlePositionRow(
    percent: Int,
    onStep: (Int) -> Unit,
    onReset: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val a = stageAccent
    val max = SubtitleTuningStore.MAX_BOTTOM_PERCENT
    val step = SubtitleTuningStore.BOTTOM_STEP_PERCENT
    val value = percent.coerceIn(SubtitleTuningStore.MIN_BOTTOM_PERCENT, max)
    val fraction = value / max.toFloat()
    // The palette's ink is a @Composable getter: read it here, before the draw lambda.
    val ink = StageColors.Ink
    StageSurface(
        onClick = { onReset?.invoke() },
        radius = 16.mpx,
        focusStyle = StageFocus.FX,
        idle = Modifier.background(StageColors.Ink.copy(alpha = 0.05f), RoundedCornerShape(16.mpx)),
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 10.mpx)
            .onPreviewKeyEvent { e ->
                val delta = when (e.key) {
                    Key.DirectionLeft -> -step
                    Key.DirectionRight -> step
                    else -> return@onPreviewKeyEvent false
                }
                if (e.type == KeyEventType.KeyDown) onStep(delta)
                true
            },
    ) { focused ->
        androidx.compose.foundation.layout.Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.mpx, vertical = 14.mpx),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.settings_subtitle_vertical_position),
                    style = stageText(20, 700),
                    color = if (focused) a.accent else StageColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.player_percent, value),
                    style = stageText(19, 700),
                    color = if (focused) a.accent else StageColors.Muted,
                    maxLines = 1,
                )
            }
            Text(
                stringResource(R.string.settings_subtitle_vertical_position_desc),
                style = stageText(15, 500),
                color = StageColors.Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.mpx),
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.mpx)
                    .height(18.mpx)
                    .drawBehind {
                        val cy = size.height / 2f
                        val track = 5.mpx.toPx()
                        val r = CornerRadius(track / 2f)
                        drawRoundRect(ink.copy(alpha = 0.18f), topLeft = Offset(0f, cy - track / 2f), size = Size(size.width, track), cornerRadius = r)
                        drawRoundRect(a.accent.copy(alpha = if (focused) 1f else 0.85f), topLeft = Offset(0f, cy - track / 2f), size = Size(size.width * fraction, track), cornerRadius = r)
                        val cx = (size.width - 18.mpx.toPx()).coerceAtLeast(0f) * fraction + 9.mpx.toPx()
                        drawCircle(a.accent, radius = 9.mpx.toPx(), center = Offset(cx.coerceIn(9.mpx.toPx(), size.width - 9.mpx.toPx()), cy))
                    },
            )
        }
    }
}

/**
 * Custom TV버전06: a subtitle / audio track row — a pill-shaped Stage FX row. The selected row
 * carries the purple (#A46BFF) → pink (#FF5FA8) gradient pill border and one bare mint ✓;
 * unselected rows carry no checkbox, radio or oval outline at all.
 */
@Composable
private fun TrackPillRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val a = stageAccent
    val shape = RoundedCornerShape(50)
    StageSurface(
        onClick = onClick,
        radius = 34.mpx,
        focusStyle = StageFocus.FX,
        idle = if (selected) Modifier.background(StageColors.Ink.copy(alpha = 0.10f), shape) else Modifier,
        modifier = modifier.fillMaxWidth().height(68.mpx),
    ) { focused ->
        Row(
            Modifier.fillMaxSize().then(if (selected) Modifier.trackPillRim() else Modifier).padding(horizontal = 24.mpx),
            horizontalArrangement = Arrangement.spacedBy(14.mpx),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = stageText(21, 600),
                color = if (focused) a.accent else StageColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) OwnTVIcon(OwnTVIcon.CHECK, a.accent, Modifier.size(24.mpx))
        }
    }
}

private val TrackPillStart = Color(0xFFA46BFF)
private val TrackPillEnd = Color(0xFFFF5FA8)

/** The purple → pink gradient pill border of the selected track row. */
private fun Modifier.trackPillRim(): Modifier = drawBehind {
    val stroke = 3.mpx.toPx()
    val half = stroke / 2f
    drawRoundRect(
        brush = Brush.linearGradient(
            colors = listOf(TrackPillStart, TrackPillEnd),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        ),
        topLeft = Offset(half, half),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius((size.height / 2f - half).coerceAtLeast(0f)),
        style = Stroke(stroke),
    )
}

/**
 * Custom TV버전06: the subtitle sheet's 꺼짐 row — smaller and compact, right above the 자막 추가
 * section.
 */
@Composable
private fun OffSmallRow(
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val a = stageAccent
    StageSurface(
        onClick = onClick,
        radius = 14.mpx,
        focusStyle = StageFocus.FX,
        modifier = modifier.fillMaxWidth().height(44.mpx),
    ) { focused ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.mpx),
            horizontalArrangement = Arrangement.spacedBy(10.mpx),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = stageText(17, 600),
                color = if (focused) a.accent else StageColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (checked) OwnTVIcon(OwnTVIcon.CHECK, a.accent, Modifier.size(19.mpx))
        }
    }
}

/**
 * Requests [focus] with retries: dialog-window content composes a frame or two after the calling
 * effect starts, so a one-shot requestFocus can fire before the target row exists and silently fail.
 */
private suspend fun requestFocusRetrying(focus: FocusRequester) {
    repeat(10) {
        androidx.compose.runtime.withFrameNanos {}
        if (runCatching { focus.requestFocus() }.getOrDefault(false)) return
        delay(50)
    }
}

@Composable
private fun formatDelay(ms: Int): String = when {
    ms == 0 -> stringResource(R.string.player_delay_zero)
    ms > 0 -> stringResource(R.string.player_delay_positive, ms)
    else -> stringResource(R.string.player_delay_negative, ms)
}

@Composable
internal fun SpeedDialog(current: Double, onSelect: (Double) -> Unit, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusRetrying(focus) }
    BackHandler { onDismiss() }
    val selectedIndex = SPEEDS.indexOfFirst { kotlin.math.abs(it - current) < 0.01 }.coerceAtLeast(0)
    DialogScaffold(title = stringResource(R.string.settings_playback_speed), onDismiss = onDismiss) {
        items(SPEEDS.size) { index ->
            val speed = SPEEDS[index]
            OptionRow(
                label = if (speed == 1.0) stringResource(R.string.player_speed_normal) else stringResource(R.string.player_speed, localizedDecimal(speed)),
                selected = kotlin.math.abs(speed - current) < 0.01,
                modifier = if (index == selectedIndex) Modifier.focusRequester(focus) else Modifier,
                onClick = { onSelect(speed) },
            )
        }
    }
}

/**
 * The sleep timer's choices, the phone's sheet in the television's dialog: Off while one is
 * running, the shared minute choices, "End of programme" only when the guide says when that is, and
 * "End of movie / episode" only while one plays.
 * The title turns into the countdown while a timer runs, so re-opening it says what is set.
 */
@Composable
internal fun SleepTimerDialog(
    timer: SleepTimer,
    /** When the programme on air ends; null offers no such row. */
    programmeEndMs: Long?,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusRetrying(focus) }
    BackHandler { onDismiss() }
    val remaining by timer.remainingMs.collectAsStateWithLifecycle()
    val title = remaining?.let {
        stringResource(R.string.player_sleep_timer_remaining, stringResource(R.string.player_duration_minutes, SleepTimer.minutesLeft(it)))
    } ?: stringResource(R.string.player_sleep_timer)
    // Read once, as the dialog opens: the rows must not change under the D-pad while it is up.
    val running = remember { remaining != null }
    val endKind = remember { timer.itemEndKind() }
    DialogScaffold(title = title, onDismiss = onDismiss) {
        if (running) {
            item {
                OptionRow(
                    label = stringResource(R.string.common_off),
                    selected = false,
                    modifier = Modifier.focusRequester(focus),
                    onClick = { timer.cancel(); onDismiss() },
                )
            }
        }
        items(SleepTimer.CHOICES_MINUTES.size) { index ->
            val minutes = SleepTimer.CHOICES_MINUTES[index]
            OptionRow(
                label = stringResource(R.string.player_duration_minutes, minutes),
                selected = false,
                modifier = if (!running && index == 0) Modifier.focusRequester(focus) else Modifier,
                onClick = { timer.start(minutes * 60_000L); onDismiss() },
            )
        }
        programmeEndMs?.takeIf { it > System.currentTimeMillis() }?.let { endMs ->
            item {
                OptionRow(
                    label = stringResource(R.string.player_sleep_timer_end_of_programme),
                    selected = false,
                    onClick = { timer.start(endMs - System.currentTimeMillis()); onDismiss() },
                )
            }
        }
        endKind?.let { kind ->
            item {
                OptionRow(
                    label = stringResource(if (kind == SleepTimer.EndKind.EPISODE) R.string.player_sleep_timer_end_of_episode else R.string.player_sleep_timer_end_of_movie),
                    selected = false,
                    onClick = { timer.startUntilItemEnd(); onDismiss() },
                )
            }
        }
        item { ScreenOffRow() }
    }
}

/**
 * "Also turn off the screen": ticked is the system grant itself ([ScreenOff]), so it is re-read after
 * the system screen answers rather than stored. A set with no such screen says so instead.
 */
@Composable
private fun ScreenOffRow(screenOff: ScreenOff = koinInject()) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(screenOff.isAllowed()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { allowed = screenOff.isAllowed() }
    tv.own.owntv.ui.stage.StagePopupOption(
        title = stringResource(R.string.player_sleep_timer_screen_off),
        leading = { f -> tv.own.owntv.ui.stage.StagePopupCheck(allowed, f) },
        onClick = {
            if (allowed) {
                screenOff.revoke()
                allowed = false
            } else {
                runCatching { tv.own.owntv.features.pip.startAsHandOff(screenOff.requestIntent()) { ask.launch(it) } }.onFailure {
                    android.widget.Toast.makeText(context, R.string.player_sleep_timer_screen_off_unavailable, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        },
    )
}

@Composable
internal fun ZoomDialog(current: ZoomMode, onSelect: (ZoomMode) -> Unit, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusRetrying(focus) }
    BackHandler { onDismiss() }
    // Land focus on the current mode (not always the first row) so re-opening starts on your selection.
    val selectedIndex = ZoomMode.entries.indexOf(current).coerceAtLeast(0)
    // Opened by holding OK on the aspect button: the hold's repeats must not pick the focused row.
    DialogScaffold(
        title = stringResource(R.string.settings_player_zoom),
        onDismiss = onDismiss,
        modifier = Modifier.longPressMenuGuard(),
    ) {
        items(ZoomMode.entries.size) { index ->
            val mode = ZoomMode.entries[index]
            OptionRow(label = stringResource(mode.labelRes), selected = mode == current, modifier = if (index == selectedIndex) Modifier.focusRequester(focus) else Modifier, onClick = { onSelect(mode) })
        }
    }
}

/** Auto (Settings → Maximum video quality), then every height this stream offers, highest first. */
/**
 * "Sources": the playing channel and its other versions, best picture first, the one on screen ringed.
 * Each row names the version, then its category and playlist, with the provider's quality marks at the
 * end. Opens once the list is read (a quick indexed lookup, then cached for the channel).
 */
@Composable
internal fun SourcesDialog(sources: HudSources, onDismiss: () -> Unit) {
    val versions by produceState<List<tv.own.owntv.core.live.ChannelVersion>?>(null) { value = sources.load() }
    val list = versions ?: return
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusRetrying(focus) }
    BackHandler { onDismiss() }
    val separator = stringResource(R.string.content_epg_bits_separator)
    val focusIndex = list.indexOfFirst { it.channel.id == sources.playingId }.coerceAtLeast(0)
    DialogScaffold(title = stringResource(R.string.player_tool_sources), onDismiss = onDismiss) {
        items(list.size) { index ->
            val v = list[index]
            val playing = v.channel.id == sources.playingId
            tv.own.owntv.ui.stage.StagePopupOption(
                title = v.name,
                subtitle = listOfNotNull(v.categoryName, v.playlistName).filter { it.isNotBlank() }.distinct().joinToString(separator).ifEmpty { null },
                value = v.tags.joinToString(" ").ifEmpty { null },
                chosen = playing,
                modifier = if (index == focusIndex) Modifier.focusRequester(focus) else Modifier,
                leading = { f -> tv.own.owntv.ui.stage.StagePopupRadio(playing, f) },
                onClick = { onDismiss(); if (!playing) sources.onPick(v.channel) },
            )
        }
        // Only the channel itself: say so, rather than leave a list of one that looks like a fault.
        if (list.size <= 1) item {
            tv.own.owntv.ui.stage.StagePopupOption(title = stringResource(R.string.player_sources_none), onClick = onDismiss, enabled = false)
        }
    }
}

@Composable
internal fun QualityDialog(heights: List<Int>, current: Int?, onSelect: (Int?) -> Unit, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusRetrying(focus) }
    BackHandler { onDismiss() }
    val options: List<Int?> = listOf<Int?>(null) + heights
    val selectedIndex = options.indexOf(current).coerceAtLeast(0)
    DialogScaffold(title = stringResource(R.string.player_tool_quality), onDismiss = onDismiss) {
        items(options.size) { index ->
            val height = options[index]
            OptionRow(
                label = if (height == null) stringResource(R.string.settings_auto) else stringResource(R.string.settings_video_quality_lines, height),
                selected = height == current,
                modifier = if (index == selectedIndex) Modifier.focusRequester(focus) else Modifier,
                onClick = { onSelect(height) },
            )
        }
    }
}

@Composable
internal fun VolumeDialog(player: PlaybackEngine, onDismiss: () -> Unit) {
    val volume by player.volume.collectAsStateWithLifecycle()
    // Mute the channel and "–" disables; without the shared guard focus died there (see
    // [tv.own.owntv.ui.components.rememberStepperFocus]).
    val steppers = tv.own.owntv.ui.components.rememberStepperFocus(
        plusEnabled = volume < 150,
        minusEnabled = volume > 0,
    )
    // Real dialog window for the same focus isolation as DialogScaffold (see there).
    tv.own.owntv.ui.stage.StagePopup(
        onDismiss = onDismiss, title = stringResource(R.string.player_volume), eyebrow = null, width = 640.mpx,
        buttons = {
            tv.own.owntv.ui.stage.StageButton(stringResource(if (volume == 0) R.string.player_unmute else R.string.player_mute), onClick = { player.toggleMute() }, height = 56.mpx, textSize = 19)
            tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_done), onClick = onDismiss, height = 56.mpx, textSize = 19, tinted = true)
        },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.mpx, Alignment.CenterHorizontally)) {
            StepButton(stringResource(R.string.common_minus), enabled = volume > 0, modifier = Modifier.focusRequester(steppers.minus)) { player.adjustVolumeByUser(-5) }
            Text(stringResource(R.string.player_percent, volume), style = stageText(44, 800), color = stageAccent.accent, modifier = Modifier.width(160.mpx), textAlign = TextAlign.Center)
            StepButton(stringResource(R.string.common_plus), enabled = volume < 150, modifier = Modifier.focusRequester(steppers.plus)) { player.adjustVolumeByUser(5) }
        }
    }
}

@Composable
private fun formatSubDelay(ms: Int): String = when {
    ms == 0 -> stringResource(R.string.player_subtitle_delay_zero)
    ms > 0 -> stringResource(R.string.player_subtitle_delay_positive, ms / 1000.0)
    else -> stringResource(R.string.player_subtitle_delay_negative, -ms / 1000.0)
}

/**
 * The settings-row stepper in a popup: the row holds focus, ◀ ▶ move [current] by [step] while
 * [canStep] allows the result, and the value sits on the right as "− 0 ms +".
 */
@Composable
private fun StepperRow(title: String, value: String, step: Int, canStep: (Int) -> Boolean, current: Int, onStep: (Int) -> Unit, onClick: () -> Unit = {}) {
    tv.own.owntv.ui.stage.StagePopupOption(
        title = title,
        onClick = onClick,
        modifier = Modifier.onPreviewKeyEvent { e ->
            val delta = when (e.key) {
                Key.DirectionLeft -> -step
                Key.DirectionRight -> step
                else -> return@onPreviewKeyEvent false
            }
            if (e.type == KeyEventType.KeyDown && canStep(current + delta)) onStep(delta)
            true
        },
        trailing = { tv.own.owntv.ui.stage.StageStepper(value) },
    )
}

/** A round − / + on the volume popup: a Stage button, dimmed while it can go no further. */
@Composable
private fun StepButton(label: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    tv.own.owntv.ui.stage.StageButton(label, onClick = { if (enabled) onClick() }, round = true, height = 72.mpx, textSize = 30, modifier = modifier.alpha(if (enabled) 1f else 0.45f))
}

/**
 * The player's pick-one popups (tracks, speed, zoom, quality, sleep timer) as Stage popups: the title,
 * then `.opt` rows. A REAL dialog window, not an in-place overlay: it owns the D-pad focus scope, so
 * nothing in the HUD behind it (play button, catch-all focusable, stream-info chips) can compete for or
 * steal focus — which is what intermittently locked the subtitle/audio pickers out of focus on
 * codec-heavy (HDR/DTS) streams. Back is handled by the window itself via onDismissRequest.
 */
@Composable
private fun DialogScaffold(
    title: String?,
    onDismiss: () -> Unit,
    // Applied to the list, so it sees the rows' keys first (a guard against a still-held OK).
    modifier: Modifier = Modifier,
    state: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    tv.own.owntv.ui.stage.StagePopup(onDismiss = onDismiss, title = title, eyebrow = null, width = 640.mpx, scroll = false) {
        LazyColumn(state = state, modifier = Modifier.weight(1f, fill = false).then(modifier), verticalArrangement = Arrangement.spacedBy(4.mpx), content = content)
    }
}

/** `.opt` with a radio: one of a list, the current one ringed. */
@Composable
private fun OptionRow(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    tv.own.owntv.ui.stage.StagePopupOption(
        title = label, onClick = onClick, modifier = modifier, chosen = selected,
        leading = { f -> tv.own.owntv.ui.stage.StagePopupRadio(selected, f) },
    )
}

/** `.opt` that opens something (search, a file, the timing panel): its icon instead of a radio. */
@Composable
private fun ActionRow(label: String, icon: OwnTVIcon, onClick: () -> Unit) {
    tv.own.owntv.ui.stage.StagePopupOption(title = label, onClick = onClick, leading = { tv.own.owntv.ui.stage.StagePopupIcon(icon) })
}
