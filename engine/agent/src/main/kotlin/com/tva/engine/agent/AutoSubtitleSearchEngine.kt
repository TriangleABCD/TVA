package com.tva.engine.agent

import com.tva.core.model.AgentMessage
import com.tva.core.model.AgentRole
import com.tva.core.model.AutoSubtitleSearchResult
import com.tva.core.model.LlmConfig
import com.tva.core.model.RemoteSubtitleCandidate
import com.tva.core.network.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

data class ParsedMediaMeta(
    val cleanTitle: String,
    val season: Int,
    val episode: Int?,
)

/**
 * Zero-API-key, China-direct automatic subtitle search engine.
 * Pipeline:
 * 1. Parse clean movie/series title, season, and episode from VOD metadata.
 * 2. Resolve original/English title & year via Douban public suggest API
 *    (with optional tiny Fast LLM fallback for Chinese-only titles when configured).
 * 3. Resolve exact IMDb ID (`tt...`) via IMDb public suggest JSON endpoint.
 * 4. Query OpenSubtitles v3 Stremio public endpoint for direct UTF-8 `.srt` download URLs,
 *    ranking Chinese subtitles first and English subtitles right after (for AI bilingual polishing).
 */
@Singleton
class AutoSubtitleSearchEngine @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val llmClient: OpenAiCompatibleClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun searchSubtitles(
        rawTitle: String,
        episodeName: String = "",
        llmConfig: LlmConfig? = null,
        doubanBaseUrl: String = DEFAULT_DOUBAN_BASE,
        imdbBaseUrl: String = DEFAULT_IMDB_BASE,
        openSubBaseUrl: String = DEFAULT_OPENSUB_BASE,
    ): Result<AutoSubtitleSearchResult> = withContext(Dispatchers.IO) {
        runCatching {
            val meta = parseMediaMeta(rawTitle, episodeName)
            require(meta.cleanTitle.isNotBlank()) { "影片标题为空，无法检索字幕" }

            // 1. Douban suggest: Chinese title -> original/English sub_title + year + isSeries hint
            val doubanHit = fetchDoubanSuggestion(meta.cleanTitle, doubanBaseUrl)
            val isLikelySeries = meta.episode != null || doubanHit?.hasEpisodes == true

            // 2. Build ranked IMDb lookup queries
            val queries = LinkedHashSet<String>()
            val doubanSub = doubanHit?.subTitle.orEmpty().trim()
            if (doubanSub.isNotBlank() && containsLatinLetters(doubanSub)) {
                queries += doubanSub
            }
            if (queries.isEmpty() && llmConfig != null && llmConfig.isConfigured && containsCjk(meta.cleanTitle)) {
                val aiEnglish = inferEnglishTitleWithLlm(llmConfig, meta.cleanTitle)
                if (aiEnglish.isNotBlank()) queries += aiEnglish
            }
            queries += meta.cleanTitle
            if (doubanSub.isNotBlank()) queries += doubanSub

            // 3. IMDb suggest -> exact tt... ID
            var resolvedImdb: ImdbHit? = null
            for (q in queries) {
                val hit = fetchImdbSuggestion(
                    query = q,
                    preferredYear = doubanHit?.year.orEmpty(),
                    preferSeries = isLikelySeries,
                    imdbBaseUrl = imdbBaseUrl,
                )
                if (hit != null) {
                    resolvedImdb = hit
                    break
                }
            }
            val imdb = resolvedImdb ?: error("暂未匹配到「${meta.cleanTitle}」的公开字幕库索引")

            // 4. Fetch direct UTF-8 SRT candidates from OpenSubtitles v3
            val isSeriesEndpoint = meta.episode != null && (imdb.isSeries || isLikelySeries)
            var candidates = if (isSeriesEndpoint) {
                fetchOpenSubtitlesV3(
                    imdbId = imdb.id,
                    season = meta.season,
                    episode = meta.episode,
                    openSubBaseUrl = openSubBaseUrl,
                )
            } else {
                fetchOpenSubtitlesV3(
                    imdbId = imdb.id,
                    season = null,
                    episode = null,
                    openSubBaseUrl = openSubBaseUrl,
                )
            }

            // Fallback: if series endpoint had 0 hits, try movie endpoint (some mini-series/OVAs are filed as movies)
            if (candidates.isEmpty() && isSeriesEndpoint) {
                candidates = fetchOpenSubtitlesV3(
                    imdbId = imdb.id,
                    season = null,
                    episode = null,
                    openSubBaseUrl = openSubBaseUrl,
                )
            }

            require(candidates.isNotEmpty()) { "未在公开字幕库找到「${meta.cleanTitle}」的可用字幕" }

            AutoSubtitleSearchResult(
                imdbId = imdb.id,
                resolvedTitle = imdb.title.ifBlank { meta.cleanTitle },
                season = if (isSeriesEndpoint) meta.season else null,
                episode = if (isSeriesEndpoint) meta.episode else null,
                candidates = candidates,
            )
        }
    }

    fun parseMediaMeta(rawTitle: String, episodeName: String): ParsedMediaMeta {
        var title = rawTitle.trim()
        var season = 1

        // Extract explicit season from title: "第二季", "第2季", "Season 2", "S02"
        val cnSeasonRegex = Regex("""第([一二三四五六七八九十\d]+)季""")
        cnSeasonRegex.find(title)?.let { m ->
            season = parseChineseOrArabicNumber(m.groupValues[1]) ?: 1
            title = title.replace(m.value, " ")
        }
        val enSeasonRegex = Regex("""(?i)(?:season\s*|(?:\b|\s)s)(\d{1,2})\b""")
        enSeasonRegex.find(title)?.let { m ->
            season = m.groupValues[1].toIntOrNull() ?: season
            title = title.replace(m.value, " ")
        }

        // Strip brackets & resolution/audio suffixes from title
        title = title.replace(Regex("""[\[\(（【].*?[\]\)）】]"""), " ")
        title = title.replace(
            Regex("""(?i)\b(4k|2160p|1080p|720p|hd|bd|uhd|hdr|web-dl|bluray|remux|tc|ts)\b"""),
            " ",
        )
        title = title.replace(Regex("""(国语|粤语|双语|中字|中英双字|蓝光|高清|超清|完整版|未删减版|导演剪辑版|全集|更新至.*)"""), " ")
        title = title.replace(Regex("""\s+"""), " ").trim()

        // Extract episode number from episodeName (returns null for movie labels like "正片", "HD国语", "蓝光")
        val epClean = episodeName.trim()
        val episode: Int? = when {
            epClean.isBlank() -> null
            epClean.contains("正片") || epClean.contains("全片") || epClean.contains("剧场") -> null
            Regex("""(?i)^(hd|bd|tc|ts|4k|1080p|720p|国语|粤语|中字|超清|高清|蓝光|抢先).*$""").matches(epClean) -> null
            else -> {
                Regex("""第\s*(\d{1,4})\s*[集话期]""").find(epClean)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: Regex("""(?i)(?:s\d{1,2}\s*)?(?:ep?|episode)\s*0*(\d{1,4})\b""").find(epClean)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: Regex("""^0*(\d{1,4})$""").find(epClean)?.groupValues?.getOrNull(1)?.toIntOrNull()
            }
        }

        // Also check if episodeName itself carries season: "S02E05"
        Regex("""(?i)\bs0*(\d{1,2})\s*e0*\d{1,4}\b""").find(epClean)?.let { m ->
            season = m.groupValues[1].toIntOrNull() ?: season
        }

        return ParsedMediaMeta(
            cleanTitle = title.ifBlank { rawTitle.trim() },
            season = season.coerceAtLeast(1),
            episode = episode?.takeIf { it > 0 },
        )
    }

    private data class DoubanHit(
        val title: String,
        val subTitle: String,
        val year: String,
        val hasEpisodes: Boolean,
    )

    private suspend fun fetchDoubanSuggestion(query: String, doubanBaseUrl: String): DoubanHit? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "${doubanBaseUrl.trimEnd('/')}/j/subject_suggest?q=$encoded"
        val body = httpGetString(url, timeoutMs = 5_000L) ?: return null
        return runCatching {
            val arr = json.parseToJsonElement(body.trim()).jsonArray
            val first = arr.firstOrNull { elem ->
                val obj = elem as? JsonObject ?: return@firstOrNull false
                val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                type == "movie" || type == "tv" || type.isBlank()
            } as? JsonObject ?: return null

            DoubanHit(
                title = first["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                subTitle = first["sub_title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                year = first["year"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                hasEpisodes = first["episode"]?.jsonPrimitive?.contentOrNull.orEmpty().isNotBlank(),
            )
        }.getOrNull()
    }

    private data class ImdbHit(
        val id: String,
        val title: String,
        val year: String,
        val isSeries: Boolean,
    )

    private suspend fun fetchImdbSuggestion(
        query: String,
        preferredYear: String,
        preferSeries: Boolean,
        imdbBaseUrl: String,
    ): ImdbHit? {
        val normalized = query.trim()
        if (normalized.isBlank()) return null
        val encoded = URLEncoder.encode(normalized, "UTF-8").replace("+", "%20")
        val url = "${imdbBaseUrl.trimEnd('/')}/suggestion/x/$encoded.json"
        val body = httpGetString(url, timeoutMs = 6_000L) ?: return null

        return runCatching {
            val root = json.parseToJsonElement(body.trim()).jsonObject
            val arr = root["d"] as? JsonArray ?: return null
            val hits = arr.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (!id.startsWith("tt")) return@mapNotNull null
                val title = obj["l"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val year = obj["y"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val qid = obj["qid"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
                val isSeries = qid.contains("series") || qid == "tvmini" || qid == "tv"
                ImdbHit(id = id, title = title, year = year, isSeries = isSeries)
            }
            if (hits.isEmpty()) return null

            hits.maxByOrNull { hit ->
                var score = 0
                if (preferredYear.isNotBlank() && hit.year == preferredYear) score += 50
                if (preferSeries == hit.isSeries) score += 25
                if (hit.title.equals(normalized, ignoreCase = true)) score += 20
                score
            }
        }.getOrNull()
    }

    private suspend fun fetchOpenSubtitlesV3(
        imdbId: String,
        season: Int?,
        episode: Int?,
        openSubBaseUrl: String,
    ): List<RemoteSubtitleCandidate> {
        val path = if (season != null && episode != null) {
            "subtitles/series/$imdbId:$season:$episode.json"
        } else {
            "subtitles/movie/$imdbId.json"
        }
        val url = "${openSubBaseUrl.trimEnd('/')}/$path"
        val body = httpGetString(url, timeoutMs = 7_500L) ?: return emptyList()

        return runCatching {
            val root = json.parseToJsonElement(body.trim()).jsonObject
            val arr = root["subtitles"] as? JsonArray ?: return emptyList()

            val chinese = mutableListOf<RemoteSubtitleCandidate>()
            val english = mutableListOf<RemoteSubtitleCandidate>()
            val seenUrls = HashSet<String>()

            arr.forEach { elem ->
                val obj = elem as? JsonObject ?: return@forEach
                val subUrl = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val lang = obj["lang"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (!subUrl.startsWith("http://") && !subUrl.startsWith("https://")) return@forEach
                if (!seenUrls.add(subUrl)) return@forEach

                when {
                    lang in CHINESE_LANG_CODES || lang.startsWith("zh") -> {
                        if (chinese.size < 5) {
                            chinese += RemoteSubtitleCandidate(
                                id = id.ifBlank { "zh_${chinese.size + 1}" },
                                url = subUrl,
                                langCode = lang,
                                langLabel = "中文 ${chinese.size + 1}",
                            )
                        }
                    }

                    lang == "eng" || lang == "en" -> {
                        if (english.size < 3) {
                            english += RemoteSubtitleCandidate(
                                id = id.ifBlank { "en_${english.size + 1}" },
                                url = subUrl,
                                langCode = lang,
                                langLabel = "英文 ${english.size + 1}",
                            )
                        }
                    }
                }
            }

            chinese + english
        }.getOrDefault(emptyList())
    }

    private suspend fun inferEnglishTitleWithLlm(config: LlmConfig, chineseTitle: String): String {
        val resp = llmClient.chatCompletion(
            config = config,
            messages = listOf(
                AgentMessage(
                    role = AgentRole.SYSTEM,
                    content = "你是影视片名翻译助手。请仅输出输入中文影视作品在 IMDb 上最常用的官方英文片名，不要加引号、年份或任何多余解释。",
                ),
                AgentMessage(role = AgentRole.USER, content = chineseTitle),
            ),
            useSmartModel = false,
            temperature = 0.0,
        ).getOrNull()?.content.orEmpty()
        return resp.lines().firstOrNull().orEmpty().trim().trim('"', '\'', '《', '》')
    }

    private suspend fun httpGetString(url: String, timeoutMs: Long): String? =
        withTimeoutOrNull(timeoutMs) {
            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0")
                    .get()
                    .build()
                okHttpClient.executeCancellable(req).use { resp ->
                    if (!resp.isSuccessful) return@use null
                    resp.body?.string()
                }
            }.getOrNull()
        }

    private fun containsLatinLetters(text: String): Boolean =
        text.any { it in 'A'..'Z' || it in 'a'..'z' }

    private fun containsCjk(text: String): Boolean =
        text.any { it in '\u4E00'..'\u9FFF' }

    private fun parseChineseOrArabicNumber(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        return when (raw.trim()) {
            "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4; "五" -> 5
            "六" -> 6; "七" -> 7; "八" -> 8; "九" -> 9; "十" -> 10
            else -> null
        }
    }

    companion object {
        const val DEFAULT_DOUBAN_BASE = "https://movie.douban.com"
        const val DEFAULT_IMDB_BASE = "https://v3.sg.media-imdb.com"
        const val DEFAULT_OPENSUB_BASE = "https://opensubtitles-v3.strem.io"

        private val CHINESE_LANG_CODES = setOf("zho", "chi", "zht", "zhe", "chs", "cht", "zh-cn", "zh-tw", "cn")
    }
}
