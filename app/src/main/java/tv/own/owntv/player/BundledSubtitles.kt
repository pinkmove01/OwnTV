package tv.own.owntv.player

import android.util.Log
import java.io.File
import tv.own.owntv.core.metadata.TitleNormalizer

/**
 * 직접경로(a): /storage/emulated/0/Download/자막 폴더를 읽기 전용으로 스캔해
 * 재생 제목에 맞는 자막 1개를 자동 첨부한다. assets/subtitles 는 사용하지 않는다.
 *
 * SubtitleController.autoAttachProvider 에 꽂혀 스트리밍 VOD(영화/시리즈)가 파일을 열 때마다
 * 한 번 호출된다 (1회성 가드는 SubtitleController 쪽에 있음 — ExoPlayer 첫 프레임 훅 재호출로
 * 자막이 다시 붙어 깜빡이지 않게).
 *
 * 정규화 규칙은 폰의 submatch.sh 와 동일:
 *   확장자 제거 -> ASCII ' ()[]{}.,;:!?_~' 제거 -> 소문자 (하이픈 유지, 한글 그대로)
 * 중복 키는 파일크기 큰 쪽, 크기 같으면 이름 짧은 쪽 1개만 남긴다.
 *
 * 후보 제목은 프로바이더 원본 제목(ctx.title), 정리된 제목(TitleNormalizer), 정리된 제목+연도
 * 순으로 시도하고, 시리즈는 SxxExx / NxNN 에피소드 코드가 붙은 파일을 우선 고른다.
 */
object BundledSubtitles {
    private const val TAG = "SubMatch"

    // 기기별 후보 경로 — 처음 발견되는 폴더를 쓴다 (셋톱박스 대비)
    private val FOLDERS = listOf(
        "/storage/emulated/0/Download/자막",
        "/sdcard/Download/자막",
        "/storage/emulated/0/Download/Subtitles",
    )
    private val EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "sub", "smi")
    private val STRIP = " ()[]{}.,;:!?_~".toCharArray()
    private val YEAR = Regex("(19|20)\\d{2}")

    /** SubtitleController.autoAttachProvider 에 꽂히는 훅. */
    fun provider(): (String?, Int?, Int?, Int?) -> List<OwnTVPlayer.ExternalSub> =
        { title, year, season, episode -> match(title, year, season, episode) }

    fun match(
        title: String?,
        year: Int? = null,
        season: Int? = null,
        episode: Int? = null,
    ): List<OwnTVPlayer.ExternalSub> {
        val dir = FOLDERS.map(::File).firstOrNull { it.isDirectory && it.canRead() }
        if (dir == null) { Log.i(TAG, "자막 폴더 없음/권한 없음"); return emptyList() }
        if (title.isNullOrBlank()) return emptyList()

        val index = index(dir)
        if (index.isEmpty()) { Log.i(TAG, "빈 인덱스: ${dir.absolutePath}"); return emptyList() }

        val keys = candidateKeys(title, year)
        if (keys.isEmpty()) return emptyList()

        if (season != null && episode != null) {
            matchEpisode(index, keys, season, episode)?.let { file ->
                Log.i(TAG, "EPISODE $title S${season}E$episode -> ${file.name}")
                return listOf(sub(file))
            }
        }

        for (key in keys) {
            val hit = resolve(index, key, year)
            if (hit != null) {
                val (file, kind) = hit
                Log.i(TAG, "$kind $title -> ${file.name}")
                return listOf(sub(file))
            }
        }
        Log.i(TAG, "NOMATCH $title")
        return emptyList()
    }

    private fun sub(file: File): OwnTVPlayer.ExternalSub =
        OwnTVPlayer.ExternalSub(
            path = file.absolutePath,
            title = file.nameWithoutExtension,
            lang = null,
            source = ExternalSubtitleSource.LOCAL,
        )

    /** 정규화키 -> 파일 1개. 크기 큰 쪽, 같으면 이름 짧은 쪽. */
    private fun index(dir: File): Map<String, File> {
        val out = HashMap<String, File>()
        dir.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            if (f.extension.lowercase() !in EXTENSIONS) return@forEach
            val k = normalize(f.nameWithoutExtension)
            if (k.isEmpty()) return@forEach
            val cur = out[k]
            when {
                cur == null -> out[k] = f
                f.length() > cur.length() -> out[k] = f
                f.length() == cur.length() && f.name.length < cur.name.length -> out[k] = f
            }
        }
        return out
    }

    /**
     * 매칭에 쓸 정규화 제목 키 후보 (우선순위 순):
     *   1) 정리된 제목 + 연도  ("The Matrix (1999)" -> thematrix1999)
     *   2) 프로바이더 원본 제목  (예전 BundledSubtitles 와 동일)
     *   3) 정리된 제목만
     */
    private fun candidateKeys(title: String, year: Int?): List<String> {
        val cleaned = runCatching { TitleNormalizer.normalize(title) }.getOrNull()
        val query = cleaned?.query?.takeIf { it.isNotBlank() }
        val y = year ?: cleaned?.year
        val out = LinkedHashSet<String>()
        if (query != null && y != null) out.add(normalize(query) + y.toString())
        val raw = normalize(title)
        if (raw.isNotEmpty()) out.add(raw)
        if (query != null) out.add(normalize(query))
        out.remove("")
        return out.toList()
    }

    private fun matchEpisode(index: Map<String, File>, keys: List<String>, season: Int, episode: Int): File? {
        val codes = listOf(
            String.format(java.util.Locale.ROOT, "s%02de%02d", season, episode),
            String.format(java.util.Locale.ROOT, "s%de%d", season, episode),
            String.format(java.util.Locale.ROOT, "%dx%02d", season, episode),
        )
        for (key in keys) {
            for (code in codes) index[key + code]?.let { return it }
        }
        // "쇼제목.S01E03.en.srt" 처럼 코드 뒤에 언어/릴리스 태그가 붙은 파일. 동률이면 붙이지 않는다.
        val cands = index.filterKeys { k -> keys.any { k.startsWith(it) } && codes.any { k.contains(it) } }
        if (cands.isEmpty()) return null
        if (cands.size == 1) return cands.values.first()
        val shortest = cands.keys.minOf { it.length }
        val best = cands.filterKeys { it.length == shortest }
        if (best.size == 1) return best.values.first()
        Log.i(TAG, "AMBIGUOUS episode (${cands.size}개) -> 자동 첨부 안 함")
        return null
    }

    /** EXACT -> PARTIAL(연도 일치 우선 -> 연도 키 우선 -> 가장 긴 키). 동률이면 null = 붙이지 않음. */
    private fun resolve(index: Map<String, File>, key: String, year: Int?): Pair<File, String>? {
        index[key]?.let { return it to "EXACT" }

        val cands = index.filterKeys { it.contains(key) || key.contains(it) }
        if (cands.isEmpty()) return null
        if (cands.size == 1) return cands.values.first() to "PARTIAL"

        // 재생 중인 항목의 연도가 파일명에 있는 후보를 우선한다 ("The Matrix" vs "...Reloaded" 구분).
        if (year != null) {
            val withCtxYear = cands.filterKeys { it.contains(year.toString()) }
            if (withCtxYear.size == 1) return withCtxYear.values.first() to "PARTIAL"
            if (withCtxYear.isNotEmpty()) return pickLongest(withCtxYear)?.let { it to "PARTIAL" }
        }

        val withYear = cands.filterKeys { YEAR.containsMatchIn(it) }
        val pool = if (withYear.isNotEmpty()) withYear else cands
        if (pool.size == 1) return pool.values.first() to "PARTIAL"

        pickLongest(pool)?.let { return it to "PARTIAL" }

        Log.i(TAG, "AMBIGUOUS $key (${pool.size}개) -> 자동 첨부 안 함")
        return null
    }

    private fun pickLongest(pool: Map<String, File>): File? {
        val longest = pool.keys.maxOf { it.length }
        val best = pool.filterKeys { it.length == longest }
        return if (best.size == 1) best.values.first() else null
    }

    /** submatch.sh 와 동일한 키 생성. ASCII 구두점만 제거, 그 외 문자(한글)는 보존. */
    private fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s.lowercase()) {
            if (c.code > 127) { sb.append(c); continue }
            if (STRIP.contains(c)) continue
            sb.append(c)
        }
        return sb.toString()
    }
}
