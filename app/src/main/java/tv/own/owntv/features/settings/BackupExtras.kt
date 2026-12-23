package tv.own.owntv.features.settings

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import tv.own.owntv.core.backup.BackupContainer
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.features.shell.components.QuickLaunchStore
import java.io.File

/*
 * Custom TV버전03: app-side additions to the core backup file, so a normal (unencrypted) backup
 * still carries the API keys the owner had to type in, and the bottom bar's 5 quick-launch slots.
 * Ported from the owner's Mobile 버전15 BackupExtras.
 *
 * Core 1.0.73 writes the three keys only into a password-protected backup (as sealed objects in
 * "settings": tmdb_key_enc, opensub_api_key_enc, theintrodb_key_enc). The owner exports without a
 * passphrase ("그냥계속백업하면 들어가게"), where core omits them. This wrapper opens the just-written
 * container, adds the keys as plain strings only when core did not already include them, adds the
 * quick-launch package list as root "quickLaunch", and repacks the container with the same
 * passphrase (if any). On restore, core's own restore reads the three keys (its unseal accepts a
 * plain string) and this wrapper restores "quickLaunch" afterwards. An older backup without either
 * simply skips them.
 *
 * The keys are read from this device's settings at export time — nothing secret lives in code.
 */
internal object BackupExtras {
    /** Root JSON array of quick-launch package names, in slot order. */
    private const val QUICK_LAUNCH = "quickLaunch"

    /** Core's own field names — handled by core's restore via whether the value is sealed or plain. */
    private const val TMDB_KEY = "tmdb_key_enc"
    private const val OPENSUB_KEY = "opensub_api_key_enc"
    private const val THEINTRODB_KEY = "theintrodb_key_enc"

    /**
     * Rewrites [file] (the container core just exported) to add the API keys and the quick-launch
     * list. [password] is the passphrase the export used, or null for an unencrypted backup.
     */
    suspend fun inject(
        file: File,
        password: String?,
        settings: SettingsRepository,
        context: Context,
    ): Result<Unit> = runCatching {
        val payload = BackupContainer.open(file, password)
        val root = JSONObject(payload.json)
        var changed = false

        // The settings block exists only when Settings was ticked for the export; core's restore
        // reads it only then as well.
        root.optJSONObject("settings")?.let { s ->
            val tmdb = settings.currentTmdbApiKey()
            if (tmdb.isNotBlank() && !s.has(TMDB_KEY)) { s.put(TMDB_KEY, tmdb); changed = true }
            val openSub = settings.currentOpenSubtitlesApiKey()
            if (openSub.isNotBlank() && !s.has(OPENSUB_KEY)) { s.put(OPENSUB_KEY, openSub); changed = true }
            val introDb = settings.currentTheIntroDbApiKey()
            if (introDb.isNotBlank() && !s.has(THEINTRODB_KEY)) { s.put(THEINTRODB_KEY, introDb); changed = true }
        }

        QuickLaunchStore.ensureLoaded(context)
        val slots = QuickLaunchStore.slots
        if (slots.isNotEmpty()) {
            val wanted = JSONArray().apply { slots.forEach { put(it) } }
            if (root.optJSONArray(QUICK_LAUNCH)?.toString() != wanted.toString()) {
                root.put(QUICK_LAUNCH, wanted)
                changed = true
            }
        }
        if (!changed) return@runCatching

        val packed = BackupContainer.pack(payload.copy(json = root.toString(2)), password)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(packed)
        if (!tmp.renameTo(file)) {
            file.writeBytes(packed)
            tmp.delete()
        }
    }

    /**
     * Restores the quick-launch slots from [file] after core's import succeeded. An older backup
     * (no "quickLaunch") or a sealed file opened without its passphrase is skipped silently.
     */
    fun restore(file: File, password: String?, context: Context) {
        val payload = runCatching { BackupContainer.open(file, password) }.getOrNull() ?: return
        val root = runCatching { JSONObject(payload.json) }.getOrNull() ?: return
        val arr = root.optJSONArray(QUICK_LAUNCH) ?: return
        val list = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val pkg = arr.optString(i).trim()
            if (pkg.isNotEmpty() && pkg !in list) list.add(pkg)
        }
        if (list.isEmpty()) return
        QuickLaunchStore.update(context, list)
    }
}
