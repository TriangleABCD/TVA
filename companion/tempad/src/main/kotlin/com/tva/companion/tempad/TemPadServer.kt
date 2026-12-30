package com.tva.companion.tempad

import android.content.Context
import com.tva.core.database.LlmConfigStore
import com.tva.core.model.AgentEvent
import com.tva.core.model.HealthReport
import com.tva.core.model.LlmConfig
import com.tva.core.model.TimelineAuditSummary
import com.tva.core.model.TimelineSnapshot
import com.tva.engine.agent.OpenAiCompatibleClient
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
    val title: String = "TemPad 推送影片",
    val url: String,
)

@Serializable
private data class PushSearchRequest(val query: String)

@Serializable
private data class ImportTimelineRequest(
    val input: String,
    val label: String = "TemPad 导入",
    val runProbe: Boolean = true,
)

@Serializable
private data class RollbackTimelineRequest(val versionId: Long)

@Serializable
private data class DiscoverTimelineRequest(val instruction: String)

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

/**
 * TemPad (时间平板) embedded LAN HTTP server.
 * Handles LLM configuration, Sacred Timeline import/audit/discovery/rollback,
 * TVA Agent chat, push-to-search, and push-to-play on the TV.
 */
@Singleton
class TemPadServer @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val llmConfigStore: LlmConfigStore,
    private val llmClient: OpenAiCompatibleClient,
    private val agentRuntime: TvaAgentRuntime,
    private val timelineManager: SacredTimelineManager,
    private val discoveryWorkflow: SourceDiscoveryWorkflow,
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

    private val _pushSearchEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val pushSearchEvents: SharedFlow<String> = _pushSearchEvents.asSharedFlow()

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
                    method == Method.POST && path == "/api/timeline/import" -> handleImportTimeline(readBody(session))
                    method == Method.POST && path == "/api/timeline/audit" -> handleAuditTimeline()
                    method == Method.POST && path == "/api/timeline/discover" -> handleDiscoverTimeline(readBody(session))
                    method == Method.POST && path == "/api/timeline/rollback" -> handleRollbackTimeline(readBody(session))
                    method == Method.POST && path == "/api/agent/chat" -> handleAgentChat(readBody(session))
                    method == Method.POST && path == "/api/tv/play" -> handlePushPlay(readBody(session))
                    method == Method.POST && path == "/api/tv/search" -> handlePushSearch(readBody(session))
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
            "<html><body><h1>TVA TemPad</h1><p>Missing assets/tempad/index.html</p></body></html>"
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
        _notifications.tryEmit("📱 已通过 TemPad 更新模型配置 (${updated.fastModel})")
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
            _notifications.tryEmit("✨ 神圣时间线模型自检通过 (${res.latencyMs}ms)")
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

    private fun handleImportTimeline(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(ImportTimelineRequest.serializer(), rawBody)
        _notifications.tryEmit("🛰 TemPad 正在导入并体检影视源…")
        val res = runBlocking {
            timelineManager.importAndAudit(
                input = req.input,
                label = req.label.ifBlank { "TemPad 导入" },
                runProbe = req.runProbe,
            )
        }
        val resp = res.fold(
            onSuccess = { summary ->
                _notifications.tryEmit("✅ 神圣时间线已更新：${summary.healthySites}/${summary.totalSites} 站点可用")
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
        _notifications.tryEmit("🔍 正在对当前神圣时间线执行全站起播探针体检…")
        val res = runBlocking { timelineManager.reAuditActiveTimeline() }
        val resp = res.fold(
            onSuccess = { summary ->
                _notifications.tryEmit("✅ 体检完成：${summary.healthySites} 站健康，已剪枝 ${summary.prunedSites} 站")
                ImportTimelineResponse(ok = true, summary = summary)
            },
            onFailure = { err ->
                ImportTimelineResponse(ok = false, error = err.message ?: "体检失败")
            },
        )
        return jsonResponse(
            NanoHTTPD.Response.Status.OK,
            json.encodeToString(ImportTimelineResponse.serializer(), resp),
        )
    }

    private fun handleDiscoverTimeline(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(DiscoverTimelineRequest.serializer(), rawBody)
        val cfg = llmConfigStore.current()
        _notifications.tryEmit("✨ 时间管家正在执行自动寻源与探针验活…")
        val events = runBlocking {
            discoveryWorkflow.discoverAndHeal(cfg, req.instruction).toList()
        }
        val trace = mutableListOf<String>()
        var answer = ""
        var error = ""
        for (ev in events) {
            when (ev) {
                is AgentEvent.Thinking -> trace += ev.summary
                is AgentEvent.ToolStarted -> trace += "🔧 ${ev.displayLabel} (${ev.toolName})"
                is AgentEvent.ToolFinished -> trace += "${if (ev.success) "✅" else "❌"} ${ev.toolName}: ${ev.brief}"
                is AgentEvent.FinalAnswer -> answer = ev.content
                is AgentEvent.Failed -> error = ev.reason
            }
        }
        if (error.isEmpty()) {
            _notifications.tryEmit("✨ AI 自动寻源完成，神圣时间线已同步")
        }
        val resp = ChatResponse(ok = error.isEmpty(), answer = answer, trace = trace, error = error)
        return jsonResponse(NanoHTTPD.Response.Status.OK, json.encodeToString(ChatResponse.serializer(), resp))
    }

    private fun handleRollbackTimeline(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(RollbackTimelineRequest.serializer(), rawBody)
        val res = runBlocking { timelineManager.rollbackTo(req.versionId) }
        return res.fold(
            onSuccess = { snap ->
                _notifications.tryEmit("↩ 已回滚至快照 #${snap.versionId} (${snap.label})")
                jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":true,"versionId":${snap.versionId}}""")
            },
            onFailure = { err ->
                val msg = (err.message ?: "回滚失败").replace("\"", "'")
                jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":false,"error":"$msg"}""")
            },
        )
    }

    private fun handleAgentChat(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(ChatRequest.serializer(), rawBody)
        val cfg = llmConfigStore.current()
        val events = runBlocking {
            agentRuntime.run(
                config = cfg,
                systemPrompt = "你是 TVA（时间变异管理局）的电视端影视智能管家，回答简洁友好、中文回复，专注于电影/剧集推荐与观影问答。",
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
        _notifications.tryEmit("📺 TemPad 推送播放: ${req.title}")
        return jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":true}""")
    }

    private fun handlePushSearch(rawBody: String): NanoHTTPD.Response {
        val req = json.decodeFromString(PushSearchRequest.serializer(), rawBody)
        val q = req.query.trim()
        require(q.isNotBlank()) { "搜索关键词不能为空" }
        _pushSearchEvents.tryEmit(q)
        _notifications.tryEmit("🔍 TemPad 推送搜索: $q")
        return jsonResponse(NanoHTTPD.Response.Status.OK, """{"ok":true}""")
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
