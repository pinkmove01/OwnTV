package tv.own.owntv.features.shell.components

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.own.owntv.R
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.stage.StagePopupIcon
import tv.own.owntv.ui.stage.StagePopupOption
import tv.own.owntv.ui.stage.StagePopupButton
import tv.own.owntv.ui.stage.StageSearchField
import tv.own.owntv.ui.stage.StagePopup
import tv.own.owntv.ui.theme.LocalStagePalette
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText
import java.text.Collator
import java.util.concurrent.ConcurrentHashMap
import androidx.activity.compose.BackHandler

/*
 * Custom TV버전03: the 5 quick-launch slots, at the owner's request; Custom TV버전05: moved to a
 * compact horizontal row in the top-right cluster (next to the clock) and the 5-slot cap removed
 * ("5칸 아니고 무제한 넣을수 있게") — the `+` chip is always at the end and any number of apps can
 * be added. The row scrolls sideways and is capped in width so it never reaches the clock.
 *
 * Each slot draws ONLY its real launcher/leanback icon inside a small glass chip. OK launches the
 * app straight away (Korean toast when it was uninstalled); a long press opens the slot manager
 * ([QuickLaunchSheet], 변경 / 삭제 / 추가). The `+` chip opens the app picker for the next slot. The
 * ordered package list lives in SharedPreferences and is shared by the row, the sheet and the
 * Settings row through [QuickLaunchStore].
 */

/** Where the ordered quick-launch packages are kept. Empty until the user picks. */
private const val QuickLaunchPrefsName = "owntv_quick_launch"
private const val QuickLaunchSlotsKey = "slot_packages_v15"

/**
 * The ordered quick-launch package list, shared by every reader so a change in the manager sheet
 * (or Settings) redraws the row at once. Persisted as a newline-joined string so the slot order is
 * kept. Custom TV버전05: no cap — as many apps as the user picks.
 */
object QuickLaunchStore {
    var slots: List<String> by mutableStateOf(emptyList())
        private set

    private var loaded = false

    /** Reads the saved list once per process. Cheap after the first call. */
    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val raw = prefs(context).getString(QuickLaunchSlotsKey, null)
        slots = decode(raw)
    }

    /** Saves [next] (blanks dropped, duplicates dropped) and notifies readers. Unlimited length. */
    fun update(context: Context, next: List<String>) {
        val clean = next.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        loaded = true
        slots = clean
        prefs(context).edit().putString(QuickLaunchSlotsKey, clean.joinToString("\n")).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(QuickLaunchPrefsName, Context.MODE_PRIVATE)

    private fun decode(raw: String?): List<String> =
        raw?.split('\n')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            ?: emptyList()
}

/** The current quick-launch slots; recomposes whenever the sheet or Settings changes them. */
@Composable
fun rememberQuickSlots(): List<String> {
    val context = LocalContext.current
    QuickLaunchStore.ensureLoaded(context)
    return QuickLaunchStore.slots
}

/**
 * Starts an app by package with a normal (or Android TV leanback) launch intent. A package that
 * is gone — uninstalled since it was picked — says so with a Korean toast instead.
 */
fun launchQuickApp(context: Context, pkg: String) {
    val pm = context.packageManager
    val intent = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
        ?: runCatching { pm.getLeanbackLaunchIntentForPackage(pkg) }.getOrNull()
    if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
    Toast.makeText(context, context.getString(R.string.app_quicklaunch_missing_toast), Toast.LENGTH_SHORT).show()
}

/** The app's label as the launcher shows it, or null when the package is not installed. */
internal fun loadAppLabel(context: Context, pkg: String): String? = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().takeIf { it.isNotBlank() }
}.getOrNull()

@Composable
internal fun rememberAppLabel(pkg: String): String? {
    val context = LocalContext.current
    return remember(pkg) { loadAppLabel(context, pkg) }
}

// Launcher icons are small bitmaps; a process-wide cache keeps scrolling and recomposition from
// decoding the same icon again.
private val QuickIconCache = ConcurrentHashMap<String, ImageBitmap>()

private fun loadQuickIconBitmap(context: Context, pkg: String): ImageBitmap? {
    QuickIconCache[pkg]?.let { return it }
    val iconPx = 96
    val icon = runCatching {
        context.packageManager.getApplicationIcon(pkg).toBitmap(iconPx, iconPx).asImageBitmap()
    }.getOrNull()
    if (icon != null) QuickIconCache[pkg] = icon
    return icon
}

/** The app's real launcher icon, loaded off the main thread; null while loading or when gone. */
@Composable
internal fun rememberQuickIcon(pkg: String): ImageBitmap? {
    val context = LocalContext.current
    var icon by remember(pkg) { mutableStateOf(QuickIconCache[pkg]) }
    LaunchedEffect(pkg) {
        if (icon == null) icon = withContext(Dispatchers.IO) { loadQuickIconBitmap(context, pkg) }
    }
    return icon
}

/**
 * Custom TV버전05: the quick-launch row in the top-right cluster — next to the clock, where the
 * owner's tablet keeps its app chips ("앱아이콘도 여기에 만들고"). The chosen apps as their real
 * launcher icons, then the `+` chip (always present: unlimited slots). The row scrolls sideways
 * and is capped in width ([QuickLaunchRowMaxWidth]) so a long row never reaches the clock; chips
 * are focusable so the D-pad walks them and OK launches the app, a long press edits the slots.
 */
@Composable
fun QuickLaunchTopRow(
    onAdd: (Int) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val slots = rememberQuickSlots()
    val scroll = rememberScrollState()
    Row(
        modifier
            .widthIn(max = QuickLaunchRowMaxWidth)
            .horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(6.mpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        slots.forEach { pkg ->
            QuickLaunchTopChip(
                pkg = pkg,
                onLaunch = { launchQuickApp(context, pkg) },
                onLongPress = onEdit,
            )
        }
        QuickLaunchTopAddChip(
            onClick = { onAdd(slots.size) },
            onLongPress = onEdit,
        )
    }
}

/** The top-right row's widest point: past this the chips scroll sideways instead of reaching the clock. */
private val QuickLaunchRowMaxWidth = 420.mpx

/** One chosen app in the top-right row: its real launcher icon only, inside a small glass chip. */
@Composable
private fun QuickLaunchTopChip(
    pkg: String,
    onLaunch: () -> Unit,
    onLongPress: () -> Unit,
) {
    val palette = LocalStagePalette.current
    val shape = RoundedCornerShape(15.mpx)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val icon = rememberQuickIcon(pkg)
    val label = rememberAppLabel(pkg) ?: pkg
    Box(
        Modifier
            .size(46.mpx)
            .clip(shape)
            .then(
                if (focused) Modifier.background(palette.ink.copy(alpha = if (palette.isLight) 0.14f else 0.24f), shape)
                else Modifier,
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onLaunch,
                onLongClick = onLongPress,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(36.mpx).clip(RoundedCornerShape(10.mpx)),
            )
        } else {
            OwnTVIcon(OwnTVIcon.ADD, if (focused) StageColors.Text else StageColors.NavText, Modifier.size(26.mpx))
        }
    }
}

/** The `+` chip at the end of the row: opens the app picker for the next slot (always shown). */
@Composable
private fun QuickLaunchTopAddChip(
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val palette = LocalStagePalette.current
    val shape = RoundedCornerShape(15.mpx)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val description = stringResource(R.string.app_quicklaunch_add)
    Box(
        Modifier
            .size(46.mpx)
            .clip(shape)
            .then(
                if (focused) Modifier.background(palette.ink.copy(alpha = if (palette.isLight) 0.14f else 0.24f), shape)
                else Modifier,
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongPress,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        OwnTVIcon(OwnTVIcon.ADD, if (focused) StageColors.Text else StageColors.NavText, Modifier.size(24.mpx))
    }
}

/** The streaming / music apps probed directly as well, in case queryIntentActivities misses them. */
private val ProbePackages = listOf(
    "io.gh.reisxd.tizentube.cobalt",
    "com.google.android.youtube",
    "com.google.android.youtube.tv",
    "app.revanced.android.youtube",
    "com.vanced.android.youtube",
    "app.morphe.android.youtube",
    "com.google.android.apps.youtube.kids",
    "kr.co.captv.pooqV2",
    "net.cj.cjhv.gs.tving",
    "com.netflix.mediaclient",
    "com.coupang.mobile.play",
    "com.disney.disneyplus",
    "com.frograms.wplay",
    "kr.co.nowcom.mobile.afreeca",
    "com.spotify.music",
    "com.iloen.melon",
    "org.jellyfin.androidtv",
    "com.plexapp.android",
    "org.xbmc.kodi",
    "com.mxtech.videoplayer.ad",
    "org.videolan.vlc",
    "is.xyz.mpv",
)

/** One launchable app: its package, its launcher label and its rasterised launcher icon. */
private data class LauncherApp(val pkg: String, val label: String, val icon: ImageBitmap?)

/**
 * Every launchable app on the device except this one, sorted by label. Runs off the main thread.
 * Both a phone's LAUNCHER activities and a TV app's LEANBACK_LAUNCHER ones are asked for; the
 * popular streaming apps are probed directly so TizenTube Cobalt and the others always appear.
 */
private fun loadLauncherApps(context: Context): List<LauncherApp> {
    val pm = context.packageManager
    val seen = HashSet<String>()
    val apps = ArrayList<LauncherApp>()
    val categories = listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
    for (category in categories) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
        val resolved = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            if (!seen.add(pkg)) continue
            val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
            val icon = runCatching { info.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull()
            apps.add(LauncherApp(pkg, label, icon))
        }
    }
    for (pkg in ProbePackages) {
        if (pkg == context.packageName || pkg in seen) continue
        val launchable = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() != null ||
            runCatching { pm.getLeanbackLaunchIntentForPackage(pkg) }.getOrNull() != null
        if (!launchable) continue
        val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: continue
        val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
        val icon = runCatching { pm.getApplicationIcon(appInfo).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        seen.add(pkg)
        apps.add(LauncherApp(pkg, label, icon))
    }
    val collator = Collator.getInstance()
    apps.sortWith(Comparator { a, b -> collator.compare(a.label, b.label) })
    return apps
}

/**
 * Custom TV버전03: the 5-slot quick-launch manager, shared by the bottom bar's `+` chip (which
 * opens the picker straight away for the next slot), a long press on any bar app chip, and
 * Settings → 레이아웃 → 빠른 실행 앱.
 *
 * [initialPickSlot] opens straight onto the installed-app picker for that slot; null opens the
 * slot manager (every chosen slot with 변경 / 삭제 buttons, and a `+` row at the end to add another
 * — Custom TV버전05: no cap on how many slots there are). Fully D-pad navigable: rows are focusable
 * Stage popup options/buttons; Back steps back from the picker to the manager (or closes from the
 * manager).
 */
@Composable
fun QuickLaunchSheet(
    onDismiss: () -> Unit,
    initialPickSlot: Int? = null,
) {
    val context = LocalContext.current
    val palette = LocalStagePalette.current
    val accent = stageAccent
    val slots = rememberQuickSlots()
    val title = stringResource(R.string.app_quicklaunch_title)
    val subtitle = stringResource(R.string.app_quicklaunch_subtitle)
    val pickTitle = stringResource(R.string.app_quicklaunch_pick_title)
    val changeLabel = stringResource(R.string.app_quicklaunch_change)
    val removeLabel = stringResource(R.string.app_quicklaunch_remove)
    val missingLabel = stringResource(R.string.app_quicklaunch_missing_app)
    val missingHint = stringResource(R.string.app_quicklaunch_missing_hint)
    val noMatchLabel = stringResource(R.string.app_quicklaunch_no_match)
    val noAppsLabel = stringResource(R.string.app_quicklaunch_no_apps)
    val searchPlaceholder = stringResource(R.string.app_quicklaunch_search)
    val duplicateLabel = stringResource(R.string.app_quicklaunch_duplicate)
    val hintLabel = stringResource(R.string.app_quicklaunch_hint)

    val fromBar = remember { initialPickSlot != null }
    var pickingSlot by remember { mutableStateOf(initialPickSlot?.takeIf { it >= 0 }) }
    var apps by remember { mutableStateOf<List<LauncherApp>?>(null) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { runCatching { loadLauncherApps(context) }.getOrDefault(emptyList()) }
    }

    fun pick(slot: Int, pkg: String) {
        val current = QuickLaunchStore.slots
        val existing = current.indexOf(pkg)
        if (existing >= 0 && existing != slot) {
            Toast.makeText(context, duplicateLabel, Toast.LENGTH_SHORT).show()
            return
        }
        val next = current.toMutableList()
        if (slot in next.indices) {
            next[slot] = pkg
        } else {
            while (next.size < slot) next.add("")
            next.add(pkg)
        }
        QuickLaunchStore.update(context, next)
        query = ""
        if (fromBar) onDismiss() else pickingSlot = null
    }

    fun remove(slot: Int) {
        val next = QuickLaunchStore.slots.toMutableList()
        if (slot in next.indices) next.removeAt(slot)
        QuickLaunchStore.update(context, next)
    }

    val picking = pickingSlot
    StagePopup(
        onDismiss = onDismiss,
        title = if (picking != null) pickTitle else title,
        eyebrow = null,
        body = if (picking != null) stringResource(R.string.app_quicklaunch_pick_subtitle, picking + 1) else subtitle,
        width = 860.mpx,
        scroll = false,
        dismissOnBackPress = picking == null,
    ) {
        if (picking != null) {
            // Back inside the picker steps back to the 1~5 slot manager (the popup's own Back is off).
            BackHandler { pickingSlot = null; query = "" }
            StageSearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = searchPlaceholder,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.mpx),
                height = 46.mpx,
                radius = 14.mpx,
                horizontalPadding = 14.mpx,
            )
            val list = apps
            when {
                list == null -> Box(Modifier.fillMaxWidth().height(140.mpx), contentAlignment = Alignment.Center) {
                    tv.own.owntv.ui.components.OwnTVSpinner(sizeDp = 28, color = palette.muted)
                }
                list.isEmpty() -> Text(
                    noAppsLabel,
                    style = stageText(17, 500),
                    color = palette.muted,
                    modifier = Modifier.padding(start = 12.mpx, end = 12.mpx, top = 8.mpx, bottom = 16.mpx),
                )
                else -> {
                    val needle = query.trim()
                    val filtered = if (needle.isEmpty()) list else list.filter { it.label.contains(needle, ignoreCase = true) }
                    if (filtered.isEmpty()) {
                        Text(
                            noMatchLabel,
                            style = stageText(17, 500),
                            color = palette.muted,
                            modifier = Modifier.padding(start = 12.mpx, end = 12.mpx, top = 8.mpx, bottom = 16.mpx),
                        )
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            items(filtered, key = { it.pkg }) { app ->
                                val chosen = slots.getOrNull(picking) == app.pkg
                                StagePopupOption(
                                    title = app.label,
                                    onClick = { pick(picking, app.pkg) },
                                    leading = { _ -> AppIconImage(app.icon, 42.mpx) },
                                    trailing = if (chosen) {
                                        { _ -> OwnTVIcon(OwnTVIcon.CHECK, accent.accent, Modifier.size(22.mpx)) }
                                    } else null,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                // Custom TV버전05: every chosen slot, then one `+` row at the end that picks the next
                // app — the list is no longer capped at five.
                items(slots.size + 1) { index ->
                    val pkg = slots.getOrNull(index)
                    if (pkg == null) {
                        StagePopupOption(
                            title = stringResource(R.string.app_quicklaunch_add),
                            onClick = { pickingSlot = index; query = "" },
                            leading = { _ ->
                                Box(
                                    Modifier.size(42.mpx).clip(RoundedCornerShape(12.mpx)).background(palette.controlFill),
                                    contentAlignment = Alignment.Center,
                                ) { StagePopupIcon(OwnTVIcon.ADD, palette.muted) }
                            },
                        )
                    } else {
                        val label = rememberAppLabel(pkg)
                        val icon = rememberQuickIcon(pkg)
                        StagePopupOption(
                            title = label ?: missingLabel,
                            subtitle = stringResource(R.string.app_quicklaunch_slot_number, index + 1) +
                                if (label == null) " · " + missingHint else "",
                            onClick = { pickingSlot = index; query = "" },
                            leading = { _ -> AppIconImage(icon, 42.mpx) },
                            trailing = { _ ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.mpx), verticalAlignment = Alignment.CenterVertically) {
                                    StagePopupButton(
                                        label = changeLabel,
                                        onClick = { pickingSlot = index; query = "" },
                                        compact = true,
                                    )
                                    StagePopupButton(
                                        label = removeLabel,
                                        onClick = { remove(index) },
                                        primary = false,
                                        compact = true,
                                    )
                                }
                            },
                        )
                    }
                }
            }
            Text(
                hintLabel,
                style = stageText(15, 500),
                color = palette.dim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.mpx, end = 12.mpx, top = 10.mpx, bottom = 2.mpx),
            )
        }
    }
}

/** The app's own launcher icon, or a quiet placeholder square if it could not be loaded. */
@Composable
private fun AppIconImage(icon: ImageBitmap?, size: Dp) {
    val shape = RoundedCornerShape(size * 0.22f)
    if (icon != null) {
        Image(
            bitmap = icon,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(size).clip(shape),
        )
    } else {
        Box(Modifier.size(size).clip(shape).background(LocalStagePalette.current.controlFill))
    }
}
