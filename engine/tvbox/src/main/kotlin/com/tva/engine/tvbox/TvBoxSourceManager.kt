package com.tva.engine.tvbox

import com.tva.core.model.HealthReport
import com.tva.core.model.HomeContentResult
import com.tva.core.model.SiteConfig
import com.tva.core.model.TvBoxConfig
import com.tva.core.model.VodDetail
import com.tva.core.model.VodItem
import com.tva.core.network.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches raw TVBox configs (URL or pasted JSON or single CMS URL) and executes
 * multi-site fan-out VOD browsing & search across active sites.
 */
@Singleton
class TvBoxSourceManager @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val configParser: TvBoxConfigParser,
    private val cmsSiteClient: CmsSiteClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun fetchRawText(url: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withTimeoutOrNull(8_000L) {
                val req = Request.Builder().url(url.trim()).get().build()
                okHttpClient.executeCancellable(req).use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code} fetching $url")
                    resp.body?.string().orEmpty()
                }
            } ?: error("连接超时: $url")
        }
    }

    /**
     * Accepts either:
     * 1. A TVBox JSON config URL (`https://.../config.json`)
     * 2. A direct Apple CMS VOD API URL (`https://.../api.php/provide/vod/`)
     * 3. Raw TVBox JSON text pasted directly
     */
    suspend fun loadConfigFromInput(input: String): Result<Pair<TvBoxConfig, String>> {
        val trimmed = input.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("//") || trimmed.startsWith("/*")) {
            return configParser.parse(trimmed).map { cfg ->
                cfg to json.encodeToString(TvBoxConfig.serializer(), cfg)
            }
        }

        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            if (isDirectCmsApiUrl(trimmed)) {
                val host = runCatching { java.net.URI(trimmed).host.orEmpty() }.getOrDefault("custom_cms")
                val singleCfg = TvBoxConfig(
                    sites = listOf(
                        SiteConfig(
                            key = "cms_${host.replace(".", "_")}",
                            name = host.ifBlank { "自定义 CMS 源" },
                            type = 1,
                            api = trimmed,
                        ),
                    ),
                )
                return Result.success(singleCfg to json.encodeToString(TvBoxConfig.serializer(), singleCfg))
            }

            val raw = fetchRawText(trimmed).getOrElse { return Result.failure(it) }
            // Auto-detect if URL actually returned a CMS API JSON ({"code":1,"list":[...],"class":[...]})
            if (raw.contains("\"vod_id\"") && raw.contains("\"list\"") && !raw.contains("\"sites\"")) {
                val host = runCatching { java.net.URI(trimmed).host.orEmpty() }.getOrDefault("cms_site")
                val singleCfg = TvBoxConfig(
                    sites = listOf(
                        SiteConfig(
                            key = "cms_${host.replace(".", "_")}",
                            name = host.ifBlank { "CMS 影视源" },
                            type = 1,
                            api = trimmed,
                        ),
                    ),
                )
                return Result.success(singleCfg to json.encodeToString(TvBoxConfig.serializer(), singleCfg))
            }

            return configParser.parse(raw).map { cfg ->
                cfg to json.encodeToString(TvBoxConfig.serializer(), cfg)
            }
        }

        return Result.failure(IllegalArgumentException("请输入有效的 http(s) 源链接或 TVBox JSON 配置"))
    }

    fun decodeStoredConfig(configJson: String): TvBoxConfig =
        runCatching { json.decodeFromString(TvBoxConfig.serializer(), configJson) }
            .getOrElse { configParser.parse(configJson).getOrDefault(TvBoxConfig()) }

    fun encodeConfig(config: TvBoxConfig): String =
        json.encodeToString(TvBoxConfig.serializer(), config)

    fun filterSupportedVodSites(config: TvBoxConfig): List<SiteConfig> =
        config.sites.filter { site ->
            (site.type == 0 || site.type == 1) &&
                (site.api.startsWith("http://", ignoreCase = true) || site.api.startsWith("https://", ignoreCase = true))
        }

    suspend fun fetchHome(site: SiteConfig): Result<HomeContentResult> =
        cmsSiteClient.fetchHome(site)

    suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int = 1): Result<List<VodItem>> =
        cmsSiteClient.fetchCategory(site, typeId, page)

    suspend fun fetchDetail(site: SiteConfig, vodId: String): Result<VodDetail> =
        cmsSiteClient.fetchDetail(site, vodId)

    /**
     * Concurrent bounded fan-out search across all searchable sites.
     * Slow/dead sites time out individually (6s) without blocking fast results.
     */
    suspend fun searchAcrossSites(
        sites: List<SiteConfig>,
        keyword: String,
        healthBySite: Map<String, HealthReport> = emptyMap(),
        maxConcurrency: Int = 5,
    ): List<VodItem> = coroutineScope {
        val semaphore = Semaphore(maxConcurrency)
        val targets = sites
            .filter { it.searchable }
            .sortedByDescending { healthBySite[it.key]?.healthScore ?: 50f }
            .take(15)

        targets.map { site ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    withTimeoutOrNull(6_000L) {
                        cmsSiteClient.search(site, keyword).getOrDefault(emptyList())
                    }.orEmpty()
                }
            }
        }.awaitAll().flatten()
    }

    private fun isDirectCmsApiUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("/provide/vod") || lower.contains("api.php/provide")
    }
}
