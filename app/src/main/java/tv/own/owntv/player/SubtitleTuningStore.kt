package tv.own.owntv.player

import android.content.Context
import android.graphics.Typeface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Custom TV버전01: the fine-grained subtitle tuning the pinned core has no keys for — a vertical
 * position offset (0–50 % of the picture's height, Custom TV버전06 raised from 40 so the subtitle
 * sheet's slider reaches just above the middle like the phone) and a user-picked `.ttf` / `.otf` font copied
 * into the app's files dir.
 *
 * The fine subtitle SIZE slider needs no store here: it writes core's own per-engine scale
 * (`subtitleScaleExo` / `subtitleScaleMpv`, 0.5–2.0), which mpv's `sub-scale`, the app's Compose
 * subtitle layer and Media3's `SubtitleView` already all read.
 *
 * One process-wide instance per app: the settings page writes it and the player's subtitle layers
 * collect its flows, so a change shows up on the next cue without a restart.
 */
class SubtitleTuningStore private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _bottomPercent = MutableStateFlow(
        prefs.getInt(KEY_BOTTOM_PERCENT, DEFAULT_BOTTOM_PERCENT).coerceIn(MIN_BOTTOM_PERCENT, MAX_BOTTOM_PERCENT),
    )

    /** How far, as a percentage of the picture's height, subtitles move away from their edge. */
    val bottomPercent: StateFlow<Int> = _bottomPercent.asStateFlow()

    private val _fontName = MutableStateFlow(
        prefs.getString(KEY_FONT_NAME, null)?.takeIf { customFontFile.isFile },
    )

    /** The picked font's display name, or null when the built-in / default font is in use. */
    val fontName: StateFlow<String?> = _fontName.asStateFlow()

    private val _fontRevision = MutableStateFlow(0)

    /** Bumped whenever the custom font is replaced or cleared, so typeface caches refresh. */
    val fontRevision: StateFlow<Int> = _fontRevision.asStateFlow()

    @Volatile
    private var cachedTypeface: Typeface? = null

    /** The copied custom font file (`filesDir/custom_subtitle_font.ttf`). */
    val customFontFile: File get() = File(appContext.filesDir, CUSTOM_FONT_FILE)

    fun setBottomPercent(percent: Int) {
        val value = percent.coerceIn(MIN_BOTTOM_PERCENT, MAX_BOTTOM_PERCENT)
        if (_bottomPercent.value == value) return
        _bottomPercent.value = value
        prefs.edit().putInt(KEY_BOTTOM_PERCENT, value).apply()
    }

    /**
     * Copies the picked `.ttf` / `.otf` file into [customFontFile] and remembers its display name.
     * Returns false (and leaves the previous font alone) if the file cannot be read or is not a
     * font Android can load.
     */
    fun importFont(source: File): Boolean {
        val displayName = source.name.takeIf { it.isNotBlank() } ?: CUSTOM_FONT_FILE
        val target = customFontFile
        val copied = runCatching {
            source.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            true
        }.getOrDefault(false)
        if (!copied) return false

        // Load it once before remembering it: an image or a broken download must not replace the font.
        val typeface = runCatching { Typeface.createFromFile(target) }.getOrNull()
        if (typeface == null) {
            runCatching { target.delete() }
            return false
        }
        cachedTypeface = typeface
        _fontName.value = displayName
        _fontRevision.value = _fontRevision.value + 1
        prefs.edit().putString(KEY_FONT_NAME, displayName).apply()
        return true
    }

    /** Drops the picked font file and goes back to the default / built-in font. */
    fun clearCustomFont() {
        cachedTypeface = null
        _fontName.value = null
        _fontRevision.value = _fontRevision.value + 1
        prefs.edit().remove(KEY_FONT_NAME).apply()
        runCatching { customFontFile.delete() }
    }

    /** The custom typeface, loaded once from [customFontFile]; null when none is picked. */
    fun typeface(): Typeface? {
        if (_fontName.value == null) return null
        cachedTypeface?.let { return it }
        val loaded = runCatching { Typeface.createFromFile(customFontFile) }.getOrNull()
        cachedTypeface = loaded
        return loaded
    }

    companion object {
        private const val PREFS_NAME = "owntv_subtitle_tuning"
        private const val KEY_BOTTOM_PERCENT = "subtitle_bottom_percent"
        private const val KEY_FONT_NAME = "subtitle_custom_font_name"
        const val CUSTOM_FONT_FILE = "custom_subtitle_font.ttf"

        /** Size slider range, in percent of the renderer's own text size (core stores the scale). */
        const val MIN_SIZE_PERCENT = 50
        const val MAX_SIZE_PERCENT = 200
        const val DEFAULT_SIZE_PERCENT = 100
        const val SIZE_STEP_PERCENT = 5

        /** Vertical offset slider range, in percent of the picture's height. */
        const val MIN_BOTTOM_PERCENT = 0
        const val MAX_BOTTOM_PERCENT = 50
        const val DEFAULT_BOTTOM_PERCENT = 0
        const val BOTTOM_STEP_PERCENT = 2

        @Volatile
        private var instance: SubtitleTuningStore? = null

        fun get(context: Context): SubtitleTuningStore =
            instance ?: synchronized(this) {
                instance ?: SubtitleTuningStore(context).also { instance = it }
            }
    }
}
