package com.tva.app.ui

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tva.companion.tempad.QrCodeGenerator
import com.tva.companion.tempad.TemPadPushPlayEvent
import com.tva.companion.tempad.TemPadServer
import com.tva.core.database.LlmConfigStore
import com.tva.core.model.LlmConfig
import com.tva.core.model.StatusPillMessage
import com.tva.engine.agent.OpenAiCompatibleClient
import com.tva.engine.playback.PlaybackProbe
import com.tva.engine.playback.TvaPlayerFactory
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ActivePlaybackTarget(
    val title: String,
    val streamUrl: String,
)

data class TvaUiState(
    val temPadUrl: String = "",
    val temPadQrBitmap: Bitmap? = null,
    val llmConfig: LlmConfig = LlmConfig(),
    val lastLlmCheckText: String = "尚未执行时间线模型自检",
    val checkingLlm: Boolean = false,
    val probingDemoStream: Boolean = false,
    val activeStatusPill: StatusPillMessage? = null,
    val activePlayback: ActivePlaybackTarget? = null,
)

@HiltViewModel
class TvaMainViewModel @Inject constructor(
    private val temPadServer: TemPadServer,
    private val llmConfigStore: LlmConfigStore,
    private val llmClient: OpenAiCompatibleClient,
    private val playbackProbe: PlaybackProbe,
    val playerFactory: TvaPlayerFactory,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TvaUiState())
    val uiState: StateFlow<TvaUiState> = _uiState.asStateFlow()

    private val _openPlayerSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val openPlayerSignal: SharedFlow<Unit> = _openPlayerSignal.asSharedFlow()

    init {
        val url = temPadServer.startIfNeeded()
        val qr = QrCodeGenerator.generate(url, sizePx = 360)
        _uiState.update {
            it.copy(
                temPadUrl = url,
                temPadQrBitmap = qr,
                llmConfig = llmConfigStore.current(),
            )
        }

        viewModelScope.launch {
            llmConfigStore.configFlow.collect { cfg ->
                _uiState.update { it.copy(llmConfig = cfg) }
            }
        }

        viewModelScope.launch {
            temPadServer.notifications.collect { message ->
                showPill(icon = "✨", text = message)
            }
        }

        viewModelScope.launch {
            temPadServer.pushPlayEvents.collect { event ->
                openPlayback(event.title, event.streamUrl)
            }
        }
    }

    fun openPlayback(title: String, streamUrl: String) {
        _uiState.update {
            it.copy(activePlayback = ActivePlaybackTarget(title = title, streamUrl = streamUrl))
        }
        _openPlayerSignal.tryEmit(Unit)
    }

    fun testLlmConnection() {
        val cfg = llmConfigStore.current()
        if (!cfg.isConfigured) {
            showPill(icon = "⚠", text = "请先用手机扫码 TemPad 填入 API Key", isWarning = true)
            _uiState.update { it.copy(lastLlmCheckText = "未配置 API Key，请扫描左侧二维码用手机输入") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(checkingLlm = true, lastLlmCheckText = "正在向 ${cfg.fastModel} 发起时间线自检…") }
            val result = llmClient.testConnection(cfg)
            if (result.ok) {
                val msg = "连通成功 (${result.latencyMs}ms) · ${result.modelReply}"
                _uiState.update { it.copy(checkingLlm = false, lastLlmCheckText = msg) }
                showPill(icon = "✨", text = "神圣时间线已连通 (${result.latencyMs}ms)")
            } else {
                val msg = "连通失败 (${result.latencyMs}ms) · ${result.errorMessage}"
                _uiState.update { it.copy(checkingLlm = false, lastLlmCheckText = msg) }
                showPill(icon = "⚠", text = "模型连通失败：${result.errorMessage.take(36)}", isWarning = true)
            }
        }
    }

    fun probeDemoStream() {
        viewModelScope.launch {
            _uiState.update { it.copy(probingDemoStream = true) }
            showPill(icon = "🔍", text = "PlaybackProbe 正在实测 HLS 流与首个分片…")
            val res = playbackProbe.probeL1(DEMO_HLS_STREAM_URL)
            _uiState.update { it.copy(probingDemoStream = false) }
            if (res.playable) {
                showPill(icon = "✅", text = "演示流 L1 探针通过 · HLS 分片可达 (${res.ttffMs}ms)")
            } else {
                showPill(icon = "⚠", text = "演示流探针失败：${res.failureReason}", isWarning = true)
            }
        }
    }

    fun showPill(icon: String, text: String, isWarning: Boolean = false) {
        val id = System.currentTimeMillis()
        _uiState.update {
            it.copy(activeStatusPill = StatusPillMessage(id = id, icon = icon, text = text, isWarning = isWarning))
        }
        viewModelScope.launch {
            delay(4_000L)
            _uiState.update { state ->
                if (state.activeStatusPill?.id == id) state.copy(activeStatusPill = null) else state
            }
        }
    }

    companion object {
        const val DEMO_HLS_STREAM_TITLE = "TVA 演示流 · Big Buck Bunny (HLS)"
        const val DEMO_HLS_STREAM_URL = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
    }
}
