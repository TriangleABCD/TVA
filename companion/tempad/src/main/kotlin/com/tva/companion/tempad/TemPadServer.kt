package com.tva.companion.tempad

import android.content.Context
import com.tva.core.database.LlmConfigStore
import com.tva.core.model.AgentEvent
import com.tva.core.model.HealthReport
import com.tva.core.model.LivePlaylistSummary
import com.tva.core.model.LlmConfig
import com.tva.core.model.QuickJsSpiderRecord
import com.tva.core.model.SpiderSelfHealResult
import com.tva.core.model.TimelineAuditSummary
import com.tva.core.model.TimelineSnapshot
import com.tva.core.model.VerifiedRecommendationResult
import com.tva.engine.agent.AiMediaDiscoveryWorkflow
import com.tva.engine.agent.LiveTvManager
import com.tva.engine.agent.OpenAiCompatibleClient
import com.tva.engine.agent.QuickJsSpiderSelfHealWorkflow
import com.tva.engine.agent.SacredTimelineManager
import com.tva.engine.agent.SourceDiscoveryWorkflow
import com.tva.engine.agent.TvaAgentRuntime
import dagger.hilt.android.qualifiers.ApplicationContext
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class TemPadPushPlayEvent(
    val title: String,
    val streamUrl: String,
)

data class TemPadPushSubtitleEvent(
    val urlOrSrt: String,
    val autoTranslate: Boolean,
)

@Serializable
private data class LlmConfigPayload(
    val baseUrl: String = "",
    val apiKey: String = "",
    val fastModel: String = "",
    val smartModel: String = "",
)

@Serializable
private data class LlmConfigStatusResponse(
    val configured: Boolean,
    val baseUrl: String,
    val maskedApiKey: String,
    val fastModel: String,
    val smartModel: String,
)

@Serializable
private data class ChatRequest(val prompt: String)

@Serializable
private data class ChatResponse(
    val ok: Boolean,
    val answer: String = "",
    val trace: List<String> = emptyList(),
    val error: String = "",
)

@Serializable
private data class PushPlayRequest(
    val title: String = "手机推送影片",
    val url: String,
)

@Serializable
private data class PushSearchRequest(
    val query: String,
    val fuzzy: Boolean = false,
)

@Serializable
private data class PlaylistExtractRequest(val input: String)

@Serializable
private data class PlaylistExtractResponse(
    val ok: Boolean,
    val summary: String = "",
    val count: Int = 0,
    val error: String = "",
)

@Serializable
private data class CompanionAskRequest(val question: String)

@Serializable
private data class PushSubtitleRequest(
    val urlOrSrt: String,
    val autoTranslate: Boolean = true,
)

@Serializable
private data class ImportTimelineRequest(
    val input: String,
    val label: String = "手机导入",
    val runProbe: Boolean = true,
)

@Serializable
private data class RollbackTimelineRequest(val versionId: Long)

@Serializable
private data class DiscoverTimelineRequest(val instruction: String = "")

@Serializable
private data class TimelineStateResponse(
    val activeSnapshot: TimelineSnapshot? = null,
    val snapshots: List<TimelineSnapshot> = emptyList(),
    val healthReports: List<HealthReport> = emptyList(),
)

@Serializable
private data class ImportTimelineResponse(
    val ok: Boolean,
    val summary: TimelineAuditSummary? = null,
    val error: String = "",
)

@Serializable
private data class TestConnectionResponse(
    val ok: Boolean,
    val latencyMs: Long,
    val reply: String = "",
    val error: String = "",
)

@Serializable
private data class LiveGroupCountDto(
    val name: String,
    val count: Int,
)

@Serializable
private data class LiveStateResponse(
    val label: String = "",
    val sourceUrl: String = "",
    val epgUrl: String = "",
    val channelCount: Int = 0,
    val groups: List<LiveGroupCountDto> = emptyList(),
)

@Serializable
private data class ImportLiveRequest(
    val input: String,
    val label: String = "手机导入直播源",
    val runClean: Boolean = false,
)

@Serializable
private data class LiveActionResponse(
    val ok: Boolean,
    val summary: LivePlaylistSummary? = null,
    val error: String = "",
)

@Serializable
private data class SpiderAuditItemDto(
    val siteKey: String,
    val version: Int,
    val lastHealNote: String,
    val hasBackup: Boolean,
    val diffText: String,
    val scriptPreview: String,
)

@Serializable
private data class SpiderListResponse(
    val spiders: List<SpiderAuditItemDto> = emptyList(),
)

@Serializable
private data class SpiderHealRequest(
    val siteKey: String,
    val targetUrl: String,
    val allowedDomain: String,
    val brokenScript: String = "",
    val errorHint: String = "网页结构变更，解析返回空结果",
    val testKeyword: String = "流浪地球",
)

@Serializable
private data class SpiderRollbackRequest(
    val siteKey: String,
)

/**
 * Embedded LAN HTTP server for the mobile companion web UI ("手机助手").
 */
@Singleton
class TemPadServer @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val llmConfigStore: LlmConfigStore,
    private val llmClient: OpenAiCompatibleClient,
    private val agentRuntime: TvaAgentRuntime,
    private val timelineManager: SacredTimelineManager,
    private val discoveryWorkflow: SourceDiscoveryWorkflow,
    private val mediaDiscoveryWorkflow: AiMediaDiscoveryWorkflow,
    private val liveTvManager: LiveTvManager,
    private val spiderSelfHealWorkflow: QuickJsSpiderSelfHealWorkflow,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var httpd: InternalHttpd? = null

    private val _notifications = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val notifications: SharedFlow<String> = _notifications.asSharedFlow()

    private val _pushPlayEvents = MutableSharedFlow<TemPadPushPlayEvent>(extraBufferCapacity = 8)
    val pushPlayEvents: SharedFlow<TemPadPushPlayEvent> = _pushPlayEvents.asSharedFlow()

    private val _pushSearchEvents = MutableSharedFlow<Pair<String, Boolean>>(extraBufferCapacity = 8)
    val pushSearchEvents: SharedFlow<Pair<String, Boolean>> = _pushSearchEvents.asSharedFlow()

    private val _pushPlaylistEvents = MutableSharedFlow<VerifiedRecommendationResult>(extraBufferCapacity = 4)
    val pushPlaylistEvents: SharedFlow<VerifiedRecommendationResult> = _pushPlaylistEvents.asSharedFlow()

    private val _pushCompanionQuestions = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val pushCompanionQuestions: SharedFlow<String> = _pushCompanionQuestions.asSharedFlow()

    private val _pushSubtitleEvents = MutableSharedFlow<TemPadPushSubtitleEvent>(extraBufferCapacity = 4)
    val pushSubtitleEvents: SharedFlow<TemPadPushSubtitleEvent> = _pushSubtitleEvents.asSharedFlow()

    var port: Int = DEFAULT_PORT
        private set

    fun startIfNeeded(): String {
        if (httpd?.isAlive != true) {
            val server = InternalHttpd(port)
            runCatching {
                server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
                httpd = server
            }
        }
        return currentUrl()
    }

    fun stop() {
        httpd?.stop()
        httpd = null
    }

    fun currentUrl(): String = "http://${LanAddressResolver.getLocalIpv4()}:$port"

    private inner class InternalHttpd(port: Int) : NanoHTTPD(port) {
        override fun serve(session: IHTTPSession): Response {
            val path = session.uri.orEmpty()
            val method = session.method

            return try {
                when {
                    method == Method.GET && (path == "/" || path == "/index.html") -> serveIndexHtml()
                    method == Method.GET && path == "/favicon.ico" ->
                        NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NO_CONTENT, "image/x-icon", "")
                    method == Method.GET && path == "/api/config/llm" -> handleGetLlmConfig()
                    method == Method.POST && path == "/api/config/llm" -> handleSaveLlmConfig(readBody(session))
                    method == Method.POST && path == "/api/config/llm/test" -> handleTestLlmConfig(readBody(session))
                    method == Method.GET && path == "/api/timeline" -> handleGetTimeline()
                    method == Method.POST && path == "/api/timeline/autofind" -> handleAutoFindTimeline()
                    method == Method.POST && path == "/api/timeline/import" -> handleImportTimeline(readBody(session))
                    method == Method.POST && path == "/api/timeline/audit" -> handleAuditTimeline()
                    method == Method.POST && path == "/api/timeline/discover" -> handleDiscoverTimeline(readBody(session))
                    method == Method.POST && path == "/api/timeline/rollback" -> handleRollbackTimeline(readBody(session))
                    method == Method.POST && path == "/api/agent/chat" -> handleAgentChat(readBody(session))
                    method == Method.POST && path == "/api/ai/playlist" -> handleExtractPlaylist(readBody(session))
                    method == Method.POST && path == "/api/ai/companion-ask" -> handleCompanionAsk(readBody(session))
                    method == Method.POST && path == "/api/tv/play" -> handlePushPlay(readBody(session))
                    method == Method.POST && path == "/api/tv/search" -> handlePushSearch(readBody(session))
                    method == Method.POST && path == "/api/tv/subtitle" -> handlePushSubtitle(readBody(session))
                    method == Method.GET && path == "/api/live" -> handleGetLive()
                    method == Method.POST && path == "/api/live/autoload" -> handleAutoLoadLive()
                    method == Method.POST && path == "/api/live/import" -> handleImportLive(readBody(session))
                    method == Method.POST && path == "/api/live/clean" -> handleCleanLive()
                    method == Method.GET && path == "/api/spiders" -> handleGetSpiders()
                    method == Method.POST && path == "/api/spiders/heal" -> handleHealSpider(readBody(session))
                    method == Method.POST && path == "/api/spiders/rollback" -> handleRollbackSpider(readBody(session))
                    else -> jsonResponse(NanoHTTPD.Response.Status.NOT_FOUND, """{"error":"Not Found: $path"}""")
                }
            } catch (e: Exception) {
                val safeMsg = (e.message ?: "Internal error").replace("\"", "'")
                jsonResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, """{"error":"$safeMsg"}""")
            }
        }
    }

    private fun serveIndexHtml(): NanoHTTPD.Response {
        val html = runCatching {
            context.assets.open("tempad/index.html").bufferedReader().use { it.readText() }
        }.getOrElse {
            "<html><body><h1>TVA 手机助手</h1><p>Missing assets/tempad/index.html</p></body></html>"
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "text/html; charset=utf-8", html)
    }

    private fun handleGetLlmConfig(): NanoHTTPD.Response {
        val cfg = llmConfigStore.current()
        val body = json.encodeToString(
            LlmConfigStatusResponse.serializer(),
            LlmConfigStatusResponse(
                configured = cfg.isConfigured,
                baseUrl = cfg.baseUrl,
                maskedApiKey = maskKey(cfg.apiKey),
                fastModel = cfg.fastModel,
                smartModel = cfg.smartModel,
            ),
        )
        return jsonResponse(NanoHTTPD.Response.Status.OK, body)
    }

    private fun handleSaveLlmConfig(rawBody: String): NanoHTTPD.Response {
        val payload = json.decodeFromString(LlmConfigPayload.serializer(), rawBody)
        val existing = llmConfigStore.current()
        val resolvedKey = if (payload.apiKey.isBlank() || payload.apiKey.contains("****")) {
            existing.apiKey
        } else {
            payload.apiKey
        }
        val updated = existing.copy(
            baseUrl = payload.baseUrl.ifBlank { existing.baseUrl },
            apiKey = resolvedKey,
            fastModel = payload.fastModel.ifBlank { existing.fastModel },
            smartModel = payload.smartModel.ifBlank { payload.fastModel.ifBlank { existing.smartModel } },
        )
        llmConfigStore.save(updated)
        _notifications.tryEmit("📱 已通过手机助手保存 AI 模型设置 (${updated.fastModel})")
        return handleGetLlmConfig()
    }

    private fun handleTestLlmConfig(rawBody: String): NanoHTTPD.Response {
        val current = llmConfigStore.current()
        val testCfg = if (rawBody.isNotBlank()) {
            runCatching {
                val p = json.decodeFromString(LlmConfigPayload.serializer(), rawBody)
                LlmConfig(
                    baseUrl = p.baseUrl.ifBlank { current.baseUrl },
                    apiKey = if (p.apiKey.isBlank() || p.apiKey.contains("****")) current.apiKey else p.apiKey,
                    fastModel = p.fastModel.ifBlank { current.fastModel },
                    smartModel = p.smartModel.ifBlank { p.fastModel.ifBlank { current.smartModel } },
                )
            }.getOrDefault(current)
        } else {
            current
        }

        val res = runBlocking { llmClient.testConnection(testCfg) }
        if (res.ok) {
            _notifications.tryEmit("✅ AI 模型连接正常 (${res.latencyMs}ms)")
        }
        val body = json.encodeToString(
            TestConnectionResponse.serializer(),
            TestConnectionResponse(
                ok = res.ok,
                latencyMs = res.latencyMs,
                reply = res.modelReply,
                error = res.errorMessage,
            ),
        )
        return jsonResponse(NanoHTTPD.Response.Status.OK, body)
    }

    private fun handleGetTimeline(): NanoHTTPD.Response {
        val state = runBlocking {
            val active = timelineManager.observeActiveSnapshot().first()
            val snapshots = timelineManager.observeSnapshots().first().take(10)
            val health = timelineManager.observeSiteHealth().first()
            TimelineStateResponse(
                activeSnapshot = active?.copy(configJson = ""),
                snapshots = snapshots.map { it.copy(configJson = "") },
                healthReports = health,
            )
        }
        return jsonResponse(
            NanoHTTPD.Response.Status.OK,
            json.encodeToString(TimelineStateResponse.serializer(), state),
        )
    }

    private fun handleAutoFindTimeline(): NanoHTTPD.Response {
        _notifications.tryEmit("🔍 正在自动扫描公开片源并测试播放…")
        val res = runBlocking { timelineManager.autoFindFromBuiltInIndexes() }
        val resp = res.fold(
            onSuccess = { summary ->
                _notifications.tryEmit("✅ 自动找到 ${summary.healthySites} 个可用片源，已启用！")
                ImportTimelineResponse(ok = true, summary = summary)
            },
            onFailure = { err ->
                ImportTimelineResponse(ok = false, error = err.message ?: "自动找源失败")
            },
        )
        return jsonResponse(
            NanoHTTPD.Response.Status.OK,
            json.encodeToString(ImportTimelineResponse.serializer(), resp),
        )
    }

    private fun handleImportTimeline(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(ImportTimelineRequest.serializer(), rawBody)
        _notifications.tryEmit("📡 正在导入并检测片源…")
        val res = runBlocking {
            timelineManager.importAndAudit(
                input = req.input,
                label = req.label.ifBlank { "手机导入" },
                runProbe = req.runProbe,
            )
        }
        val resp = res.fold(
            onSuccess = { summary ->
                _notifications.tryEmit("✅ 片源已更新：${summary.healthySites}/${summary.totalSites} 个可用")
                ImportTimelineResponse(ok = true, summary = summary)
            },
            onFailure = { err ->
                ImportTimelineResponse(ok = false, error = err.message ?: "导入失败")
            },
        )
        return jsonResponse(
            NanoHTTPD.Response.Status.OK,
            json.encodeToString(ImportTimelineResponse.serializer(), resp),
        )
    }

    private fun handleAuditTimeline(): NanoHTTPD.Response {
        _notifications.tryEmit("🩺 正在逐一检测当前片源是否可播…")
        val res = runBlocking { timelineManager.reAuditActiveTimeline() }
        val resp = res.fold(
            onSuccess = { summary ->
                _notifications.tryEmit("✅ 检测完成：${summary.healthySites} 个可用，屏蔽 ${summary.prunedSites} 个失效源")
                ImportTimelineResponse(ok = true, summary = summary)
            },
            onFailure = { err ->
                ImportTimelineResponse(ok = false, error = err.message ?: "检测失败")
            },
        )
        return jsonResponse(
            NanoHTTPD.Response.Status.OK,
            json.encodeToString(ImportTimelineResponse.serializer(), resp),
        )
    }

    private fun handleDiscoverTimeline(rawBody: String): NanoHTTPD.Response {
        val req = runCatching { json.decodeFromString(DiscoverTimelineRequest.serializer(), rawBody) }
            .getOrDefault(DiscoverTimelineRequest(instruction = ""))
        val cfg = llmConfigStore.current()
        _notifications.tryEmit("✨ AI 助手正在全网搜索最新可用片源…")
        val events = runBlocking {
            discoveryWorkflow.discoverAndHeal(cfg, req.instruction).toList()
        }
        val trace = mutableListOf<String>()
        var answer = ""
        var error = ""
        for (ev in events) {
            when (ev) {
                is AgentEvent.Thinking -> trace += ev.summary
                is AgentEvent.ToolStarted -> trace += "🔧 ${ev.displayLabel}"
                is AgentEvent.ToolFinished -> trace += "${if (ev.success) "✅" else "❌"} ${ev.toolName}: ${ev.brief}"
                is AgentEvent.FinalAnswer -> answer = ev.content
                is AgentEvent.Failed -> error = ev.reason
            }
        }
        if (error.isEmpty()) {
            _notifications.tryEmit("✅ AI 找源完成，片源已自动更新！")
        }
        val resp = ChatResponse(ok = error.isEmpty(), answer = answer, trace = trace, error = error)
        return jsonResponse(NanoHTTPD.Response.Status.OK, json.encodeToString(ChatResponse.serializer(), resp))
    }

    private fun handleRollbackTimeline(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(RollbackTimelineRequest.serializer(), rawBody)
        val res = runBlocking { timelineManager.rollbackTo(req.versionId) }
        return res.fold(
            onSuccess = { snap ->
                _notifications.tryEmit("↩ 已恢复历史片源版本 #${snap.versionId}")
                jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":true,"versionId":${snap.versionId}}""")
            },
            onFailure = { err ->
                val msg = (err.message ?: "恢复失败").replace("\"", "'")
                jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":false,"error":"$msg"}""")
            },
        )
    }

    private fun handleExtractPlaylist(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(PlaylistExtractRequest.serializer(), rawBody)
        val cfg = llmConfigStore.current()
        _notifications.tryEmit("✨ 正在从手机分享内容提取片单并逐一验证片源…")
        val res = runBlocking {
            val activeSites = timelineManager.observeActiveSites().first()
            val health = timelineManager.observeSiteHealth().first().associateBy { it.siteKey }
            mediaDiscoveryWorkflow.extractVerifiedPlaylistFromTextOrUrl(cfg, req.input, activeSites, health)
        }
        val resp = res.fold(
            onSuccess = { playlist ->
                _pushPlaylistEvents.tryEmit(playlist)
                _notifications.tryEmit("🎬 已生成手机片单：${playlist.items.size} 部实测可播影片已置顶首页！")
                PlaylistExtractResponse(ok = true, summary = playlist.summary, count = playlist.items.size)
            },
            onFailure = { err ->
                PlaylistExtractResponse(ok = false, error = err.message ?: "片单提取失败")
            },
        )
        return jsonResponse(
            NanoHTTPD.Response.Status.OK,
            json.encodeToString(PlaylistExtractResponse.serializer(), resp),
        )
    }

    private fun handleCompanionAsk(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(CompanionAskRequest.serializer(), rawBody)
        val q = req.question.trim()
        require(q.isNotBlank()) { "问题不能为空" }
        _pushCompanionQuestions.tryEmit(q)
        return jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":true}""")
    }

    private fun handlePushSubtitle(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(PushSubtitleRequest.serializer(), rawBody)
        require(req.urlOrSrt.isNotBlank()) { "请输入字幕链接或 SRT 内容" }
        _pushSubtitleEvents.tryEmit(TemPadPushSubtitleEvent(req.urlOrSrt.trim(), req.autoTranslate))
        _notifications.tryEmit("💬 已收到手机推送字幕，正在挂载到电视播放器…")
        return jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":true}""")
    }

    private fun handleAgentChat(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(ChatRequest.serializer(), rawBody)
        val cfg = llmConfigStore.current()
        val events = runBlocking {
            agentRuntime.run(
                config = cfg,
                systemPrompt = "你是 TVA 电视的 AI 观影助手，回答通俗易懂、简洁友好、适合全家人使用，专注于电影和电视剧推荐与问答。",
                userPrompt = req.prompt,
            ).toList()
        }

        val trace = mutableListOf<String>()
        var answer = ""
        var error = ""
        for (ev in events) {
            when (ev) {
                is AgentEvent.Thinking -> trace += ev.summary
                is AgentEvent.ToolStarted -> trace += "调用工具: ${ev.displayLabel}"
                is AgentEvent.ToolFinished -> trace += "工具完成: ${ev.toolName} (${if (ev.success) "成功" else "失败"})"
                is AgentEvent.FinalAnswer -> answer = ev.content
                is AgentEvent.Failed -> error = ev.reason
            }
        }

        val resp = ChatResponse(ok = error.isEmpty(), answer = answer, trace = trace, error = error)
        return jsonResponse(NanoHTTPD.Response.Status.OK, json.encodeToString(ChatResponse.serializer(), resp))
    }

    private fun handlePushPlay(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(PushPlayRequest.serializer(), rawBody)
        require(req.url.startsWith("http://") || req.url.startsWith("https://")) {
            "播放链接必须以 http:// 或 https:// 开头"
        }
        _pushPlayEvents.tryEmit(TemPadPushPlayEvent(title = req.title, streamUrl = req.url))
        _notifications.tryEmit("📺 手机推送播放: ${req.title}")
        return jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":true}""")
    }

    private fun handlePushSearch(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(PushSearchRequest.serializer(), rawBody)
        val q = req.query.trim()
        require(q.isNotBlank()) { "搜索内容不能为空" }
        _pushSearchEvents.tryEmit(q to req.fuzzy)
        _notifications.tryEmit(if (req.fuzzy) "✨ 手机发起 AI 凭剧情找片" else "🔍 手机推送搜索: $q")
        return jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":true}""")
    }

    private fun handleGetLive(): NanoHTTPD.Response {
        val active = runBlocking { liveTvManager.getActivePlaylist() }
        val resp = if (active != null) {
            LiveStateResponse(
                label = active.label,
                sourceUrl = active.sourceUrl,
                epgUrl = active.epgUrl,
                channelCount = active.channels.size,
                groups = active.groups.map { LiveGroupCountDto(it.name, it.channels.size) },
            )
        } else {
            LiveStateResponse()
        }
        return jsonResponse(NanoHTTPD.Response.Status.OK, json.encodeToString(LiveStateResponse.serializer(), resp))
    }

    private fun handleAutoLoadLive(): NanoHTTPD.Response {
        _notifications.tryEmit("📺 正在从公开源加载电视直播频道…")
        val res = runBlocking { liveTvManager.autoLoadDefaultLiveSources() }
        val resp = res.fold(
            onSuccess = { summary ->
                _notifications.tryEmit("✅ 已加载 ${summary.uniqueChannels} 个电视直播频道！")
                LiveActionResponse(ok = true, summary = summary)
            },
            onFailure = { err -> LiveActionResponse(ok = false, error = err.message ?: "加载直播源失败") },
        )
        return jsonResponse(NanoHTTPD.Response.Status.OK, json.encodeToString(LiveActionResponse.serializer(), resp))
    }

    private fun handleImportLive(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(ImportLiveRequest.serializer(), rawBody)
        _notifications.tryEmit("📺 正在导入自定义直播源…")
        val res = runBlocking {
            liveTvManager.importPlaylist(
                input = req.input,
                label = req.label.ifBlank { "手机导入直播源" },
                runQuickClean = req.runClean,
                llmConfig = llmConfigStore.current(),
            )
        }
        val resp = res.fold(
            onSuccess = { summary ->
                _notifications.tryEmit("✅ 已导入 ${summary.uniqueChannels} 个直播频道！")
                LiveActionResponse(ok = true, summary = summary)
            },
            onFailure = { err -> LiveActionResponse(ok = false, error = err.message ?: "导入直播源失败") },
        )
        return jsonResponse(NanoHTTPD.Response.Status.OK, json.encodeToString(LiveActionResponse.serializer(), resp))
    }

    private fun handleCleanLive(): NanoHTTPD.Response {
        _notifications.tryEmit("🩺 正在并发检测直播频道并清洗死台…")
        val res = runBlocking { liveTvManager.cleanActivePlaylist(llmConfig = llmConfigStore.current()) }
        val resp = res.fold(
            onSuccess = { summary ->
                _notifications.tryEmit("✅ 直播清洗完成：保留 ${summary.reachableChannels} 台，清理 ${summary.prunedLines} 条失效线路")
                LiveActionResponse(ok = true, summary = summary)
            },
            onFailure = { err -> LiveActionResponse(ok = false, error = err.message ?: "清洗失败") },
        )
        return jsonResponse(NanoHTTPD.Response.Status.OK, json.encodeToString(LiveActionResponse.serializer(), resp))
    }

    private fun handleGetSpiders(): NanoHTTPD.Response {
        val list = runBlocking { spiderSelfHealWorkflow.getAllSpiders() }
        val items = list.map { sp: QuickJsSpiderRecord ->
            val diff = if (!sp.previousScriptCode.isNullOrBlank()) {
                spiderSelfHealWorkflow.computeLineDiff(sp.previousScriptCode.orEmpty(), sp.scriptCode)
            } else {
                ""
            }
            SpiderAuditItemDto(
                siteKey = sp.siteKey,
                version = sp.version,
                lastHealNote = sp.lastHealNote,
                hasBackup = !sp.previousScriptCode.isNullOrBlank(),
                diffText = diff,
                scriptPreview = sp.scriptCode.take(600),
            )
        }
        return jsonResponse(
            NanoHTTPD.Response.Status.OK,
            json.encodeToString(SpiderListResponse.serializer(), SpiderListResponse(items)),
        )
    }

    private fun handleHealSpider(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(SpiderHealRequest.serializer(), rawBody)
        require(req.siteKey.isNotBlank() && req.targetUrl.isNotBlank()) { "请填写站点标识与目标网址" }
        val domain = req.allowedDomain.ifBlank {
            runCatching { java.net.URI(req.targetUrl).host.orEmpty() }.getOrDefault("")
        }
        _notifications.tryEmit("🛠 AI 正在沙箱自愈脚本爬虫：${req.siteKey}…")
        val result: SpiderSelfHealResult = runBlocking {
            spiderSelfHealWorkflow.selfHeal(
                config = llmConfigStore.current(),
                siteKey = req.siteKey.trim(),
                targetUrl = req.targetUrl.trim(),
                allowedDomain = domain,
                brokenScript = req.brokenScript.ifBlank { null },
                errorHint = req.errorHint,
                testKeyword = req.testKeyword.ifBlank { "流浪地球" },
                forceRun = true,
            )
        }
        if (result.success) {
            _notifications.tryEmit("✅ 爬虫 ${req.siteKey} 自愈通过（v${result.newVersion}）")
        }
        return jsonResponse(
            NanoHTTPD.Response.Status.OK,
            json.encodeToString(SpiderSelfHealResult.serializer(), result),
        )
    }

    private fun handleRollbackSpider(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(SpiderRollbackRequest.serializer(), rawBody)
        val res = runBlocking { spiderSelfHealWorkflow.rollbackSpider(req.siteKey) }
        return res.fold(
            onSuccess = { rec ->
                _notifications.tryEmit("↩ 已回滚爬虫 ${rec.siteKey} 至上一版本")
                jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":true,"version":${rec.version}}""")
            },
            onFailure = { err ->
                val msg = (err.message ?: "回滚失败").replace("\"", "'")
                jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":false,"error":"$msg"}""")
            },
        )
    }

    private fun readBody(session: NanoHTTPD.IHTTPSession): String {
        val files = HashMap<String, String>()
        session.parseBody(files)
        return files["postData"].orEmpty()
    }

    private fun maskKey(key: String): String {
        if (key.length <= 8) return if (key.isBlank()) "" else "****"
        return "${key.take(4)}****${key.takeLast(4)}"
    }

    private fun jsonResponse(status: NanoHTTPD.Response.Status, body: String): NanoHTTPD.Response =
        NanoHTTPD.newFixedLengthResponse(status, "application/json; charset=utf-8", body)

    companion object {
        const val DEFAULT_PORT = 9527
    }
}
