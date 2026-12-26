package tv.own.owntv.player

import tv.own.owntv.ui.theme.hudAccent
import tv.own.owntv.ui.theme.hudGlass
import tv.own.owntv.ui.theme.hudGlassRim
import tv.own.owntv.ui.theme.hudShade
import tv.own.owntv.ui.theme.hudInk
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import tv.own.owntv.R
import tv.own.owntv.core.player.PlayerControl
import tv.own.owntv.core.player.ControlCluster
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.theme.OwnTVTheme
import tv.own.owntv.ui.theme.animationsOn

/**
 * The HUD's chrome: the top strip, the channel/direct-tune OSD cards, the centre transport and the
 * bottom bar. Split out of [PlayerHud] — behaviour unchanged; these are `internal` rather than
 * file-private only because [PlayerHud] now lives in a sibling file.
 */

// ---------------- Top bar ----------------

@Composable
internal fun TopBar(
    player: PlaybackEngine, isLive: Boolean, chips: List<String>,
    onBack: () -> Unit, modifier: Modifier = Modifier,
    // Live only: the Now/Next guide, rendered at the far end of the same strip.
    trailing: (@Composable () -> Unit)? = null,
    // The clock. Rendered between two equal-weight halves so it lands on the true centre of the screen
    // whatever the channel name and guide card happen to be doing on either side of it.
    centre: (@Composable () -> Unit)? = null,
    // Live: one more line under the channel name (a Sports match's score).
    below: (@Composable () -> Unit)? = null,
) {
    // Reactive meta so the title row updates instantly on a channel zap (the plain vars aren't observed).
    val meta by player.currentMeta.collectAsStateWithLifecycle()
    val displayTitle = meta.title?.takeIf { it.isNotBlank() }
        ?: meta.episodeNumber?.let { stringResource(R.string.player_episode_number, it) }
        ?: ""
    val localizedSubtitle = meta.localizedSubtitle()
    // Films and series: the title art (TMDB logo), centred in the top bar with the Korean title
    // small underneath (Custom TV버전01). Live keeps its channel identity on the left.
    val titleArt = meta.titleLogoUrl.takeUnless { isLive }?.takeIf { it.isNotBlank() }
    var titleArtFailed by remember(titleArt) { mutableStateOf(false) }
    // The Korean title caption under the logo: the film's name, or for an episode the show, its
    // episode label and the episode's own name.
    val seasonNumber = meta.seasonNumber
    val episodeNumber = meta.episodeNumber
    val episodeLabel = when {
        seasonNumber != null && episodeNumber != null -> stringResource(R.string.content_season_episode, seasonNumber, episodeNumber)
        episodeNumber != null -> stringResource(R.string.player_episode_number, episodeNumber)
        else -> null
    }
    val separator = stringResource(R.string.player_metadata_separator)
    val vodShort = listOfNotNull(localizedSubtitle?.takeIf { it.isNotBlank() }, episodeLabel)
        .joinToString(separator).ifBlank { null }
    val vodCaption = listOfNotNull(localizedSubtitle?.takeIf { it.isNotBlank() }, episodeLabel, displayTitle.takeIf { it.isNotBlank() })
        .joinToString(separator).ifBlank { displayTitle }
    // Custom TV버전01: the player chrome is colorless light translucent glass with slimmer padding.
    Box(
        modifier = modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 20.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(hudGlass())
            .border(1.dp, hudGlassRim(), RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      // Left third. Equal weight to the right third, so the centre block sits on the real midpoint of
      // the screen rather than the midpoint of whatever space the two sides happened to leave over.
      Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        CircleButton(OwnTVIcon.BACK, size = 36, onClick = onBack)
        // Live: the channel logo sits with the channel NAME (identity), not with the programme — so the
        // whole "which channel am I on" group reads as one unit however wide the TV is.
        if (isLive) {
            Spacer(Modifier.width(12.dp))
            ChannelLogo(meta.logoUrl, displayTitle, size = 40)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                // One line: a chip that does not fit is left out whole. In a Row the last one was
                // squeezed instead and broke mid-word ("STERE" / "O") when a long channel's chips
                // outgrew the left half.
                FlowRow(
                    maxLines = 1,
                    itemVerticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val parts = buildList {
                        meta.year?.takeIf { it.isNotBlank() }?.let { add(it) }
                        addAll(chips)
                    }
                    parts.forEachIndexed { i, label ->
                        // The dot travels with the chip after it, so a dropped chip never leaves one behind.
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (i > 0) Box(Modifier.size(3.dp).clip(CircleShape).background(hudInk.copy(alpha = 0.3f)))
                            Text(label, style = tv.own.owntv.ui.theme.stageText(20, 700), color = hudInk.copy(alpha = 0.5f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                // Channel number ahead of the name — this is where you look to learn the number of a
                // channel you arrived at by zapping. meta.subtitle carries it ("#123") only while the
                // "Channel numbers" setting is on, so an off setting leaves the name alone.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    meta.subtitle?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it,
                            style = tv.own.owntv.ui.theme.stageText(30, 600),
                            color = hudInk.copy(alpha = 0.45f),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(displayTitle, style = tv.own.owntv.ui.theme.stageText(30, 600), color = hudInk, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                below?.invoke()
            }
        }
      } // end left third
      // Centre: live keeps the clock; a film or episode shows its title logo (or clean title) here.
      if (isLive) {
          if (centre != null) {
              Spacer(Modifier.width(20.dp))
              centre()
              Spacer(Modifier.width(20.dp))
          }
      } else {
          Spacer(Modifier.width(16.dp))
          VodTopTitle(
              title = displayTitle,
              caption = vodCaption,
              shortCaption = vodShort,
              titleArt = titleArt,
              titleArtFailed = titleArtFailed,
              onTitleArtFailed = { titleArtFailed = true },
          )
          Spacer(Modifier.width(16.dp))
      }
      // Right third, pushed to the far edge. Same weight as the left, hence the true centring above.
      Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
          if (trailing != null) trailing()
      }
    }
    }
}

/**
 * The VOD title at the top centre (Custom TV버전01): the TMDB title logo when there is one, with
 * the Korean title in small subtle text right beneath it; with no logo (or one that fails to load)
 * the clean text title on its own. The technical engine / resolution line and the 4K badge are gone.
 */
@Composable
private fun VodTopTitle(
    title: String,
    caption: String,
    shortCaption: String?,
    titleArt: String?,
    titleArtFailed: Boolean,
    onTitleArtFailed: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (titleArt != null && !titleArtFailed) {
            Box(Modifier.width(300.dp).height(60.dp), contentAlignment = Alignment.Center) {
                tv.own.owntv.ui.stage.StageTitleArt(
                    url = titleArt,
                    contentDescription = caption.ifBlank { title },
                    onFailed = onTitleArtFailed,
                    alignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (caption.isNotBlank()) {
                Text(
                    caption,
                    style = tv.own.owntv.ui.theme.stageText(22, 600),
                    color = hudInk.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        } else {
            Text(
                title,
                style = tv.own.owntv.ui.theme.stageText(30, 700),
                color = hudInk,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            shortCaption?.let {
                Text(
                    it,
                    style = tv.own.owntv.ui.theme.stageText(22, 600),
                    color = hudInk.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** The channel logo tile, falling back to the first letters of the channel name. */
@Composable
private fun ChannelLogo(logoUrl: String?, title: String?, size: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF004F46)),
        contentAlignment = Alignment.Center,
    ) {
        if (!logoUrl.isNullOrBlank()) AsyncImage(model = logoUrl, contentDescription = null, modifier = Modifier.fillMaxSize())
        else Text((title ?: "?").take(3).uppercase(), style = tv.own.owntv.ui.theme.stageText(22, 700), color = Color(0xFF6FF8E4), fontWeight = FontWeight.Bold)
    }
}

/** The player's channel OSD: channel logo beside its name and number. */
@Composable
internal fun ChannelOsdCard(
    title: String?,
    subtitle: String?,
    logoUrl: String?,
    modifier: Modifier = Modifier,
    /** Now/next under the name on a zap; null (or a channel with no guide) keeps it name-only. */
    guide: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.widthIn(max = if (guide != null) 420.dp else 340.dp).clip(RoundedCornerShape(14.dp)).background(hudShade(0.55f)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF004F46)), contentAlignment = Alignment.Center) {
            if (!logoUrl.isNullOrBlank()) AsyncImage(model = logoUrl, contentDescription = null, modifier = Modifier.fillMaxSize())
            else Text((title ?: "?").take(3).uppercase(), style = tv.own.owntv.ui.theme.stageText(22, 700), color = Color(0xFF6FF8E4), fontWeight = FontWeight.Bold)
        }
        Column {
            Text(title ?: "", style = tv.own.owntv.ui.theme.stageText(25, 500), color = hudInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = tv.own.owntv.ui.theme.stageText(20, 500), color = hudInk.copy(alpha = 0.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            guide?.invoke()
        }
    }
}

@Composable
internal fun ChannelCard(player: PlaybackEngine, modifier: Modifier = Modifier, guide: (@Composable () -> Unit)? = null) {
    // Collect the reactive meta so the card refreshes the instant a zap changes the channel.
    val meta by player.currentMeta.collectAsStateWithLifecycle()
    val displayTitle = meta.title?.takeIf { it.isNotBlank() }
        ?: meta.episodeNumber?.let { stringResource(R.string.player_episode_number, it) }
        ?: ""
    ChannelOsdCard(title = displayTitle, subtitle = meta.localizedSubtitle(), logoUrl = meta.logoUrl, modifier = modifier, guide = guide)
}

/** Direct-tune entry OSD: the number as it's typed, on the same surface (position, radius, scrim) the
 *  channel card uses, so a resolved number simply becomes that card. A blinking caret says "still
 *  accepting digits" and the bar along the bottom drains over the auto-submit window, so the wait is
 *  visible instead of mysterious. [error] turns it into the failure readout for the same number. */
@Composable
internal fun ChannelNumberCard(digits: String, modifier: Modifier = Modifier, error: String? = null) {
    // Animations Off: a steady caret, with no infinite transition started (never a 0 ms one).
    val caretAlpha = if (!animationsOn) 1f else {
        val caret = rememberInfiniteTransition(label = "tuneCaret")
        val blink by caret.animateFloat(
            initialValue = 1f, targetValue = 0f,
            animationSpec = infiniteRepeatable(tween(600, easing = LinearEasing), RepeatMode.Reverse),
            label = "tuneCaretAlpha",
        )
        blink
    }
    val countdown = remember { Animatable(0f) }
    // Captured before the draw lambda: a DrawScope is not a composable, so it can't read the theme.
    val accent = hudAccent
    LaunchedEffect(digits, error) {
        if (error != null) { countdown.snapTo(0f); return@LaunchedEffect }
        countdown.snapTo(1f)
        countdown.animateTo(0f, tween(DIRECT_TUNE_TIMEOUT_MS.toInt(), easing = LinearEasing))
    }
    val track = hudInk.copy(alpha = 0.08f)
    Column(
        modifier.widthIn(min = 148.dp, max = 340.dp).clip(RoundedCornerShape(14.dp)).background(hudShade(0.55f))
            // Painted, not laid out: a real bar would fillMaxWidth and stretch the card to its max width.
            .drawWithContent {
                drawContent()
                val barHeight = 3.dp.toPx()
                val top = Offset(0f, size.height - barHeight)
                drawRect(track, topLeft = top, size = Size(size.width, barHeight))
                drawRect(accent, topLeft = top, size = Size(size.width * countdown.value, barHeight))
            }
            .padding(bottom = 3.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 20.dp, top = 12.dp, bottom = 12.dp)) {
            Text(
                stringResource(R.string.player_channel_label),
                style = tv.own.owntv.ui.theme.stageText(20, 500), color = accent, fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    digits,
                    style = tv.own.owntv.ui.theme.stageText(43, 400), color = hudInk, fontWeight = FontWeight.Bold,
                    letterSpacing = 3.sp,
                )
                if (error == null) {
                    Box(
                        Modifier.padding(start = 4.dp, bottom = 4.dp).width(3.dp).height(22.dp)
                            .clip(RoundedCornerShape(2.dp)).background(accent.copy(alpha = caretAlpha)),
                    )
                }
            }
            error?.let {
                Text(it, style = tv.own.owntv.ui.theme.stageText(22, 700), color = Color(0xFFFF8A80), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------------- Center transport ----------------

@Composable
internal fun CenterControls(
    player: PlaybackEngine, nav: NavState, isPlaying: Boolean, isLive: Boolean,
    onRewindLive: (() -> Unit)?, onForwardLive: (() -> Unit)?, timeshiftOffset: () -> Int?,
    playFocus: FocusRequester, modifier: Modifier = Modifier,
) {
    val seekStep by player.seekStepMs.collectAsStateWithLifecycle() // Settings -> Seek step
    val rewindMode = onRewindLive != null // this is a catch-up-capable Live channel
    // Read here, not in the HUD root: it ticks every second while rewound.
    val timeshiftOffsetSec = timeshiftOffset()
    val timeshifting = timeshiftOffsetSec != null
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (timeshifting) {
            // Counts down as the archive catches up to the live edge; grows if you pause.
            Text(
                if (timeshiftOffsetSec <= 1) stringResource(R.string.player_at_live_edge) else stringResource(R.string.player_behind_live, mmss(timeshiftOffsetSec)),
                style = tv.own.owntv.ui.theme.stageText(25, 600),
                color = hudAccent,
            )
            Spacer(Modifier.height(12.dp))
        }
        TransportCapsule {
            if (nav.hasPrev) CircleButton(OwnTVIcon.SKIP_PREVIOUS, size = 40) { player.previous() }
            when {
                rewindMode -> CircleButton(OwnTVIcon.REWIND, size = 40) { onRewindLive() } // step back into the archive
                !isLive -> CircleButton(OwnTVIcon.REWIND, size = 40) { player.seekBy(-seekStep) }
            }
            CircleButton(if (isPlaying) OwnTVIcon.PAUSE else OwnTVIcon.PLAY, size = 56, primary = true, modifier = Modifier.focusRequester(playFocus)) { player.togglePlayPause() }
            when {
                rewindMode && timeshifting -> CircleButton(OwnTVIcon.FORWARD, size = 40) { onForwardLive?.invoke() } // toward live
                !isLive && !rewindMode -> CircleButton(OwnTVIcon.FORWARD, size = 40) { player.seekBy(seekStep) }
            }
            // "Go to live" is no longer a transport button: it is the Go Live pill at the head of the
            // dock's left cluster, beside the timeline it acts on.
            if (nav.hasNext) CircleButton(OwnTVIcon.SKIP_NEXT, size = 40) { player.next() }
        }
    }
}

// ---------------- Bottom bar ----------------

@Composable
internal fun BottomBar(
    player: PlaybackEngine, isLive: Boolean, position: () -> Long, duration: Long,
    volume: Int, audioCount: Int, subCount: Int, zoomMode: ZoomMode, speedLabel: String,
    onScrubLive: ((Int) -> Unit)?, timeshiftOffset: () -> Int?, onGoToLive: (() -> Unit)?, onOpenJumpBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    // The catch-up button opens the channel's archive page rather than the "Go back to…" list, and says so.
    jumpBackIsArchive: Boolean = false,
    liveProgrammes: List<LiveProgramme> = emptyList(),
    liveGaps: () -> List<LongRange> = { emptyList() },
    compatMode: Boolean?, onToggleCompatMode: (() -> Unit)?,
    vodOnExo: Boolean?, onToggleVodEngine: (() -> Unit)?,
    onInfo: (() -> Unit)? = null, infoOn: Boolean = false, onReport: (() -> Unit)? = null,
    favorite: Boolean = false, onToggleFavorite: (() -> Unit)? = null,
    onPreviousChannel: (() -> Unit)? = null,
    onOtherChannels: (() -> Unit)? = null, otherChannelsCount: Int = 0,
    hasSources: Boolean = false,
    onOpenDialog: (HudDialog) -> Unit, onPip: (() -> Unit)?, onAudioMode: (() -> Unit)?,
    onMultiview: (() -> Unit)? = null, onRecordThis: (() -> Unit)? = null, recordingThis: Boolean = false,
    /** Given to whichever timeline is drawn, so Left/Right with the controls hidden can land on it. */
    seekFocus: FocusRequester? = null,
    /** The skip button, while it shows: Up from a film's timeline goes to it. */
    seekUpFocus: FocusRequester? = null,
    onBack: () -> Unit,
    /** Custom TV버전06: the bottom bar's `홈` tool — end playback and land on Home. */
    onHome: (() -> Unit)? = null,
) {
    // Changes only while rewound into the archive. The film position is read lower still, by
    // [VodTimeline], so the tool buttons do not redraw every second.
    val timeshiftOffsetSec = timeshiftOffset()
    // Only whether one runs: the countdown itself ticks every second, and this bar must not.
    val sleepLeft = org.koin.compose.koinInject<SleepTimer>().remainingMs.collectAsStateWithLifecycle()
    val sleepRunning by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { sleepLeft.value != null } }
    Dock(modifier = modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 20.dp)) {
        // Band A — the instrument. The times are the bar's own end caps now; the separate time row is
        // gone, and on live the right cap is the state badge instead of a clock.
        when {
            // Catch-up live channel → a scrubbable live timeline (last LIVE_WINDOW up to the live edge).
            onScrubLive != null -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        // The live edge is now; the offset says how far behind it the picture is.
                        LiveTimelineBar(
                            offsetSec = timeshiftOffsetSec ?: 0,
                            programmes = liveProgrammes,
                            liveEdgeMs = System.currentTimeMillis(),
                            onScrub = onScrubLive,
                            focusRequester = seekFocus,
                            gaps = liveGaps,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    LiveStateBadge(timeshiftOffsetSec)
                }
                Spacer(Modifier.height(10.dp))
            }
            !isLive && duration > 0 -> {
                VodTimeline(player, position, duration, seekFocus, seekUpFocus)
                Spacer(Modifier.height(10.dp))
            }
            // A live channel with no archive has no timeline to scrub, but it still has a state to
            // report — and the badge no longer lives in the top bar.
            isLive -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { LiveStateBadge(timeshiftOffsetSec) }
                Spacer(Modifier.height(10.dp))
            }
        }
        // Band B — the tools (Custom TV버전06): the owner's five icons, matching the photo —
        // 홈 · 자막 · 음량 · 화면비율 · ↪(나가기). Everything else the old bar carried is gone from
        // the bottom bar (volume dialog, subtitles sheet, aspect cycle / long-press list, exit).
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
            modifier = Modifier.fillMaxWidth().focusGroup(),
        ) {
            CtrlButton(OwnTVIcon.HOME, label = stringResource(R.string.common_nav_home)) { (onHome ?: onBack)() }
            SubtitleLabelButton(label = stringResource(R.string.player_tool_subtitles)) { onOpenDialog(HudDialog.SUBS) }
            CtrlButton(volumeIcon(volume), label = stringResource(R.string.player_tool_volume)) { onOpenDialog(HudDialog.VOLUME) }
            CtrlButton(
                OwnTVIcon.ASPECT,
                active = zoomMode != ZoomMode.FIT,
                label = stringResource(R.string.player_tool_aspect),
                value = stringResource(zoomMode.labelRes),
                onLongClick = { onOpenDialog(HudDialog.ZOOM) },
            ) { player.setZoomModeByUser(ZoomMode.entries[(zoomMode.ordinal + 1) % ZoomMode.entries.size]) }
            CtrlButton(OwnTVIcon.BACK, label = stringResource(R.string.player_exit_label)) { onBack() }
        }
    }
}

private fun volumeIcon(volume: Int): OwnTVIcon = when {
    volume == 0 -> OwnTVIcon.VOLUME_MUTE
    volume < 50 -> OwnTVIcon.VOLUME_LOW
    else -> OwnTVIcon.VOLUME_HIGH
}

/** A film's seek bar and its two time caps — the only part of the dock that needs the position, so the
 *  only part that recomposes as it ticks. */
@Composable
private fun VodTimeline(player: PlaybackEngine, position: () -> Long, duration: Long, seekFocus: FocusRequester?, upFocus: FocusRequester?) {
    val seekStep by player.seekStepMs.collectAsStateWithLifecycle() // Settings -> Seek step
    val buffered by player.bufferedMs.collectAsStateWithLifecycle()
    val pos = position()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TimeCap(formatTime(pos), Alignment.Start)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) {
            SeekBar(positionMs = pos, durationMs = duration, bufferedMs = buffered, stepMs = seekStep, onSeek = { player.seekBy(it) }, focusRequester = seekFocus, upFocus = upFocus)
        }
        Spacer(Modifier.width(12.dp))
        TimeCap(stringResource(R.string.player_time_remaining, formatTime((duration - pos).coerceAtLeast(0))), Alignment.End)
    }
}

/** Next-episode countdown card: "Next episode in Ns" + title, with Play now / Cancel. Play now advances
 *  immediately; Cancel suppresses the automatic advance for the current item. [seconds] is read inside,
 *  so the countdown redraws this card rather than the whole HUD. */
@Composable
internal fun NextEpisodeCard(
    seconds: () -> Int,
    title: String,
    playFocus: FocusRequester,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    /** At the start of the end credits, staying means watching them: "Watch credits" instead of Cancel. */
    atCredits: Boolean = false,
) {
    Column(
        modifier = modifier
            .widthIn(max = 360.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(hudShade(0.82f))
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(
            stringResource(R.string.player_next_episode, seconds()),
            style = tv.own.owntv.ui.theme.stageText(25, 600),
            color = hudAccent,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            title,
            style = tv.own.owntv.ui.theme.stageText(25, 500),
            color = hudInk,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            tv.own.owntv.ui.stage.StageButton(
                stringResource(R.string.player_play_now),
                onClick = onPlayNow,
                modifier = Modifier.focusRequester(playFocus),
                icon = OwnTVIcon.PLAY,
                tinted = true,
            )
            tv.own.owntv.ui.stage.StageButton(
                stringResource(if (atCredits) R.string.player_watch_credits else R.string.common_cancel),
                onClick = onCancel,
                icon = OwnTVIcon.CLOSE,
            )
        }
    }
}

/** The skip button: "Skip intro", "Skip credits", "Next episode"… — one press does what it says. */
@Composable
internal fun SkipPill(
    action: tv.own.owntv.player.SkipAction,
    focus: FocusRequester,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    tv.own.owntv.ui.stage.StageButton(
        stringResource(
            when (action) {
                tv.own.owntv.player.SkipAction.SKIP_INTRO -> R.string.player_skip_intro
                tv.own.owntv.player.SkipAction.SKIP_RECAP -> R.string.player_skip_recap
                tv.own.owntv.player.SkipAction.SKIP_CREDITS -> R.string.player_skip_credits
                tv.own.owntv.player.SkipAction.SKIP_PREVIEW -> R.string.player_skip_preview
                tv.own.owntv.player.SkipAction.NEXT_EPISODE -> R.string.content_action_next_episode
            },
        ),
        onClick = onSkip,
        modifier = modifier.focusRequester(focus),
        icon = OwnTVIcon.SKIP_NEXT,
        tinted = true,
    )
}

/** The 3-second notice at the end credits when they are skipped automatically: any key stays on them. */
@Composable
internal fun NextEpisodeNotice(title: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .widthIn(max = 360.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(hudShade(0.82f))
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(
            stringResource(R.string.content_action_next_episode),
            style = tv.own.owntv.ui.theme.stageText(25, 600),
            color = hudAccent,
            fontWeight = FontWeight.Bold,
        )
        if (title.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                title,
                style = tv.own.owntv.ui.theme.stageText(25, 500),
                color = hudInk,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.player_keep_credits), style = tv.own.owntv.ui.theme.stageText(20, 500), color = hudInk)
    }
}
