package tv.own.owntv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import tv.own.owntv.R
import tv.own.owntv.player.TrackLabelKind
import tv.own.owntv.player.TrackOption
import java.util.Locale

/**
 * Final player presentation for an engine-owned track row. Engines expose raw labels, language
 * codes and stable ordinals; only this Compose mapper supplies localized fallback and source words.
 */
@Composable
fun TrackOption.displayLabel(): String {
    val configuration = LocalResources.current.configuration
    val locale = if (configuration.locales.isEmpty) Locale.ENGLISH else configuration.locales[0]
    val raw = label.takeIf { it.isNotBlank() }
    val language = lang
        ?.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
        ?.let { code ->
            runCatching { Locale.forLanguageTag(code).getDisplayLanguage(locale) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: code.uppercase(locale)
        }
    val fallback = when (labelKind) {
        TrackLabelKind.AUDIO -> stringResource(R.string.player_audio_track_number, displayNumber())
        // Custom TV버전05: no count beside the word — a nameless subtitle track reads "자막", never
        // "자막 1" (the owner's "자막갯수 안나오게 해줘").
        TrackLabelKind.SUBTITLE -> stringResource(R.string.player_subtitle_track_label)
    }
    // External subs already carry their source in the raw label's `OS_`/`LOCAL_` prefix (see
    // SubtitleTrackLabel), so appending a source word here would state it twice on every row.
    val base = raw ?: language ?: fallback
    if (labelKind != TrackLabelKind.SUBTITLE) return base
    // Custom TV버전03: a forced / hearing-impaired (SDH) subtitle track carries the same bare language
    // name as the full track next to it — tag it right in the row so the rows can be told apart
    // (the owner's Mobile 버전17 hint: `Korean (강제)` / `Korean (청각)`).
    val forcedHint = if (forced) stringResource(R.string.player_subtitle_track_forced_hint) else null
    val sdhHint = if (hearingImpaired) stringResource(R.string.player_subtitle_track_sdh_hint) else null
    val hints = listOfNotNull(forcedHint, sdhHint)
    return if (hints.isEmpty()) base else base + " " + hints.joinToString(" ")
}

private fun TrackOption.displayNumber(): Int = (typeIndex.takeIf { it >= 0 } ?: mpvId) + 1
