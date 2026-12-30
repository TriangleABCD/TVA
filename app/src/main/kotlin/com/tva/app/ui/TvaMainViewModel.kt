package com.tva.app.ui

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tva.companion.tempad.QrCodeGenerator
import com.tva.companion.tempad.TemPadServer
import com.tva.core.database.LlmConfigStore
import com.tva.core.model.HealthReport
import com.tva.core.model.LlmConfig
import com.tva.core.model.SiteConfig
import com.tva.core.model.StatusPillMessage
import com.tva.core.model.TimelineSnapshot
import com.tva.core.model.VodCategory
import com.tva.core.model.VodDetail
import com.tva.core.model.VodEpisode
import com.tva.core.model.VodItem
import com.tva.core.model.VodPlayGroup
import com.tva.core.model.WatchHistoryItem
import com.tva.engine.agent.OpenAiCompatibleClient
import com.tva.engine.agent.SacredTimelineManager
import com.tva.engine.playback.PlaybackProbe
import com.tva.engine.playback.TvaPlayerFactory
import com.tva.engine.tvbox.TvBoxSourceManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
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

data class ActivePlaybackSession(
    val siteKey: String = "",
    val vodId: String = "",
    val title: String,
    val posterUrl: String = "",
    val playGroups: List<VodPlayGroup>,
    val groupIndex: Int = 0,
    val episodeIndex: Int = 0,
    val resumePositionMs: Long = 0L,
) {
    val currentGroup: VodPlayGroup?
        get() = playGroups.getOrNull(groupIndex)

    val currentEpisode: VodEpisode?
        get() = currentGroup?.episodes?.getOrNull(episodeIndex)
}

data class TvaUiState(
    val temPadUrl: String = "",
    val temPadQrBitmap: Bitmap? = null,
    val llmConfig: LlmConfig = LlmConfig(),
    val lastLlmCheckText: String = "尚未执行时间线模型自检",
    val checkingLlm: Boolean = false,
    val probingDemoStream: Boolean = false,
    val activeStatusPill: StatusPillMessage? = null,
    // Sacred Timeline & Health
    val activeSnapshot: TimelineSnapshot? = null,
    val snapshots: List<TimelineSnapshot> = emptyList(),
    val siteHealthReports: List<HealthReport> = emptyList(),
    val activeSites: List<SiteConfig> = emptyList(),
    val auditingTimeline: Boolean = false,
    // Home Browsing
    val selectedSiteKey: String = "",
    val categories: List<VodCategory> = emptyList(),
    val selectedCategoryId: String = "all",
    val homeItems: List<VodItem> = emptyList(),
    val loadingHome: Boolean = false,
    val homeError: String? = null,
    val watchHistory: List<WatchHistoryItem> = emptyList(),
    // Search
    val searchQuery: String = "",
    val searchResults: List<VodItem> = emptyList(),
    val searching: Boolean = false,
    // Detail
    val currentDetail: VodDetail? = null,
    val loadingDetail: Boolean = false,
    val detailError: String? = null,
    // Playback
    val activePlayback: ActivePlaybackSession? = null,
)

@HiltViewModel
class TvaMainViewModel @Inject constructor(
    private val temPadServer: TemPadServer,
    private val llmConfigStore: LlmConfigStore,
    private val llmClient: OpenAiCompatibleClient,
    private val playbackProbe: PlaybackProbe,
    private val sourceManager: TvBoxSourceManager,
    private val timelineManager: SacredTimelineManager,
    val playerFactory: TvaPlayerFactory,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TvaUiState())
    val uiState: StateFlow<TvaUiState> = _uiState.asStateFlow()

    private val _navEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val navEvents: SharedFlow<String> = _navEvents.asSharedFlow()

    private var homeLoadJob: Job? = null
    private var searchJob: Job? = null
    private var detailJob: Job? = null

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
            timelineManager.observeActiveSnapshot().collect { snap ->
                _uiState.update { it.copy(activeSnapshot = snap) }
            }
        }

        viewModelScope.launch {
            timelineManager.observeSnapshots().collect { snaps ->
                _uiState.update { it.copy(snapshots = snaps) }
            }
        }

        viewModelScope.launch {
            timelineManager.observeSiteHealth().collect { reports ->
                _uiState.update { it.copy(siteHealthReports = reports) }
            }
        }

        viewModelScope.launch {
            timelineManager.observeWatchHistory().collect { history ->
                _uiState.update { it.copy(watchHistory = history) }
            }
        }

        viewModelScope.launch {
            timelineManager.observeActiveSites().collect { sites ->
                val currentKey = _uiState.value.selectedSiteKey
                val nextSite = sites.firstOrNull { it.key == currentKey } ?: sites.firstOrNull()
                _uiState.update { it.copy(activeSites = sites) }
                if (nextSite != null && (nextSite.key != currentKey || _uiState.value.homeItems.isEmpty())) {
                    selectSite(nextSite.key)
                } else if (nextSite == null) {
                    _uiState.update {
                        it.copy(selectedSiteKey = "", categories = emptyList(), homeItems = emptyList(), homeError = null)
                    }
                }
            }
        }

        viewModelScope.launch {
            temPadServer.notifications.collect { message ->
                showPill(icon = "✨", text = message)
            }
        }

        viewModelScope.launch {
            temPadServer.pushPlayEvents.collect { event ->
                openDirectStreamPlayback(event.title, event.streamUrl)
            }
        }

        viewModelScope.launch {
            temPadServer.pushSearchEvents.collect { query ->
                _navEvents.tryEmit("search")
                performSearch(query)
            }
        }
    }

    fun selectSite(siteKey: String) {
        val site = _uiState.value.activeSites.firstOrNull { it.key == siteKey } ?: return
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    selectedSiteKey = site.key,
                    selectedCategoryId = "all",
                    loadingHome = true,
                    homeError = null,
                )
            }
            val result = sourceManager.fetchHome(site)
            result.fold(
                onSuccess = { home ->
                    _uiState.update {
                        it.copy(
                            categories = listOf(VodCategory("all", "最新精选")) + home.categories,
                            homeItems = home.items,
                            loadingHome = false,
                            homeError = null,
                        )
                    }
                },
                onFailure = { ex ->
                    _uiState.update {
                        it.copy(
                            loadingHome = false,
                            homeItems = emptyList(),
                            homeError = "加载站点「${site.name}」失败：${ex.message ?: "网络异常"}",
                        )
                    }
                },
            )
        }
    }

    fun selectCategory(typeId: String) {
        val site = _uiState.value.activeSites.firstOrNull { it.key == _uiState.value.selectedSiteKey } ?: return
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            _uiState.update { it.copy(selectedCategoryId = typeId, loadingHome = true, homeError = null) }
            val result = sourceManager.fetchCategory(site, typeId, page = 1)
            result.fold(
                onSuccess = { items ->
                    _uiState.update { it.copy(homeItems = items, loadingHome = false) }
                },
                onFailure = { ex ->
                    _uiState.update {
                        it.copy(loadingHome = false, homeError = "分类加载失败：${ex.message ?: "网络异常"}")
                    }
                },
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun performSearch(query: String = _uiState.value.searchQuery) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        val sites = _uiState.value.activeSites
        if (sites.isEmpty()) {
            showPill(icon = "⚠", text = "请先在「时间线」或手机 TemPad 导入影视源", isWarning = true)
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(searchQuery = trimmed, searching = true, searchResults = emptyList()) }
            val healthMap = _uiState.value.siteHealthReports.associateBy { it.siteKey }
            val results = sourceManager.searchAcrossSites(sites, trimmed, healthMap)
            _uiState.update { it.copy(searching = false, searchResults = results) }
            showPill(
                icon = if (results.isNotEmpty()) "🔍" else "⚠",
                text = if (results.isNotEmpty()) "聚合找到 ${results.size} 条结果" else "未在当前活跃源中找到「$trimmed」",
                isWarning = results.isEmpty(),
            )
        }
    }

    fun openVodDetail(siteKey: String, vodId: String) {
        val site = _uiState.value.activeSites.firstOrNull { it.key == siteKey }
        if (site == null) {
            showPill(icon = "⚠", text = "该站点不在当前时间线中", isWarning = true)
            return
        }
        _navEvents.tryEmit("detail")
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            _uiState.update { it.copy(currentDetail = null, loadingDetail = true, detailError = null) }
            val res = sourceManager.fetchDetail(site, vodId)
            res.fold(
                onSuccess = { detail ->
                    _uiState.update { it.copy(currentDetail = detail, loadingDetail = false) }
                },
                onFailure = { ex ->
                    _uiState.update {
                        it.copy(loadingDetail = false, detailError = "获取详情失败：${ex.message ?: "网络异常"}")
                    }
                },
            )
        }
    }

    fun startVodPlayback(detail: VodDetail, groupIndex: Int, episodeIndex: Int) {
        val saved = _uiState.value.watchHistory.firstOrNull {
            it.siteKey == detail.siteKey && it.vodId == detail.id
        }
        val epName = detail.playGroups.getOrNull(groupIndex)?.episodes?.getOrNull(episodeIndex)?.name.orEmpty()
        val resumeMs = if (saved != null && saved.episodeName == epName) saved.positionMs else 0L

        _uiState.update {
            it.copy(
                activePlayback = ActivePlaybackSession(
                    siteKey = detail.siteKey,
                    vodId = detail.id,
                    title = detail.title,
                    posterUrl = detail.posterUrl,
                    playGroups = detail.playGroups,
                    groupIndex = groupIndex.coerceIn(0, (detail.playGroups.size - 1).coerceAtLeast(0)),
                    episodeIndex = episodeIndex.coerceAtLeast(0),
                    resumePositionMs = resumeMs,
                ),
            )
        }
        _navEvents.tryEmit("player")
    }

    fun openDirectStreamPlayback(title: String, streamUrl: String) {
        _uiState.update {
            it.copy(
                activePlayback = ActivePlaybackSession(
                    title = title,
                    playGroups = listOf(
                        VodPlayGroup(
                            flag = "直链播放",
                            episodes = listOf(VodEpisode(name = "正片", url = streamUrl)),
                        ),
                    ),
                ),
            )
        }
        _navEvents.tryEmit("player")
    }

    fun switchPlaybackEpisode(groupIndex: Int, episodeIndex: Int, keepPositionMs: Long = 0L) {
        _uiState.update { state ->
            val current = state.activePlayback ?: return@update state
            val safeGroup = groupIndex.coerceIn(0, (current.playGroups.size - 1).coerceAtLeast(0))
            val episodes = current.playGroups.getOrNull(safeGroup)?.episodes.orEmpty()
            if (episodes.isEmpty()) return@update state
            val safeEp = episodeIndex.coerceIn(0, episodes.lastIndex)
            state.copy(
                activePlayback = current.copy(
                    groupIndex = safeGroup,
                    episodeIndex = safeEp,
                    resumePositionMs = keepPositionMs,
                ),
            )
        }
    }

    fun saveWatchProgress(positionMs: Long, durationMs: Long) {
        val session = _uiState.value.activePlayback ?: return
        if (session.siteKey.isBlank() || session.vodId.isBlank()) return
        viewModelScope.launch {
            timelineManager.recordWatchProgress(
                siteKey = session.siteKey,
                vodId = session.vodId,
                title = session.title,
                posterUrl = session.posterUrl,
                episodeName = session.currentEpisode?.name.orEmpty(),
                positionMs = positionMs,
                durationMs = durationMs,
            )
        }
    }

    fun reAuditActiveTimeline() {
        viewModelScope.launch {
            _uiState.update { it.copy(auditingTimeline = true) }
            showPill(icon = "🔍", text = "正在对全部活跃站点执行真实起播探针体检…")
            val res = timelineManager.reAuditActiveTimeline()
            _uiState.update { it.copy(auditingTimeline = false) }
            res.fold(
                onSuccess = { summary ->
                    showPill(
                        icon = "✅",
                        text = "体检完成：${summary.healthySites}/${summary.totalSites} 健康，已剪枝 ${summary.prunedSites} 站",
                    )
                },
                onFailure = { err ->
                    showPill(icon = "⚠", text = err.message ?: "体检失败", isWarning = true)
                },
            )
        }
    }

    fun rollbackTimeline(versionId: Long) {
        viewModelScope.launch {
            val res = timelineManager.rollbackTo(versionId)
            res.fold(
                onSuccess = { snap ->
                    showPill(icon = "↩", text = "已回滚至快照 #${snap.versionId} (${snap.label})")
                },
                onFailure = { err ->
                    showPill(icon = "⚠", text = err.message ?: "回滚失败", isWarning = true)
                },
            )
        }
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
