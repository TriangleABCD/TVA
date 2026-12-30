package com.tva.engine.agent

import com.tva.core.model.AgentEvent
import com.tva.core.model.LlmConfig
import com.tva.engine.tvbox.BuiltInSourceIndexes
import com.tva.engine.tvbox.TvBoxSourceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Autonomous AI Source Discovery Workflow (Web Search + Web Fetch + Real Playback Probing).
 * Even if all built-in default index URLs expire in the future, the AI Agent searches GitHub
 * and the open web on its own, fetches candidate config links, probes real video streams,
 * and saves the best verified sources automatically.
 */
@Singleton
class SourceDiscoveryWorkflow @Inject constructor(
    private val agentRuntime: TvaAgentRuntime,
    private val sourceManager: TvBoxSourceManager,
    private val timelineManager: SacredTimelineManager,
    private val okHttpClient: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun discoverAndHeal(
        config: LlmConfig,
        userInstruction: String = "请帮我自动全网搜索最新可用的 TVBox 或 CMS 影视片源，测试能正常播放后保存启用。",
    ): Flow<AgentEvent> {
        val tools = listOf(
            buildWebSearchTool(),
            buildWebFetchTool(),
            buildProbeAndCommitTool(),
            buildCurrentSourcesTool(),
        )

        val defaultSeeds = BuiltInSourceIndexes.defaults.joinToString("\n") { "- ${it.name}: ${it.urls.first()}" }

        val systemPrompt = """
            你是 TVA 电视软件的「AI 自动找源助手」。
            用户不想自己去网上到处找影视源链接，你的任务是自动帮用户找到能稳定播放电影和电视剧的 TVBox JSON 或 MoonTV/CMS 片源配置，实测能播后直接保存启用。

            你拥有以下工具：
            1. web_search：联网搜索 GitHub 仓库与公开网页，发现最新的 TVBox / MoonTV / CMS 影视源索引页。
            2. web_fetch：抓取任意网页、GitHub README 或 JSON 链接，自动提取其中候选的 .json / provide/vod 链接（并自动把 raw.githubusercontent.com 转成国内更稳定的 cdn.jsdelivr.net 镜像供你选用）。
            3. probe_and_commit_config：对候选配置链接执行真实视频起播检测、过滤广告/失效站并自动保存为当前可用片源。
            4. get_current_sources：查看电视当前已有片源数量。

            默认内置的公开候选索引（可作为保底参考，但如果用户要求找新源或默认源失效，请主动用 web_search 全网搜索新仓库）：
            $defaultSeeds

            执行策略：
            - 如果用户指定了某个方向（如“全网找最新源”），先用 web_search 搜索（例如关键词 "tvbox json api.php/provide/vod" 或 "moontv config.json api_site"），再用 web_fetch 抓仓库 README 找到真实 JSON 链接，最后调用 probe_and_commit_config 实测并保存。
            - 最多尝试 3 个候选配置，只要成功测出健康可用站点即停止，不要浪费步数。
            - 最终用通俗易懂、适合给家人看的大白话中文汇报结果（不要使用任何技术黑话）。
        """.trimIndent()

        return agentRuntime.run(
            config = config,
            systemPrompt = systemPrompt,
            userPrompt = userInstruction.ifBlank { "请帮我全网自动找一批能流畅播放的高清影视片源并启用。" },
            allowedTools = tools,
            maxStepsOverride = 8,
        )
    }

    private fun buildWebSearchTool(): TvaTool = object : TvaTool {
        override val name = "web_search"
        override val displayLabel = "联网搜索公开片源仓库与网页"
        override val description = "Search GitHub repositories and public web results for fresh TVBox/MoonTV/CMS JSON source configs."
        override val parametersSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("query") {
                    put("type", "string")
                    put("description", "Search query, e.g. 'tvbox json sites' or 'moontv config.json'")
                }
            }
        }

        override suspend fun execute(argumentsJson: String): Result<String> = withContext(Dispatchers.IO) {
            runCatching {
                val query = json.parseToJsonElement(argumentsJson).jsonObject["query"]
                    ?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                require(query.isNotBlank()) { "搜索关键词不能为空" }

                val githubResults = searchGitHubRepos(query)
                val webResults = searchDuckDuckGoHtml(query)

                buildJsonObject {
                    put("query", query)
                    put(
                        "githubRepos",
                        buildJsonArray {
                            githubResults.forEach { add(it) }
                        },
                    )
                    put(
                        "webResults",
                        buildJsonArray {
                            webResults.forEach { add(it) }
                        },
                    )
                }.toString()
            }
        }
    }

    private fun buildWebFetchTool(): TvaTool = object : TvaTool {
        override val name = "web_fetch"
        override val displayLabel = "抓取网页并提取片源链接"
        override val description = "Fetch any webpage, GitHub repo README, or raw file URL and extract candidate TVBox/CMS JSON links."
        override val parametersSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("url") {
                    put("type", "string")
                    put("description", "HTTP/HTTPS URL to fetch")
                }
            }
        }

        override suspend fun execute(argumentsJson: String): Result<String> = runCatching {
            val url = json.parseToJsonElement(argumentsJson).jsonObject["url"]
                ?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(url.startsWith("http")) { "缺少有效的 http(s) 链接" }

            // If user/AI passed a GitHub repo homepage, fetch its README via jsDelivr or raw cleanly
            val fetchUrl = normalizeGitHubReadmeUrl(url)
            val raw = sourceManager.fetchRawText(fetchUrl).getOrElse {
                sourceManager.fetchRawText(url).getOrThrow()
            }

            val plain = if (raw.contains("<html", ignoreCase = true)) {
                Jsoup.parse(raw).text()
            } else {
                raw
            }

            val urlRegex = Regex("""https?://[^\s"'<>)\]`]+""")
            val links = urlRegex.findAll(raw)
                .map { it.value.trimEnd(',', '.', ';', ')') }
                .filter {
                    it.contains(".json", ignoreCase = true) ||
                        it.contains("provide/vod", ignoreCase = true) ||
                        it.contains("raw.githubusercontent", ignoreCase = true) ||
                        it.contains("cdn.jsdelivr.net/gh", ignoreCase = true)
                }
                .flatMap { link ->
                    val mirror = toJsDelivrMirror(link)
                    if (mirror != null) listOf(mirror, link) else listOf(link)
                }
                .distinct()
                .take(20)
                .toList()

            buildJsonObject {
                put("fetchedUrl", fetchUrl)
                put("candidateLinksCount", links.size)
                put("candidateLinks", links.joinToString("\n"))
                put("preview", plain.take(900))
            }.toString()
        }
    }

    private fun buildProbeAndCommitTool(): TvaTool = object : TvaTool {
        override val name = "probe_and_commit_config"
        override val displayLabel = "实测播放线路并保存片源"
        override val description = "Fetch a candidate TVBox/MoonTV JSON or CMS API URL, run real playback probes, filter bad/ad sites, and save as active sources."
        override val parametersSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("url") {
                    put("type", "string")
                    put("description", "Candidate JSON config URL or Apple CMS API URL")
                }
                putJsonObject("label") {
                    put("type", "string")
                    put("description", "Short plain-Chinese name for this source pack")
                }
            }
        }

        override suspend fun execute(argumentsJson: String): Result<String> = runCatching {
            val args = json.parseToJsonElement(argumentsJson).jsonObject
            val url = args["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val label = args["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "AI 自动优选片源" }
            val summary = timelineManager.importAndAudit(input = url, label = label, runProbe = true).getOrThrow()

            buildJsonObject {
                put("savedVersionId", summary.snapshotVersionId ?: -1L)
                put("totalSites", summary.totalSites)
                put("healthySites", summary.healthySites)
                put("filteredSites", summary.prunedSites)
                put("avgHealthScore", summary.avgHealthScore.toInt())
                put(
                    "topSites",
                    summary.reports.take(5).joinToString("; ") { "${it.siteName}(${it.healthScore.toInt()}分,${it.note})" },
                )
            }.toString()
        }
    }

    private fun buildCurrentSourcesTool(): TvaTool = object : TvaTool {
        override val name = "get_current_sources"
        override val displayLabel = "查看当前已保存片源"
        override val description = "Read the count of currently active video sources."
        override val parametersSchema = buildJsonObject { put("type", "object") }

        override suspend fun execute(argumentsJson: String): Result<String> = runCatching {
            val cfg = timelineManager.getActiveConfig()
            buildJsonObject {
                put("hasActiveSources", cfg != null)
                put("activeSiteCount", cfg?.sites?.size ?: 0)
            }.toString()
        }
    }

    private fun searchGitHubRepos(query: String): List<JsonObject> = runCatching {
        val url = "https://api.github.com/search/repositories".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("sort", "updated")
            .addQueryParameter("per_page", "6")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val items = root["items"] as? JsonArray ?: return emptyList()
            items.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val fullName = obj["full_name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val branch = obj["default_branch"]?.jsonPrimitive?.contentOrNull ?: "main"
                val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty().take(120)
                buildJsonObject {
                    put("repo", fullName)
                    put("readmeUrl", "https://cdn.jsdelivr.net/gh/$fullName@$branch/README.md")
                    put("description", desc)
                }
            }
        }
    }.getOrDefault(emptyList())

    private fun searchDuckDuckGoHtml(query: String): List<JsonObject> = runCatching {
        val url = "https://html.duckduckgo.com/html/".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .build()
        val req = Request.Builder().url(url).get().build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val doc = Jsoup.parse(resp.body?.string().orEmpty())
            doc.select("a.result__a").take(6).mapNotNull { el ->
                val title = el.text().trim()
                val href = el.attr("href").trim()
                if (title.isBlank() || href.isBlank()) return@mapNotNull null
                buildJsonObject {
                    put("title", title)
                    put("url", href)
                }
            }
        }
    }.getOrDefault(emptyList())

    internal fun toJsDelivrMirror(url: String): String? {
        val match = Regex("""^https?://raw\.githubusercontent\.com/([^/]+)/([^/]+)/([^/]+)/(.+)$""").find(url)
            ?: return null
        val (owner, repo, branch, path) = match.destructured
        return "https://gcore.jsdelivr.net/gh/$owner/$repo@$branch/$path"
    }

    private fun normalizeGitHubReadmeUrl(url: String): String {
        val repoMatch = Regex("""^https?://github\.com/([^/]+)/([^/?#]+)/?$""").find(url)
        if (repoMatch != null) {
            val (owner, repo) = repoMatch.destructured
            return "https://gcore.jsdelivr.net/gh/$owner/$repo@main/README.md"
        }
        return toJsDelivrMirror(url) ?: url
    }
}
