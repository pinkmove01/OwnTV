package tv.own.owntv.features.shell.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import tv.own.owntv.R
import tv.own.owntv.core.nav.MainSection
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.stage.stageGlass
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText

/**
 * Custom TV버전05: the navigation is the left vertical rail again — the owner saw the bottom
 * horizontal bar pushed the posters up every time the cursor came down, and asked for the left
 * rail back ("하단으로 커서가 내리면 계속 포스터가 올라가니까… 좌측에 세로에 두는게 맞나?").
 *
 * [RailWidth] is the rail's design width; [RailReserve] the room the content keeps clear at the
 * left of the screen so nothing sits under it.
 */
val RailWidth = 236.mpx
val RailReserve = 288.mpx

/**
 * The six destinations the rail carries, in order: 검색 · 홈 · 실시간 TV · 영화 · 시리즈, then 더보기
 * at the bottom ([MainSection.MORE] is appended by the rail). 스포츠 · 가이드 · 다운로드 · 파일 are
 * no longer on the rail (their screens stay reachable from 더보기 / Live TV as before).
 */
val StageRailOrder = listOf(
    MainSection.SEARCH, MainSection.HOME, MainSection.LIVE_TV, MainSection.MOVIES, MainSection.SERIES,
)

/** The rail items whose sub-category flyout opens on focus or hover. */
val RailCategorySections = setOf(MainSection.LIVE_TV, MainSection.MOVIES, MainSection.SERIES)

/** What a "Now Playing" entry shows: whether Audio Mode is running and whether the dock is playing. */
data class NowPlayingRail(val logoUrl: String?, val audioMode: Boolean, val playing: Boolean)

/**
 * Where content starts below the top-right cluster (34 + its 68 height + a gap) on screens that have not
 * been redrawn for Stage yet. Each screen's own phase takes this away as it gets the full canvas.
 */
val StageContentTop = 110.mpx

/** The section whose rail item holds the shell's single [selectedItemFocusRequester]. */
fun railFocusSectionOf(selected: MainSection): MainSection = when {
    selected == MainSection.SETTINGS || selected == MainSection.MORE -> MainSection.MORE
    selected in StageRailOrder -> selected
    else -> MainSection.MORE
}

/**
 * Custom TV버전05: the left vertical navigation rail.
 *
 * - Six destinations only (검색 · 홈 · 실시간 TV · 영화 · 시리즈 · 더보기) and the ⚡ profile avatar
 *   at the bottom. The 5 quick-launch app slots moved to the top-right cluster.
 * - Clean neutral glass capsule: the lime-green rim of TV버전03–04 is gone ([stageGlass] only).
 * - Focus (D-pad) and mouse hover tint the item's text and icon in the mint accent — the same mint
 *   a focused category row uses (예전예능) — with NO vertical bar, no rim and no fill on the row.
 * - D-pad: ▲/▼ walk the six items and the profile; ▶ leaves for the category flyout when one is
 *   open for the focused item ([onEnterRight] decides), else for the content; ◀ stays put. The
 *   shell routes ◀ from the content back to the rail ([selectedItemFocusRequester] lands on the
 *   selected section).
 * - [onHotSection] reports the section under the cursor (focus or hover; null when none) so the
 *   shell can open the sub-category flyout for 실시간 TV · 영화 · 시리즈.
 */
@Composable
fun StageRail(
    selected: MainSection,
    onSelect: (MainSection) -> Unit,
    profileName: String,
    onSwitchProfile: () -> Unit,
    onPickAvatar: () -> Unit,
    selectedItemFocusRequester: FocusRequester,
    onFocused: () -> Unit,
    onHotSection: (MainSection?) -> Unit,
    onEnterRight: () -> Unit,
    modifier: Modifier = Modifier,
    /** The profile's drawn avatar (-1 = none) and its own picture (blank = none). */
    avatarId: Int = -1,
    avatarPath: String = "",
    /** One FocusRequester per rail section (the shell asks the matching item back after the flyout). */
    itemFocusRequesters: Map<MainSection, FocusRequester> = emptyMap(),
) {
    val scope = rememberCoroutineScope()
    var hasFocus by remember { mutableStateOf(false) }
    val focusSection = railFocusSectionOf(selected)
    val items = StageRailOrder + MainSection.MORE
    // D-pad focus and mouse hover both count as "under the cursor": either tints the row mint and
    // opens the category flyout for a category section (the owner's wireless mouse).
    var focusedItem by remember { mutableStateOf<MainSection?>(null) }
    var hoveredItem by remember { mutableStateOf<MainSection?>(null) }
    var profileHot by remember { mutableStateOf(false) }
    val hot: MainSection? = when {
        profileHot -> MainSection.SETTINGS
        hoveredItem != null -> hoveredItem
        else -> focusedItem
    }
    LaunchedEffect(hot) { onHotSection(hot) }

    Column(
        modifier = modifier
            .width(RailWidth)
            .fillMaxHeight()
            // Custom TV버전05: clean neutral glass capsule — no coloured rim.
            .stageGlass(36.mpx, overContent = true)
            .focusGroup()
            .onFocusChanged { state ->
                val entered = state.hasFocus && !hasFocus
                hasFocus = state.hasFocus
                if (state.hasFocus) onFocused()
                if (entered) scope.launch { runCatching { selectedItemFocusRequester.requestFocus() } }
            }
            .focusProperties {
                onExit = {
                    when (requestedFocusDirection) {
                        // ▶ leaves for the category flyout when one is open, else the content.
                        FocusDirection.Right -> {
                            cancelFocusChange()
                            onEnterRight()
                        }
                        // ◀ ▲ ▼ at the ends have nowhere to go: stay on the rail.
                        FocusDirection.Left, FocusDirection.Up, FocusDirection.Down -> cancelFocusChange()
                        else -> Unit
                    }
                }
            }
            .padding(horizontal = 12.mpx, vertical = 16.mpx),
        verticalArrangement = Arrangement.spacedBy(4.mpx),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items.forEach { section ->
            val label = stringResource(section.labelRes)
            val active = section == selected ||
                (section == MainSection.MORE && selected == MainSection.SETTINGS)
            val requester = if (section == focusSection) selectedItemFocusRequester else itemFocusRequesters[section]
            RailItem(
                label = label,
                selected = active,
                onClick = { onSelect(section) },
                onFocusChanged = { on -> focusedItem = if (on) section else focusedItem.takeIf { it != section } },
                onHoverChanged = { on -> hoveredItem = if (on) section else hoveredItem.takeIf { it != section } },
                modifier = if (requester != null) Modifier.focusRequester(requester) else Modifier,
            ) { tint ->
                OwnTVIcon(section.stageIcon, tint, Modifier.size(26.mpx))
            }
        }
        Spacer(Modifier.weight(1f))
        RailProfile(
            name = profileName,
            avatarId = avatarId,
            avatarPath = avatarPath,
            onClick = onSwitchProfile,
            onLongClick = onPickAvatar,
            onHotChanged = { profileHot = it },
        )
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

/**
 * One rail row: icon + label. Focus or hover = mint text and icon only (the focused category row's
 * mint); selected but unfocused = bright white text; no vertical bar, rim or fill anywhere.
 */
@Composable
private fun RailItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onHoverChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    leading: @Composable (tint: Color) -> Unit,
) {
    val a = stageAccent
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(focused) { onFocusChanged(focused) }
    LaunchedEffect(hovered) { onHoverChanged(hovered) }
    val on = focused || hovered
    val tint = when {
        on -> a.accent
        selected -> StageColors.Text
        else -> StageColors.NavText
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(56.mpx)
            .clip(RoundedCornerShape(18.mpx))
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.mpx),
        horizontalArrangement = Arrangement.spacedBy(14.mpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading(tint)
        BasicText(
            text = label,
            style = stageText(21, if (on || selected) 800 else 600).copy(color = tint),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The profile cell at the bottom of the rail: the ⚡ avatar and the profile's name. OK switches
 * profile; a long press changes the avatar. Focus / hover tints the name mint (no bar or rim).
 */
@Composable
private fun RailProfile(
    name: String,
    avatarId: Int,
    avatarPath: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onHotChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val a = stageAccent
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(focused, hovered) { onHotChanged(focused || hovered) }
    val initial = name.trim().take(1).uppercase().ifEmpty { "?" }
    Row(
        modifier
            .fillMaxWidth()
            .height(56.mpx)
            .clip(RoundedCornerShape(18.mpx))
            .hoverable(interaction)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 10.mpx),
        horizontalArrangement = Arrangement.spacedBy(10.mpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RailAvatar(initial, size = 42, textSize = 19, avatarId = avatarId, imagePath = avatarPath)
        BasicText(
            text = name,
            style = stageText(19, 700).copy(color = if (focused || hovered) a.accent else StageColors.NavText),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 140.mpx),
        )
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
