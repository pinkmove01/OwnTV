package tv.own.owntv.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File
import tv.own.owntv.R
import tv.own.owntv.core.files.LocalFile
import tv.own.owntv.core.files.LocalFileKind
import tv.own.owntv.core.i18n.AppLocale
import tv.own.owntv.core.i18n.LocaleStore
import tv.own.owntv.core.network.StreamHeaders

/**
 * Hands a stream URL (or a downloaded file path) to an external video player on the TV / set-top
 * box (Custom TV버전01 — the TV twin of the phone's MobileExternalPlayer, v3).
 *
 * Core's [tv.own.owntv.core.player.ExternalPlayerLauncher] starts an implicit `ACTION_VIEW` and
 * lets the system resolve it. Its result depends on the installed app's own filter: MX Player, for
 * example, is missing when the stream is offered as `application/x-mpegURL` or `content://`, because
 * its manifest does not list that exact shape. On a TV that means "Open with" skips the player that
 * was installed for exactly this. This launcher sends the generic video or audio MIME type instead,
 * opens a chooser, and copies every installed known video player onto the chooser as an explicit
 * [Intent.EXTRA_INITIAL_INTENTS] entry, so a player the resolver skips is still one tap away.
 *
 * Everything the core launcher passed along is kept: the FileProvider URI for a local file, the
 * `title` extra (`"$title · $subtitle"`), the `position` extra (ms), and the `headers` /
 * `User-Agent` / `android.media.intent.extra.HTTP_HEADERS` extras from [StreamHeaders].
 */
class TvExternalPlayer(private val context: Context) {

    /** Open a stream URL externally. Returns true when the chooser was actually started. */
    fun launch(
        url: String,
        title: String? = null,
        subtitle: String? = null,
        userAgent: String? = null,
        httpHeaders: String? = null,
        /** Where to start, in ms — the item's saved resume point; 0 plays from the beginning. */
        startPositionMs: Long = 0L,
    ): Boolean = launch(url, title, subtitle, userAgent, httpHeaders, startPositionMs, audio = false)

    fun launchLocal(file: LocalFile): Boolean = launch(
        file.location, file.title, null, null, null, 0,
        audio = file.kind == LocalFileKind.AUDIO,
    )

    private fun launch(
        url: String,
        title: String?,
        subtitle: String?,
        userAgent: String?,
        httpHeaders: String?,
        startPositionMs: Long,
        audio: Boolean,
    ): Boolean {
        val uri = uriFor(url)
        if (uri == null) {
            toast(localizedContext().getString(R.string.player_external_could_not_open))
            return false
        }
        // Offer the generic MIME first: `video/*` is what every player declares, while a precise
        // type such as application/x-mpegURL (an .m3u8 live channel) is one many players omit.
        // The precise type and finally the untyped URI stay as fallbacks for anything picky.
        val candidates = if (audio) listOf("audio/*", null) else mimeCandidates(url)
        for (mime in candidates) {
            val base = Intent(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (mime != null) base.setDataAndType(uri, mime) else base.data = uri
            applyHeaders(base, url, userAgent, httpHeaders)
            // VLC and MX Player show this as the name of what is playing, instead of the URL.
            (if (title != null && subtitle != null) "$title · $subtitle" else title)?.let { base.putExtra("title", it) }
            if (startPositionMs > 0) base.putExtra("position", startPositionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())

            val matched = query(base)
            val extras = playerChoices(base, matched)
            if (matched.isEmpty() && extras.isEmpty()) continue
            return startChooser(base, extras, matched, title, uri)
        }
        toast(localizedContext().getString(R.string.player_external_not_found))
        return false
    }

    /**
     * A chooser with the resolver's own matches plus an explicit entry for every installed player
     * the resolver left out. Explicit entries are required for [Intent.EXTRA_INITIAL_INTENTS]: each
     * one names the activity it should start, on a copy of the same `ACTION_VIEW` intent so it
     * still receives the URI, type, title, position and headers.
     */
    private fun startChooser(base: Intent, extras: List<Intent>, matched: List<ResolveInfo>, title: String?, uri: Uri): Boolean {
        // A content:// URI from our FileProvider: grant read access to every candidate package up
        // front. The chooser passes the intent's read grant to whichever target is picked, but an
        // explicit initial intent's package has no other way to learn it holds the grant.
        if (uri.scheme == CONTENT_SCHEME) {
            val packages = LinkedHashSet<String>()
            matched.forEach { packages.add(it.activityInfo.packageName) }
            extras.forEach { choice -> (choice.component?.packageName ?: choice.`package`)?.let { packages.add(it) } }
            packages.forEach { pkg ->
                runCatching { context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }
        val chooser = Intent.createChooser(base, title)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (extras.isNotEmpty()) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extras.toTypedArray())
        return runCatching { context.startActivity(chooser) }
            .onFailure { toast(localizedContext().getString(R.string.player_external_not_found)) }
            .isSuccess
    }

    /** Explicit chooser entries for installed known players not already in [matched]. */
    private fun playerChoices(base: Intent, matched: List<ResolveInfo>): List<Intent> {
        val alreadyMatched = matched.mapTo(HashSet()) { it.activityInfo.packageName }
        val choices = ArrayList<Intent>()
        for (pkg in KNOWN_PLAYER_PACKAGES) {
            if (pkg == context.packageName || pkg in alreadyMatched) continue
            val choice = explicitChoice(pkg, base) ?: continue
            choices.add(choice)
        }
        return choices
    }

    /**
     * A copy of [base] aimed at [pkg], or null when the package is not installed.
     *
     * First try the real intent inside that package; a player whose filter names another shape
     * (https where the stream is content://, or a generic video type where the stream is .m3u8) is
     * then probed with the generic shapes. Once the activity is known, the base intent is started
     * explicitly on it — the player reads the URI out of the intent either way. If nothing matched
     * but the package is installed and launchable, the base intent with only the package set is
     * offered anyway; the chooser drops it when that package has no activity for the intent.
     */
    private fun explicitChoice(pkg: String, base: Intent): Intent? {
        val pm = context.packageManager
        val direct = query(Intent(base).setPackage(pkg)).firstOrNull()?.activityInfo?.name
        val genericMime = if (base.type?.startsWith("audio/") == true) "audio/*" else "video/*"
        val activity = direct
            ?: probeActivity(pkg, CONTENT_PROBE_URI.toUri(), genericMime)
            ?: probeActivity(pkg, HTTP_PROBE_URL.toUri(), genericMime)
            ?: probeActivity(pkg, HTTPS_PROBE_URL.toUri(), genericMime)
        if (activity != null) return Intent(base).setComponent(ComponentName(pkg, activity))
        val launchable = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() != null
        return if (launchable) Intent(base).setPackage(pkg) else null
    }

    private fun probeActivity(pkg: String, uri: Uri, mime: String): String? =
        runCatching {
            query(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).setPackage(pkg))
                .firstOrNull()?.activityInfo?.name
        }.getOrNull()

    private fun query(intent: Intent): List<ResolveInfo> =
        runCatching { context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY) }
            .getOrNull().orEmpty()

    // Attach the source User-Agent and per-channel headers to the intent, using the keys the common
    // Android players read: "headers" (String[] name/value — MX Player, VLC 3+), "User-Agent", and
    // the Bundle form some ExoPlayer-based players use. Same keys as core's ExternalPlayerLauncher.
    private fun applyHeaders(intent: Intent, url: String, userAgent: String?, httpHeaders: String?) {
        if (url.toUri().scheme?.lowercase() !in NETWORK_SCHEMES) return
        val headers = LinkedHashMap<String, String>(4)
        userAgent?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
        // Per-channel headers win over the source UA: a playlist that sets its own User-Agent set it
        // for this specific stream, which is the more specific instruction.
        headers.putAll(StreamHeaders.decode(httpHeaders))
        if (headers.isEmpty()) return

        intent.putExtra("headers", headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
        headers["User-Agent"]?.let { intent.putExtra("User-Agent", it) }
        intent.putExtra(
            "android.media.intent.extra.HTTP_HEADERS",
            Bundle().apply { headers.forEach { (k, v) -> putString(k, v) } },
        )
    }

    // Network scheme: hand the URL over verbatim; otherwise treat as a local file path.
    private fun uriFor(url: String): Uri? {
        val scheme = url.toUri().scheme?.lowercase()
        if (scheme in NETWORK_SCHEMES) return url.toUri()
        // A download saved into a folder the user picked is already a shareable document URI.
        if (scheme == CONTENT_SCHEME) return url.toUri()
        val file = File(url)
        if (!file.exists()) return null
        val authority = context.packageName + FILE_PROVIDER_SUFFIX
        return runCatching {
            FileProvider.getUriForFile(context, authority, file)
        }.getOrNull()
    }

    // MIME types to offer for a URL: the generic video/* first (every player declares it), then
    // the precise type, then an untyped attempt. Duplicates are dropped.
    private fun mimeCandidates(url: String): List<String?> {
        val path = url.substringBefore('?').substringAfterLast('/', "")
        val ext = path.substringAfterLast('.', "").lowercase()
        val specific = when (ext) {
            "m3u8", "m3u" -> "application/x-mpegURL"
            "ts", "m2t", "mts" -> "video/mp2t"
            "mp4", "m4v", "mov", "3gp" -> "video/mp4"
            else -> "video/*"
        }
        return listOf("video/*", specific, null).distinct()
    }

    // A blocking DataStore read — only the error toasts need it, never a successful launch.
    private fun localizedContext(): Context =
        AppLocale.wrap(context, LocaleStore.from(context).readBlocking())

    private fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private companion object {
        /** URL schemes handed to the external player as-is (everything else is a local file path). */
        val NETWORK_SCHEMES = setOf("http", "https", "rtsp", "rtmp", "udp", "mms")

        /** A file saved into a folder the user picked through the system picker. */
        const val CONTENT_SCHEME = "content"

        /** Matches the authority of the FileProvider declared in this app's AndroidManifest. */
        const val FILE_PROVIDER_SUFFIX = ".fileprovider"

        // Dummy URIs used only for resolving a package's video activity — never launched.
        const val CONTENT_PROBE_URI = "content://media/external/video/media/1"
        const val HTTP_PROBE_URL = "http://example.com/video.mp4"
        const val HTTPS_PROBE_URL = "https://example.com/video.mp4"

        /**
         * Common Android video players, declared as [package] entries in the manifest's <queries>
         * so they stay visible to this app on Android 11+. Every installed one is offered as an
         * explicit chooser entry even when the system resolver would skip it.
         */
        val KNOWN_PLAYER_PACKAGES = listOf(
            "com.mxtech.videoplayer.ad",
            "com.mxtech.videoplayer.pro",
            "com.mxtech.videoplayer.beta",
            "com.mxtech.videoplayer.gold",
            "org.videolan.vlc",
            "is.xyz.mpv",
            "com.brouken.player",
            "com.nousguide.android.rbtv",
            "com.kmplayer.player",
            "com.playit.videoplayer",
            "com.bsplayer.bspandroid.free",
            "com.newin.nplayer.pro",
            "com.newin.nplayer.lite",
            "com.archos.mediacenter.video",
            "org.xbmc.kodi",
            "com.plexapp.android",
            "com.instantbits.cast.webvideo",
            "com.sec.android.app.videoplayer",
            "com.samsung.android.video",
            "com.miui.videoplayer",
            "com.google.android.videos",
            "com.huawei.hwvideo",
        )
    }
}
