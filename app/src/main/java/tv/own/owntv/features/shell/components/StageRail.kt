package tv.own.owntv.features.shell.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import tv.own.owntv.R
import tv.own.owntv.core.nav.MainSection
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.stage.stageGlass
import tv.own.owntv.ui.theme.LocalStagePalette
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.mpxSp
import tv.own.owntv.ui.theme.stageText

/**
 * Custom TV버전02: the navigation moved from the left rail to a floating bottom pill bar.
 * [BottomBarHeight] is the pill's height in design pixels and [BottomBarReserve] the room the shell
 * keeps clear at the bottom of the content so nothing sits under the bar.
 */
val BottomBarHeight = 92.mpx
val BottomBarReserve = 124.mpx

/** The pill's corner radius: a full capsule end. */
private val BottomBarRadius = 46.mpx

/** The quiet purple → pink rim drawn around the outer pill only (owner's Mobile 버전14 look). */
private val BottomBarRim = listOf(Color(0xFF9B6BFF), Color(0xFFD851DC), Color(0xFFFF7AA8))

/**
 * What the bar's "Now Playing" cell shows: whether Audio Mode is running (its equaliser mark) and
 * whether the docked window is playing.
 */
data class NowPlayingRail(val logoUrl: String?, val audioMode: Boolean, val playing: Boolean)

/** The bar order: Search first, Sports then the Guide right after Live TV, More last. */
private val StageRailOrder = listOf(
    MainSection.SEARCH, MainSection.HOME, MainSection.LIVE_TV, MainSection.SPORTS, MainSection.EPG,
    MainSection.MOVIES, MainSection.SERIES, MainSection.DOWNLOADS, MainSection.FILES,
)

/**
 * Where content starts below the top-right cluster (34 + its 68 height + a gap) on screens that have not
 * been redrawn for Stage yet. Each screen's own phase takes this away as it gets the full canvas.
 */
val StageContentTop = 110.mpx

/**
 * Custom TV버전02: the bottom navigation bar — a floating, colourless translucent glass capsule along
 * the bottom of the screen, replacing the old left-hand Stage rail.
 *
 * - Every destination the rail carried is still here (Search, Home, Live TV, Sports, the TV Guide,
 *   Movies, Series, Downloads, Files, More), plus the Now Playing cell while a mini/audio player is
 *   docked, the profile (OK switches profile, a long press picks the avatar) and the red 타이젠튜브
 *   button at the far right that launches TizenTube Cobalt directly.
 * - The subtle purple → pink gradient rim is drawn on the outer pill only. Inside, the selected tab
 *   carries a soft translucent grey pill fill (no coloured rim on individual tabs, as the owner asked
 *   for the Mobile 버전14 look); the tab that currently holds D-pad focus brightens its fill and ink.
 * - D-pad: ◀ ▶ move across the cells; at either end the move is cancelled (no dead end). ▲ from
 *   anywhere on the bar returns focus to the content (through the screen's own entry hook when it has
 *   one, exactly as ▶ out of the old rail did). The shell routes ▼ from the content into this bar.
 * - Entering the bar always lands on the selected section, never on whatever cell happens to line up.
 */
@Composable
fun StageBottomBar(
    selected: MainSection,
    visibleSections: Set<MainSection>,
    onSelect: (MainSection) -> Unit,
    profileName: String,
    onSwitchProfile: () -> Unit,
    onPickAvatar: () -> Unit,
    modifier: Modifier = Modifier,
    /** The profile's drawn avatar (-1 = none) and its own picture (blank = none). */
    avatarId: Int = -1,
    avatarPath: String = "",
    selectedItemFocusRequester: FocusRequester,
    contentFocusRequester: FocusRequester,
    /** A screen's own way into its content (Home returns to the exact control left from). */
    enterContent: (() -> Boolean)? = null,
    onFocused: () -> Unit,
    nowPlaying: NowPlayingRail?,
    onNowPlaying: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var hasFocus by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // Search, Settings and More all land on a bar item: Search has its own, Settings lives behind More.
    val focusSection = when {
        selected == MainSection.SETTINGS || selected == MainSection.MORE -> MainSection.MORE
        selected == MainSection.SEARCH || selected in visibleSections -> selected
        else -> StageRailOrder.firstOrNull { it in visibleSections } ?: MainSection.MORE
    }
    val items = StageRailOrder.filter { it == MainSection.SEARCH || it in visibleSections } + MainSection.MORE
    val shape = RoundedCornerShape(BottomBarRadius)
    val rimBrush = Brush.horizontalGradient(BottomBarRim.map { it.copy(alpha = 0.62f) })
    val tizenLabel = stringResource(R.string.tizen_tube_label)
    val upToContent: () -> Unit = {
        scope.launch {
            withFrameNanos { }
            if (enterContent?.invoke() != true) runCatching { contentFocusRequester.requestFocus() }
            Unit
        }
    }
    Box(modifier.padding(bottom = 18.mpx), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .height(BottomBarHeight)
                // Colourless translucent glass pane, then the quiet purple → pink rim on the outer pill.
                .stageGlass(BottomBarRadius, overContent = true)
                .border(BorderStroke(2.mpx, rimBrush), shape)
                .padding(horizontal = 12.mpx)
                .focusGroup()
                .onFocusChanged { state ->
                    // Every entry from the content lands on the selected section, not on whatever cell
                    // happens to line up; moves inside the bar do not re-trigger this.
                    val entered = state.hasFocus && !hasFocus
                    hasFocus = state.hasFocus
                    if (state.hasFocus) onFocused()
                    if (entered) scope.launch { runCatching { selectedItemFocusRequester.requestFocus() } }
                }
                .focusProperties {
                    onExit = {
                        when (requestedFocusDirection) {
                            // ▲ always leaves for the content. Focus cannot be moved from inside a
                            // focus change: stop this one, then let the screen place focus next frame.
                            FocusDirection.Up -> {
                                cancelFocusChange()
                                upToContent()
                            }
                            // ◀ ▶ at either end, and ▼, have nowhere to go: stay on the bar rather
                            // than wandering into a pill or a list behind it.
                            FocusDirection.Left, FocusDirection.Right, FocusDirection.Down -> cancelFocusChange()
                            else -> Unit
                        }
                    }
                },
            horizontalArrangement = Arrangement.spacedBy(6.mpx),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (nowPlaying != null) {
                val label = stringResource(R.string.shell_now_playing)
                BottomBarCell(
                    label = label,
                    selected = false,
                    onClick = onNowPlaying,
                    modifier = Modifier.weight((label.length + 3).toFloat()),
                ) { tint ->
                    OwnTVIcon(
                        if (nowPlaying.audioMode) OwnTVIcon.EQ else OwnTVIcon.PLAY,
                        tint,
                        Modifier.size(26.mpx),
                        filled = !nowPlaying.audioMode,
                    )
                }
            }
            items.forEach { section ->
                val label = stringResource(section.labelRes)
                val active = section == selected ||
                    (section == MainSection.MORE && selected == MainSection.SETTINGS)
                BottomBarCell(
                    label = label,
                    selected = active,
                    onClick = { onSelect(section) },
                    modifier = Modifier
                        .weight((label.length + 3).toFloat())
                        .then(if (section == focusSection) Modifier.focusRequester(selectedItemFocusRequester) else Modifier),
                ) { tint -> OwnTVIcon(section.stageIcon, tint, Modifier.size(26.mpx)) }
            }
            BarDivider()
            BottomBarProfile(
                name = profileName,
                avatarId = avatarId,
                avatarPath = avatarPath,
                onClick = onSwitchProfile,
                onLongClick = onPickAvatar,
            )
            BarDivider()
            // Custom TV버전02: right end of the bar — launches the installed TizenTube Cobalt app.
            BottomBarCell(
                label = tizenLabel,
                selected = false,
                onClick = { launchTizenTube(context) },
                modifier = Modifier.weight((tizenLabel.length + 3).toFloat()),
            ) { _ -> TizenTubeMark(Modifier.size(28.mpx)) }
        }
    }
}

private val MainSection.stageIcon: OwnTVIcon
    get() = when (this) {
        MainSection.SEARCH -> OwnTVIcon.SEARCH
        MainSection.HOME -> OwnTVIcon.HOME
        MainSection.LIVE_TV -> OwnTVIcon.LIVE_TV
        MainSection.EPG -> OwnTVIcon.EPG
        MainSection.SPORTS -> OwnTVIcon.SPORTS
        MainSection.MOVIES -> OwnTVIcon.MOVIES
        MainSection.SERIES -> OwnTVIcon.SERIES
        MainSection.DOWNLOADS -> OwnTVIcon.DOWNLOADS
        MainSection.FILES -> OwnTVIcon.FOLDER
        MainSection.MORE, MainSection.SETTINGS -> OwnTVIcon.TILES
    }

@Composable
private fun BarDivider() {
    Box(
        Modifier
            .padding(horizontal = 6.mpx)
            .width(1.mpx)
            .height(40.mpx)
            .background(StageColors.Ink.copy(alpha = 0.12f)),
    )
}

/**
 * One cell of the bottom bar. Selected = a soft translucent grey pill fill with full-strength ink and
 * no coloured rim; focused = a brighter translucent fill with white ink. The label shrinks a step
 * (down to 15 px) before it could ever be cut off.
 */
@Composable
private fun BottomBarCell(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    leading: @Composable (tint: Color) -> Unit,
) {
    val palette = LocalStagePalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(18.mpx)
    val ink = palette.ink
    val fill = when {
        focused -> ink.copy(alpha = if (palette.isLight) 0.14f else 0.24f)
        selected -> ink.copy(alpha = if (palette.isLight) 0.10f else 0.13f)
        else -> null
    }
    val tint = if (focused || selected) StageColors.Text else StageColors.NavText
    Row(
        modifier
            .height(68.mpx)
            .clip(shape)
            .then(if (fill != null) Modifier.background(fill, shape) else Modifier)
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Tab,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
                },
            )
            .padding(horizontal = 10.mpx),
        horizontalArrangement = Arrangement.spacedBy(8.mpx, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading(tint)
        BasicText(
            text = label,
            style = stageText(20, if (focused || selected) 800 else 600).copy(color = tint, textAlign = TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 15.mpxSp, maxFontSize = 20.mpxSp, stepSize = 0.5.mpxSp),
        )
    }
}

/**
 * The profile cell: the avatar (OK switches profile; a long press changes the avatar), followed by the
 * profile's name when it fits.
 */
@Composable
private fun BottomBarProfile(
    name: String,
    avatarId: Int,
    avatarPath: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val palette = LocalStagePalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val initial = name.trim().take(1).uppercase().ifEmpty { "?" }
    val shape = RoundedCornerShape(18.mpx)
    val fill = if (focused) palette.ink.copy(alpha = if (palette.isLight) 0.14f else 0.24f) else null
    Row(
        Modifier
            .height(68.mpx)
            .clip(shape)
            .then(if (fill != null) Modifier.background(fill, shape) else Modifier)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 10.mpx),
        horizontalArrangement = Arrangement.spacedBy(8.mpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RailAvatar(initial, size = 42, textSize = 19, avatarId = avatarId, imagePath = avatarPath)
        BasicText(
            text = name,
            style = stageText(19, 700).copy(color = if (focused) StageColors.Text else StageColors.NavText),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 150.mpx),
        )
    }
}

/** The 타이젠튜브 badge red (deeper than the YouTube mark it must not pretend to be). */
private val TizenTubeRed = Color(0xFFE0283C)

/**
 * Custom TV버전02: a small red TV with an antenna and a white play triangle — a clean badge that is
 * recognizable as 타이젠튜브 (TizenTube) and is deliberately not the official YouTube mark.
 */
@Composable
fun TizenTubeMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val top = h * 0.24f
        val bodyH = h * 0.66f
        val r = bodyH * 0.26f
        // Antenna: two short strokes above the set.
        val antenna = w * 0.07f
        drawLine(TizenTubeRed, Offset(w * 0.38f, top), Offset(w * 0.22f, 0f), strokeWidth = antenna, cap = StrokeCap.Round)
        drawLine(TizenTubeRed, Offset(w * 0.62f, top), Offset(w * 0.78f, 0f), strokeWidth = antenna, cap = StrokeCap.Round)
        // The red TV body.
        drawRoundRect(
            color = TizenTubeRed,
            topLeft = Offset(0f, top),
            size = Size(w, bodyH),
            cornerRadius = CornerRadius(r, r),
        )
        // White play triangle.
        val play = Path().apply {
            moveTo(w * 0.41f, top + bodyH * 0.26f)
            lineTo(w * 0.65f, top + bodyH * 0.50f)
            lineTo(w * 0.41f, top + bodyH * 0.74f)
            close()
        }
        drawPath(play, Color.White)
    }
}

/**
 * `.frail .av`: the profile's avatar or own picture in a circle; with neither, its initial on the orange
 * gradient, 20/800 in #2A0D12. More's profile row draws it 58 / 24.
 */
@Composable
internal fun RailAvatar(initial: String, size: Int = 46, textSize: Int = 20, avatarId: Int = -1, imagePath: String = "") {
    if (avatarId != -1 || imagePath.isNotBlank()) {
        tv.own.owntv.ui.components.OwnTVAvatar(avatarId = avatarId, imagePath = imagePath, modifier = Modifier.size(size.mpx).clip(CircleShape))
        return
    }
    Box(
        Modifier
            .size(size.mpx)
            .background(Brush.linearGradient(listOf(Color(0xFFFFB35C), Color(0xFFFF5F7A))), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = initial,
            style = stageText(textSize, 800).copy(color = Color(0xFF2A0D12), textAlign = TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
