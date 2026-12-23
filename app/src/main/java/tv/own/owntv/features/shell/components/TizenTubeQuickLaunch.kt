package tv.own.owntv.features.shell.components

import android.content.Context
import android.content.Intent
import android.widget.Toast
import tv.own.owntv.R

/*
 * Custom TV버전02: the 타이젠튜브 button on the bottom bar jumps straight into the installed
 * TizenTube Cobalt app (package `io.gh.reisxd.tizentube.cobalt`, from reisxd/TizenTubeCobalt) — the
 * YouTube replacement the owner asked for on the TV box. There is no browser fallback: when the app
 * is not installed a short Korean toast says so. The manifest's <queries> entry for the package is
 * what lets Android 11+ resolve it without full package visibility.
 */

/** The TizenTube Cobalt package name (reisxd/TizenTubeCobalt). */
const val TIZEN_TUBE_PACKAGE = "io.gh.reisxd.tizentube.cobalt"

/**
 * Starts the installed TizenTube Cobalt app. Uses the package's launch intent, then its Leanback
 * launch intent (most Android TV apps only declare CATEGORY_LEANBACK_LAUNCHER); when neither
 * resolves — or the activity refuses to start — shows the "not installed" toast. Never opens a browser.
 */
fun launchTizenTube(context: Context) {
    val pm = context.packageManager
    val intent = runCatching { pm.getLaunchIntentForPackage(TIZEN_TUBE_PACKAGE) }.getOrNull()
        ?: runCatching { pm.getLeanbackLaunchIntentForPackage(TIZEN_TUBE_PACKAGE) }.getOrNull()
    if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
    Toast.makeText(context, context.getString(R.string.tizen_tube_unavailable), Toast.LENGTH_SHORT).show()
}
