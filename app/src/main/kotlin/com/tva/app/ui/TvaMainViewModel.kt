package com.tva.app.ui

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tva.companion.tempad.QrCodeGenerator
import com.tva.companion.tempad.TemPadServer
import com.tva.core.database.LlmConfigStore
import com.tva.core.model.AdSkipInterval
import com.tva.core.model.AgentEvent
import com.tva.core.model.CompanionQaAnswer
import com.tva.core.model.FuzzySearchResult
import com.tva.core.model.HealthReport
import com.tva.core.model.LiveChannel
import com.tva.core.model.LiveChannelEpg
import com.tva.core.model.LiveChannelGroup
import com.tva.core.model.LlmConfig
import com.tva.core.model.QuickJsSpiderRecord
import com.tva.core.model.RemoteSubtitleCandidate
import com.tva.core.model.SiteConfig
import com.tva.core.model.StatusPillMessage
import com.tva.core.model.SubtitleCue
import com.tva.core.model.TimelineSnapshot
import com.tva.core.model.VerifiedRecommendationResult
import com.tva.core.model.VodCategory
import com.tva.core.model.VodDetail
import com.tva.core.model.VodEpisode
import com.tva.core.model.VodItem
import com.tva.core.model.VodPlayGroup
import com.tva.core.model.WatchHistoryItem
import com.tva.engine.agent.AiMediaDiscoveryWorkflow
import com.tva.engine.agent.AutoSubtitleSearchEngine
import com.tva.engine.agent.DeepSeekAsrClient
import com.tva.engine.agent.LiveTvManager
import com.tva.engine.agent.OpenAiCompatibleClient
import com.tva.engine.agent.QuickJsSpiderSelfHealWorkflow
import com.tva.engine.agent.SacredTimelineManager
import com.tva.engine.agent.SearchSuggestClient
import com.tva.engine.agent.SourceDiscoveryWorkflow
import com.tva.engine.agent.SpoilerFreeCompanionWorkflow
import com.tva.engine.agent.SubtitleAiEngine
import com.tva.engine.playback.PlaybackProbe
import com.tva.engine.playback.SrtParser
import com.tva.engine.playback.TvaPlayerFactory
import com.tva.engine.tvbox.TvBoxSourceManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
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
    val isShortDrama: Boolean = false,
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
    val lastLlmCheckText: String = "尚未测试 AI 模型连接",
    val checkingLlm: Boolean = false,
    val probingDemoStream: Boolean = false,
    val activeStatusPill: StatusPillMessage? = null,
    // Sources & Health
    val activeSnapshot: TimelineSnapshot? = null,
    val snapshots: List<TimelineSnapshot> = emptyList(),
    val siteHealthReports: List<HealthReport> = emptyList(),
    val activeSites: List<SiteConfig> = emptyList(),
    val auditingTimeline: Boolean = false,
    val autoFindingSources: Boolean = false,
    val aiDiscoveringSources: Boolean = false,
    val discoveryProgressText: String = "",
    // Home Browsing & M2 Verified Scene Recs
    val selectedSiteKey: String = "",
    val categories: List<VodCategory> = emptyList(),
    val selectedCategoryId: String = "all",
    val homeItems: List<VodItem> = emptyList(),
    val loadingHome: Boolean = false,
    val homeError: String? = null,
    val watchHistory: List<WatchHistoryItem> = emptyList(),
    val loadingSceneRecs: Boolean = false,
    val activeSceneRecs: VerifiedRecommendationResult? = null,
    // Search & M2 AI Fuzzy Search & v1.2 Voice/Initials
    val searchQuery: String = "",
    val searchResults: List<VodItem> = emptyList(),
    val searching: Boolean = false,
    val fuzzyResult: FuzzySearchResult? = null,
    val searchSuggestions: List<String> = emptyList(),
    val hotSearchKeywords: List<String> = SearchSuggestClient.FALLBACK_HOT_WORDS,
    val transcribingVoice: Boolean = false,
    val voiceStatusText: String = "",
    val searchShortDramaOnly: Boolean = false,
    // Short Drama Hub (v1.2)
    val shortDramaItems: List<VodItem> = emptyList(),
    val loadingShortDramas: Boolean = false,
    val shortDramaPage: Int = 1,
    val shortDramaSelectedTag: String = "全部热播",
    val shortDramaError: String? = null,
    val shortDramaSourceCount: Int = 0,
    val openingFromShortDrama: Boolean = false,
    // Detail
    val currentDetail: VodDetail? = null,
    val loadingDetail: Boolean = false,
    val detailError: String? = null,
    // Playback + M2 Companion Drawer + AI Subtitles + Ad Skip
    val activePlayback: ActivePlaybackSession? = null,
    val companionDrawerOpen: Boolean = false,
    val companionAsking: Boolean = false,
    val companionAnswer: CompanionQaAnswer? = null,
    val loadedSubtitles: List<SubtitleCue> = emptyList(),
    val subtitleDisplayEnabled: Boolean = false,
    val subtitleOffsetMs: Long = 0L,
    val subtitleCandidates: List<RemoteSubtitleCandidate> = emptyList(),
    val activeSubtitleIndex: Int = -1,
    val searchingSubtitles: Boolean = false,
    val subtitleSourceLabel: String = "",
    val bilingualSubtitleEnabled: Boolean = true,
    val translatingSubtitles: Boolean = false,
    val subtitleTranslationProgress: String = "",
    val adSkipEnabled: Boolean = true,
    val adSkipIntervals: List<AdSkipInterval> = emptyList(),
    // M3: IPTV Live TV & EPG
    val liveSourceLabel: String = "",
    val liveEpgUrl: String = "",
    val liveChannels: List<LiveChannel> = emptyList(),
    val liveGroups: List<LiveChannelGroup> = emptyList(),
    val currentLiveChannelIndex: Int = 0,
    val currentLiveLineIndex: Int = 0,
    val currentLiveEpg: LiveChannelEpg? = null,
    val loadingLive: Boolean = false,
    val cleaningLive: Boolean = false,
    val liveStatusMessage: String = "",
    // M3: QuickJS Spiders
    val quickJsSpiders: List<QuickJsSpiderRecord> = emptyList(),
)

@HiltViewModel
class TvaMainViewModel @Inject constructor(
    private val temPadServer: TemPadServer,
    private val llmConfigStore: LlmConfigStore,
    private val llmClient: OpenAiCompatibleClient,
    private val playbackProbe: PlaybackProbe,
    private val sourceManager: TvBoxSourceManager,
    private val timelineManager: SacredTimelineManager,
    private val discoveryWorkflow: SourceDiscoveryWorkflow,
    private val mediaDiscoveryWorkflow: AiMediaDiscoveryWorkflow,
    private val companionWorkflow: SpoilerFreeCompanionWorkflow,
    private val subtitleAiEngine: SubtitleAiEngine,
    private val autoSubtitleSearchEngine: AutoSubtitleSearchEngine,
    private val deepSeekAsrClient: DeepSeekAsrClient,
    private val searchSuggestClient: SearchSuggestClient,
    private val liveTvManager: LiveTvManager,
    private val spiderSelfHealWorkflow: QuickJsSpiderSelfHealWorkflow,
    val playerFactory: TvaPlayerFactory,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TvaUiState())
    val uiState: StateFlow<TvaUiState> = _uiState.asStateFlow()

    private val _navEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val navEvents: SharedFlow<String> = _navEvents.asSharedFlow()

    private var homeLoadJob: Job? = null
    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var discoveryJob: Job? = null
    private var sceneRecJob: Job? = null
    private var companionJob: Job? = null
    private var subtitleJob: Job? = null
    private var subtitleSearchJob: Job? = null
    private var suggestJob: Job? = null
    private var voiceJob: Job? = null
    private var shortDramaJob: Job? = null
    private var liveJob: Job? = null
    private var epgJob: Job? = null

    private val siteShortDramaCategoryCache = ConcurrentHashMap<String, List<VodCategory>>()

    @Volatile
    private var latestPlayerPositionMs: Long = 0L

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
            temPadServer.pushSearchEvents.collect { (query, fuzzy) ->
                _navEvents.tryEmit("search")
                if (fuzzy) performFuzzySearch(query) else performSearch(query)
            }
        }
        viewModelScope.launch {
            temPadServer.pushPlaylistEvents.collect { playlist ->
                _uiState.update { it.copy(activeSceneRecs = playlist) }
                _navEvents.tryEmit("home")
            }
        }
        viewModelScope.launch {
            temPadServer.pushCompanionQuestions.collect { question ->
                if (_uiState.value.activePlayback != null) {
                    setCompanionDrawerOpen(true)
                    askCompanionQuestion(question, latestPlayerPositionMs)
                } else {
                    showPill(icon = "⚠", text = "请先在电视上打开影片再使用防剧透伴看", isWarning = true)
                }
            }
        }
        viewModelScope.launch {
            temPadServer.pushSubtitleEvents.collect { ev ->
                loadExternalSubtitle(ev.urlOrSrt, ev.autoTranslate)
            }
        }
        viewModelScope.launch {
            liveTvManager.observeActivePlaylist().collect { playlist ->
                if (playlist != null) {
                    _uiState.update { state ->
                        val safeCh = state.currentLiveChannelIndex.coerceIn(0, (playlist.channels.size - 1).coerceAtLeast(0))
                        state.copy(
                            liveSourceLabel = playlist.label,
                            liveEpgUrl = playlist.epgUrl,
                            liveChannels = playlist.channels,
                            liveGroups = playlist.groups,
                            currentLiveChannelIndex = safeCh,
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            spiderSelfHealWorkflow.observeSpiders().collect { spiders ->
                _uiState.update { it.copy(quickJsSpiders = spiders) }
            }
        }
        viewModelScope.launch {
            val hot = searchSuggestClient.fetchHotKeywords()
            if (hot.isNotEmpty()) {
                _uiState.update { it.copy(hotSearchKeywords = hot) }
            }
        }
    }

    // --- v1.2: DeepSeek ASR Voice Search & Short Drama Hub ---

    fun setSearchShortDramaOnly(shortOnly: Boolean) {
        _uiState.update { it.copy(searchShortDramaOnly = shortOnly) }
    }

    fun transcribeVoiceWavAndSearch(wavBytes: ByteArray) {
        voiceJob?.cancel()
        voiceJob = viewModelScope.launch {
            _uiState.update { it.copy(transcribingVoice = true, voiceStatusText = "正在通过 DeepSeek 语音识别…") }
            val res = deepSeekAsrClient.transcribeWav(llmConfigStore.current(), wavBytes)
            res.fold(
                onSuccess = { text ->
                    _uiState.update {
                        it.copy(
                            transcribingVoice = false,
                            voiceStatusText = "识别到：「$text」",
                            searchQuery = text,
                        )
                    }
                    showPill(icon = "🎤", text = "语音识别：「$text」")
                    // Long natural-language sentence -> AI plot fuzzy search; short title -> direct search!
                    if (text.length >= 10 && !_uiState.value.searchShortDramaOnly) {
                        performFuzzySearch(text)
                    } else {
                        performSearch(text)
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "语音识别失败"
                    _uiState.update { it.copy(transcribingVoice = false, voiceStatusText = msg) }
                    showPill(icon = "⚠", text = msg.take(40), isWarning = true)
                },
            )
        }
    }

    fun loadShortDramas(tag: String = _uiState.value.shortDramaSelectedTag, appendNextPage: Boolean = false) {
        val sites = _uiState.value.activeSites
        if (sites.isEmpty()) {
            _uiState.update {
                it.copy(
                    loadingShortDramas = false,
                    shortDramaError = "当前还没有可用片源，请先到「片源管理」一键自动找片源",
                )
            }
            return
        }

        val targetPage = if (appendNextPage) _uiState.value.shortDramaPage + 1 else 1
        shortDramaJob?.cancel()
        shortDramaJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    loadingShortDramas = true,
                    shortDramaSelectedTag = tag,
                    shortDramaPage = targetPage,
                    shortDramaError = null,
                    shortDramaItems = if (appendNextPage) it.shortDramaItems else emptyList(),
                )
            }

            // 1. Discover which active sites expose native "短剧" categories (cached per site)
            val discoveredTargets = coroutineScope {
                sites.take(8).map { site ->
                    async(Dispatchers.IO) {
                        val cats = siteShortDramaCategoryCache[site.key] ?: run {
                            val home = withTimeoutOrNull(5_000L) { sourceManager.fetchHome(site).getOrNull() }
                            val found = home?.categories.orEmpty().filter { c ->
                                c.typeName.contains("短剧") || c.typeName.contains("爽剧") || c.typeName.contains("微剧")
                            }
                            siteShortDramaCategoryCache[site.key] = found
                            found
                        }
                        site to cats
                    }
                }.awaitAll().filter { it.second.isNotEmpty() }
            }

            _uiState.update { it.copy(shortDramaSourceCount = discoveredTargets.size) }

            val fetchedItems: List<VodItem> = when {
                tag == "全部热播" || tag == "AI短剧" -> {
                    coroutineScope {
                        discoveredTargets.take(5).map { (site, cats) ->
                            async(Dispatchers.IO) {
                                val chosenCat = if (tag == "AI短剧") {
                                    cats.firstOrNull { it.typeName.contains("ai", ignoreCase = true) }
                                } else {
                                    cats.firstOrNull { !it.typeName.contains("ai", ignoreCase = true) } ?: cats.firstOrNull()
                                } ?: return@async emptyList()
                                withTimeoutOrNull(6_000L) {
                                    sourceManager.fetchCategory(site, chosenCat.typeId, page = targetPage).getOrDefault(emptyList())
                                }.orEmpty()
                            }
                        }.awaitAll().flatten()
                    }
                }

                else -> {
                    // Topic keyword search prioritized across short-drama sites
                    val keyword = tag.replace("热播", "").trim()
                    val shortSites = discoveredTargets.map { it.first }.ifEmpty { sites }
                    val healthMap = _uiState.value.siteHealthReports.associateBy { it.siteKey }
                    sourceManager.searchAcrossSites(shortSites, keyword, healthMap)
                }
            }

            val rawCombined = if (appendNextPage) {
                _uiState.value.shortDramaItems + fetchedItems
            } else {
                fetchedItems
            }
            val seenTitles = HashSet<String>()
            val seenPosters = HashSet<String>()
            val combined = rawCombined.filter { item ->
                val normTitle = item.title
                    .substringBefore("（")
                    .substringBefore("(")
                    .substringBefore("[")
                    .substringBefore("【")
                    .replace(Regex("[\\s·:：_-]+"), "")
                    .lowercase()
                    .take(8)
                val normPoster = item.posterUrl.trim()
                val titleOk = normTitle.isBlank() || seenTitles.add(normTitle)
                val posterOk = normPoster.isBlank() || seenPosters.add(normPoster)
                titleOk && posterOk
            }

            _uiState.update {
                it.copy(
                    loadingShortDramas = false,
                    shortDramaItems = combined,
                    shortDramaError = if (combined.isEmpty()) {
                        if (discoveredTargets.isEmpty()) "当前片源中未发现独立短剧分类，可点「搜短剧」直接搜索" else "该标签下暂未找到短剧，换个标签试试"
                    } else {
                        null
                    },
                )
            }
        }
    }

    // --- M3: IPTV Live TV & EPG ---

    fun autoLoadLiveChannels() {
        if (_uiState.value.loadingLive) return
        liveJob?.cancel()
        liveJob = viewModelScope.launch {
            _uiState.update { it.copy(loadingLive = true, liveStatusMessage = "正在加载公开直播源…") }
            showPill(icon = "📺", text = "正在加载公开电视直播源…")
            val res = liveTvManager.autoLoadDefaultLiveSources { msg ->
                _uiState.update { it.copy(liveStatusMessage = msg) }
            }
            _uiState.update { it.copy(loadingLive = false) }
            res.fold(
                onSuccess = { summary ->
                    _uiState.update {
                        it.copy(
                            liveStatusMessage = "已加载 ${summary.uniqueChannels} 个频道（原 ${summary.totalRawEntries} 条自动合并多线路）",
                            currentLiveChannelIndex = 0,
                            currentLiveLineIndex = 0,
                        )
                    }
                    showPill(icon = "✅", text = "已加载 ${summary.uniqueChannels} 个直播频道！")
                    refreshCurrentLiveEpg()
                },
                onFailure = { err ->
                    val msg = err.message ?: "直播源加载失败"
                    _uiState.update { it.copy(liveStatusMessage = msg) }
                    showPill(icon = "⚠", text = msg.take(40), isWarning = true)
                },
            )
        }
    }

    fun cleanLiveChannels() {
        if (_uiState.value.cleaningLive) return
        liveJob?.cancel()
        liveJob = viewModelScope.launch {
            _uiState.update { it.copy(cleaningLive = true, liveStatusMessage = "正在并发测活并剔除死台…") }
            showPill(icon = "🩺", text = "正在并发检测直播线路并清理死台…")
            val res = liveTvManager.cleanActivePlaylist(
                llmConfig = llmConfigStore.current(),
                onProgress = { msg -> _uiState.update { it.copy(liveStatusMessage = msg) } },
            )
            _uiState.update { it.copy(cleaningLive = false) }
            res.fold(
                onSuccess = { summary ->
                    val msg = "清洗完成：保留 ${summary.reachableChannels} 个可播频道，清理 ${summary.prunedLines} 条失效线路"
                    _uiState.update { it.copy(liveStatusMessage = msg) }
                    showPill(icon = "✅", text = msg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "直播清洗失败"
                    _uiState.update { it.copy(liveStatusMessage = msg) }
                    showPill(icon = "⚠", text = msg.take(40), isWarning = true)
                },
            )
        }
    }

    fun selectLiveChannel(channelIndex: Int, lineIndex: Int = 0) {
        val channels = _uiState.value.liveChannels
        if (channels.isEmpty()) return
        val safeCh = channelIndex.coerceIn(0, channels.lastIndex)
        val lines = channels[safeCh].lines
        val safeLine = lineIndex.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        _uiState.update {
            it.copy(
                currentLiveChannelIndex = safeCh,
                currentLiveLineIndex = safeLine,
                currentLiveEpg = null,
            )
        }
        refreshCurrentLiveEpg()
    }

    fun refreshCurrentLiveEpg() {
        val state = _uiState.value
        val ch = state.liveChannels.getOrNull(state.currentLiveChannelIndex) ?: return
        epgJob?.cancel()
        epgJob = viewModelScope.launch {
            val epg = liveTvManager.fetchChannelEpg(ch, state.liveEpgUrl)
            _uiState.update { s ->
                val activeCh = s.liveChannels.getOrNull(s.currentLiveChannelIndex)
                if (activeCh?.id == ch.id) s.copy(currentLiveEpg = epg) else s
            }
        }
    }

    // --- F0: Source Auto-Discovery ---

    fun autoFindSourcesFromDefaults() {
        if (_uiState.value.autoFindingSources || _uiState.value.aiDiscoveringSources) return
        discoveryJob?.cancel()
        discoveryJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    autoFindingSources = true,
                    discoveryProgressText = "正在从内置公开片源库自动筛选并检测可播线路…",
                )
            }
            showPill(icon = "🔍", text = "正在自动找可用片源并测试播放，请稍候…")
            val result = timelineManager.autoFindFromBuiltInIndexes { progress ->
                _uiState.update { it.copy(discoveryProgressText = progress) }
            }
            _uiState.update { it.copy(autoFindingSources = false) }
            result.fold(
                onSuccess = { summary ->
                    _uiState.update {
                        it.copy(discoveryProgressText = "已自动找到 ${summary.healthySites} 个可用高清片源（屏蔽 ${summary.prunedSites} 个失效/广告源）")
                    }
                    showPill(icon = "✅", text = "找到 ${summary.healthySites} 个可用片源，已自动启用！")
                },
                onFailure = { err ->
                    val msg = err.message ?: "自动找源失败，请检查网络"
                    _uiState.update { it.copy(discoveryProgressText = msg) }
                    showPill(icon = "⚠", text = msg.take(40), isWarning = true)
                },
            )
        }
    }

    fun aiAutoDiscoverSources() {
        if (_uiState.value.aiDiscoveringSources || _uiState.value.autoFindingSources) return
        val cfg = llmConfigStore.current()
        if (!cfg.isConfigured) {
            showPill(icon = "⚠", text = "请先在「手机助手」填写 AI API Key，或直接使用「一键自动找片源」", isWarning = true)
            _navEvents.tryEmit("tempad")
            return
        }
        discoveryJob?.cancel()
        discoveryJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    aiDiscoveringSources = true,
                    discoveryProgressText = "AI 助手正在联网搜索最新片源仓库…",
                )
            }
            showPill(icon = "✨", text = "AI 助手正在全网搜索最新可用片源…")
            discoveryWorkflow.discoverAndHeal(
                config = cfg,
                userInstruction = "请先用 web_search 全网搜索最新可用的 TVBox 或 MoonTV 公开 JSON 片源，再用 web_fetch 提取链接并实测播放后保存启用。",
            ).collect { ev ->
                when (ev) {
                    is AgentEvent.Thinking -> _uiState.update { it.copy(discoveryProgressText = ev.summary) }
                    is AgentEvent.ToolStarted -> {
                        _uiState.update { it.copy(discoveryProgressText = "正在${ev.displayLabel}…") }
                        showPill(icon = "✨", text = "AI：正在${ev.displayLabel}…")
                    }
                    is AgentEvent.ToolFinished -> _uiState.update { it.copy(discoveryProgressText = "${ev.toolName} 完成") }
                    is AgentEvent.FinalAnswer -> {
                        _uiState.update { it.copy(aiDiscoveringSources = false, discoveryProgressText = ev.content) }
                        showPill(icon = "✅", text = "AI 自动找源完成，片源已更新！")
                    }
                    is AgentEvent.Failed -> {
                        _uiState.update { it.copy(aiDiscoveringSources = false, discoveryProgressText = "AI 找源失败：${ev.reason}") }
                        showPill(icon = "⚠", text = "AI 找源失败：${ev.reason.take(36)}", isWarning = true)
                    }
                }
            }
            _uiState.update { it.copy(aiDiscoveringSources = false) }
        }
    }

    // --- F1: Verified Scene Recommendations & Fuzzy Memory Search ---

    fun triggerSceneRecommendation(sceneLabel: String, instruction: String) {
        val cfg = llmConfigStore.current()
        if (!cfg.isConfigured) {
            showPill(icon = "⚠", text = "请先通过「手机助手」配置 AI 密钥以启用智能荐片", isWarning = true)
            _navEvents.tryEmit("tempad")
            return
        }
        val sites = _uiState.value.activeSites
        if (sites.isEmpty()) {
            showPill(icon = "⚠", text = "请先点击「一键自动找片源」获取可用片源", isWarning = true)
            return
        }
        sceneRecJob?.cancel()
        sceneRecJob = viewModelScope.launch {
            _uiState.update { it.copy(loadingSceneRecs = true) }
            showPill(icon = "✨", text = "AI 正在为「$sceneLabel」挑片并在当前片源里实测可播…")
            val healthMap = _uiState.value.siteHealthReports.associateBy { it.siteKey }
            val res = mediaDiscoveryWorkflow.recommendForScene(
                config = cfg,
                sceneLabel = sceneLabel,
                sceneInstruction = instruction,
                activeSites = sites,
                watchHistory = _uiState.value.watchHistory,
                healthMap = healthMap,
            )
            _uiState.update { it.copy(loadingSceneRecs = false) }
            res.fold(
                onSuccess = { rec ->
                    _uiState.update { it.copy(activeSceneRecs = rec) }
                    showPill(
                        icon = if (rec.items.isNotEmpty()) "🎬" else "⚠",
                        text = if (rec.items.isNotEmpty()) "已为你挑出 ${rec.items.size} 部当下可播好片！" else "这批推荐暂时未匹配到当前源，再换个场景试试",
                        isWarning = rec.items.isEmpty(),
                    )
                },
                onFailure = { err ->
                    showPill(icon = "⚠", text = err.message ?: "智能荐片失败", isWarning = true)
                },
            )
        }
    }

    fun clearSceneRecommendation() {
        _uiState.update { it.copy(activeSceneRecs = null) }
    }

    fun performFuzzySearch(description: String = _uiState.value.searchQuery) {
        val trimmed = description.trim()
        if (trimmed.isBlank()) return
        val cfg = llmConfigStore.current()
        if (!cfg.isConfigured) {
            showPill(icon = "⚠", text = "请先在「手机助手」配置 AI 密钥以使用凭剧情找片", isWarning = true)
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(searchQuery = trimmed, searching = true, fuzzyResult = null, searchResults = emptyList())
            }
            showPill(icon = "✨", text = "AI 正在根据剧情推理片名并匹配可播片源…")
            val healthMap = _uiState.value.siteHealthReports.associateBy { it.siteKey }
            val res = mediaDiscoveryWorkflow.fuzzySearch(
                config = cfg,
                description = trimmed,
                activeSites = _uiState.value.activeSites,
                healthMap = healthMap,
            )
            res.fold(
                onSuccess = { fuzzy ->
                    _uiState.update {
                        it.copy(
                            searching = false,
                            fuzzyResult = fuzzy,
                            searchResults = fuzzy.playableHits,
                        )
                    }
                    val names = fuzzy.inferredTitles.joinToString(" / ")
                    showPill(
                        icon = if (fuzzy.playableHits.isNotEmpty()) "✨" else "⚠",
                        text = if (fuzzy.playableHits.isNotEmpty()) "猜你想找《$names》· 已匹配 ${fuzzy.playableHits.size} 条片源" else "猜是《$names》，但当前源暂未搜到",
                        isWarning = fuzzy.playableHits.isEmpty(),
                    )
                },
                onFailure = { err ->
                    _uiState.update { it.copy(searching = false) }
                    showPill(icon = "⚠", text = err.message ?: "AI 找片失败", isWarning = true)
                },
            )
        }
    }

    // --- F2: Spoiler-Free Pause & Ask Companion ---

    fun setCompanionDrawerOpen(open: Boolean) {
        _uiState.update { it.copy(companionDrawerOpen = open) }
    }

    fun askCompanionQuestion(question: String, positionMs: Long) {
        val session = _uiState.value.activePlayback ?: return
        val cfg = llmConfigStore.current()
        if (!cfg.isConfigured) {
            showPill(icon = "⚠", text = "请先在「手机助手」填写 AI 密钥以使用防剧透伴看", isWarning = true)
            return
        }
        companionJob?.cancel()
        companionJob = viewModelScope.launch {
            _uiState.update { it.copy(companionAsking = true, companionDrawerOpen = true) }
            val res = companionWorkflow.ask(
                config = cfg,
                mediaTitle = session.title,
                episodeName = session.currentEpisode?.name.orEmpty(),
                positionMs = positionMs,
                loadedSubtitles = _uiState.value.loadedSubtitles,
                question = question,
            )
            _uiState.update { it.copy(companionAsking = false) }
            res.fold(
                onSuccess = { ans ->
                    _uiState.update { it.copy(companionAnswer = ans) }
                },
                onFailure = { err ->
                    showPill(icon = "⚠", text = err.message ?: "伴看问答失败", isWarning = true)
                },
            )
        }
    }

    // --- F4: Auto Subtitle Search, AI Bilingual Subtitles & Mid-Roll Ad Detection ---

    fun autoSearchSubtitlesForActivePlayback(
        showOverlayOnLoad: Boolean = false,
        autoTranslateAfter: Boolean = false,
    ) {
        val session = _uiState.value.activePlayback ?: return
        val title = session.title.trim()
        if (title.isBlank() || title.startsWith("演示视频")) return
        val epName = session.currentEpisode?.name.orEmpty()

        subtitleSearchJob?.cancel()
        subtitleSearchJob = viewModelScope.launch {
            _uiState.update { it.copy(searchingSubtitles = true) }
            if (showOverlayOnLoad) {
                showPill(icon = "🔍", text = "正在为《$title》自动检索公开字幕…")
            }

            val searchRes = autoSubtitleSearchEngine.searchSubtitles(
                rawTitle = title,
                episodeName = epName,
                llmConfig = llmConfigStore.current(),
            )

            searchRes.fold(
                onSuccess = { found ->
                    _uiState.update { it.copy(subtitleCandidates = found.candidates) }
                    // Try downloading top candidate (fall back to next candidate if first fails)
                    var loadedIdx = -1
                    var loadedCues: List<SubtitleCue> = emptyList()
                    for (idx in found.candidates.indices.take(3)) {
                        val cues = subtitleAiEngine.fetchSubtitleFromUrl(found.candidates[idx].url).getOrNull()
                        if (!cues.isNullOrEmpty()) {
                            loadedIdx = idx
                            loadedCues = cues
                            break
                        }
                    }

                    if (loadedIdx >= 0 && loadedCues.isNotEmpty()) {
                        val activeCand = found.candidates[loadedIdx]
                        _uiState.update { state ->
                            state.copy(
                                searchingSubtitles = false,
                                loadedSubtitles = loadedCues,
                                activeSubtitleIndex = loadedIdx,
                                subtitleSourceLabel = activeCand.langLabel,
                                subtitleOffsetMs = 0L,
                                subtitleDisplayEnabled = showOverlayOnLoad || state.subtitleDisplayEnabled,
                                adSkipIntervals = emptyList(),
                            )
                        }
                        launch { detectAdsForLoadedSubtitles(loadedCues) }
                        if (autoTranslateAfter) {
                            translateLoadedSubtitles(latestPlayerPositionMs)
                        } else if (showOverlayOnLoad) {
                            showPill(icon = "💬", text = "已挂载字幕：${activeCand.langLabel}（共 ${found.candidates.size} 份可切换）")
                        } else {
                            showPill(icon = "💬", text = "已后台备好 ${found.candidates.size} 份字幕（伴看/去广告就绪 · 菜单可开显示）")
                        }
                    } else {
                        _uiState.update { it.copy(searchingSubtitles = false) }
                        if (showOverlayOnLoad) {
                            showPill(icon = "⚠", text = "找到字幕索引但下载失败，可稍后重试或用手机推送", isWarning = true)
                        }
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(searchingSubtitles = false) }
                    if (showOverlayOnLoad) {
                        showPill(icon = "⚠", text = err.message ?: "暂未匹配到公开字幕", isWarning = true)
                    }
                },
            )
        }
    }

    fun toggleSubtitleDisplay() {
        val state = _uiState.value
        if (!state.subtitleDisplayEnabled) {
            if (state.loadedSubtitles.isNotEmpty()) {
                _uiState.update { it.copy(subtitleDisplayEnabled = true) }
                val label = state.subtitleSourceLabel.ifBlank { "外挂字幕" }
                showPill(icon = "💬", text = "已开启外挂字幕（$label）")
            } else {
                _uiState.update { it.copy(subtitleDisplayEnabled = true) }
                autoSearchSubtitlesForActivePlayback(showOverlayOnLoad = true)
            }
        } else {
            _uiState.update { it.copy(subtitleDisplayEnabled = false) }
            showPill(icon = "👁", text = "已隐藏外挂字幕（后台仍供 AI 伴看使用）")
        }
    }

    fun cycleNextSubtitleCandidate() {
        val state = _uiState.value
        val candidates = state.subtitleCandidates
        if (candidates.isEmpty()) {
            autoSearchSubtitlesForActivePlayback(showOverlayOnLoad = true)
            return
        }
        val nextIdx = (state.activeSubtitleIndex + 1) % candidates.size
        val nextCand = candidates[nextIdx]

        subtitleSearchJob?.cancel()
        subtitleSearchJob = viewModelScope.launch {
            _uiState.update { it.copy(searchingSubtitles = true) }
            showPill(icon = "🔄", text = "正在切换字幕：${nextCand.langLabel}…")
            val res = subtitleAiEngine.fetchSubtitleFromUrl(nextCand.url)
            res.fold(
                onSuccess = { cues ->
                    _uiState.update {
                        it.copy(
                            searchingSubtitles = false,
                            loadedSubtitles = cues,
                            activeSubtitleIndex = nextIdx,
                            subtitleSourceLabel = nextCand.langLabel,
                            subtitleDisplayEnabled = true,
                            subtitleOffsetMs = 0L,
                            adSkipIntervals = emptyList(),
                        )
                    }
                    launch { detectAdsForLoadedSubtitles(cues) }
                    showPill(icon = "💬", text = "已切换字幕：${nextCand.langLabel} (${nextIdx + 1}/${candidates.size})")
                },
                onFailure = {
                    _uiState.update { it.copy(searchingSubtitles = false, activeSubtitleIndex = nextIdx) }
                    showPill(icon = "⚠", text = "${nextCand.langLabel} 下载失败，再按一次切换下一份", isWarning = true)
                },
            )
        }
    }

    fun adjustSubtitleOffset(deltaMs: Long) {
        val next = (_uiState.value.subtitleOffsetMs + deltaMs).coerceIn(-30_000L, 30_000L)
        _uiState.update { it.copy(subtitleOffsetMs = next, subtitleDisplayEnabled = true) }
        val sec = next / 1000.0
        val sign = if (next > 0L) "+" else ""
        showPill(icon = "⏱", text = "字幕时间轴偏移：${sign}%.1f 秒".format(sec))
    }

    fun loadExternalSubtitle(urlOrSrt: String, autoTranslate: Boolean) {
        subtitleJob?.cancel()
        subtitleJob = viewModelScope.launch {
            val cuesResult = if (urlOrSrt.startsWith("http://", ignoreCase = true) ||
                urlOrSrt.startsWith("https://", ignoreCase = true)
            ) {
                subtitleAiEngine.fetchSubtitleFromUrl(urlOrSrt)
            } else {
                runCatching {
                    val parsed = SrtParser.parse(urlOrSrt)
                    require(parsed.isNotEmpty()) { "未解析到有效 SRT/VTT 字幕" }
                    parsed
                }
            }

            cuesResult.fold(
                onSuccess = { cues ->
                    _uiState.update {
                        it.copy(
                            loadedSubtitles = cues,
                            subtitleDisplayEnabled = true,
                            subtitleSourceLabel = "手机推送",
                            subtitleOffsetMs = 0L,
                            adSkipIntervals = emptyList(),
                        )
                    }
                    showPill(icon = "💬", text = "已挂载字幕（共 ${cues.size} 条台词）")
                    launch { detectAdsForLoadedSubtitles(cues) }
                    if (autoTranslate) {
                        translateLoadedSubtitles(latestPlayerPositionMs)
                    }
                },
                onFailure = { err ->
                    showPill(icon = "⚠", text = err.message ?: "字幕挂载失败", isWarning = true)
                },
            )
        }
    }

    fun translateLoadedSubtitles(currentPositionMs: Long) {
        val cues = _uiState.value.loadedSubtitles
        if (cues.isEmpty()) {
            autoSearchSubtitlesForActivePlayback(showOverlayOnLoad = true, autoTranslateAfter = true)
            return
        }
        val session = _uiState.value.activePlayback ?: return
        val cfg = llmConfigStore.current()
        subtitleJob?.cancel()
        subtitleJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    translatingSubtitles = true,
                    subtitleDisplayEnabled = true,
                    bilingualSubtitleEnabled = true,
                    subtitleTranslationProgress = "AI 双语精翻启动中…",
                )
            }
            showPill(icon = "✨", text = "AI 正在优先精翻当前进度附近的双语字幕…")
            val mediaKey = "${session.siteKey}:${session.vodId}:${session.currentEpisode?.name.orEmpty()}"
            val res = subtitleAiEngine.translateToBilingual(
                config = cfg,
                mediaKey = mediaKey,
                mediaTitle = session.title,
                sourceCues = cues,
                priorityPositionMs = currentPositionMs,
                onProgress = { done, total, updated ->
                    val pct = ((done * 100) / total.coerceAtLeast(1)).coerceIn(0, 100)
                    _uiState.update {
                        it.copy(
                            loadedSubtitles = updated,
                            subtitleTranslationProgress = "AI 双语精翻 $pct% ($done/$total)",
                        )
                    }
                },
            )
            _uiState.update { it.copy(translatingSubtitles = false) }
            res.fold(
                onSuccess = { translated ->
                    _uiState.update {
                        it.copy(
                            loadedSubtitles = translated,
                            subtitleTranslationProgress = "✨ AI 双语精翻已完成（已永久缓存）",
                        )
                    }
                    showPill(icon = "✅", text = "AI 双语精翻完成，下次观看零消耗秒开！")
                },
                onFailure = { err ->
                    _uiState.update { it.copy(subtitleTranslationProgress = "精翻失败：${err.message}") }
                    showPill(icon = "⚠", text = err.message ?: "AI 字幕精翻失败", isWarning = true)
                },
            )
        }
    }

    fun toggleBilingualSubtitles() {
        _uiState.update { it.copy(bilingualSubtitleEnabled = !it.bilingualSubtitleEnabled) }
    }

    fun toggleAdSkipEnabled() {
        val next = !_uiState.value.adSkipEnabled
        _uiState.update { it.copy(adSkipEnabled = next) }
        showPill(icon = "⏭", text = if (next) "已开启中插广告自动跳过" else "已关闭中插广告跳过")
    }

    private suspend fun detectAdsForLoadedSubtitles(cues: List<SubtitleCue>) {
        val intervals = subtitleAiEngine.detectMidRollAds(llmConfigStore.current(), cues)
        if (intervals.isNotEmpty()) {
            _uiState.update { it.copy(adSkipIntervals = intervals) }
            showPill(icon = "⏭", text = "AI 识别到 ${intervals.size} 段中插广告，播到时将自动跳过")
        }
    }

    // --- Browsing, Detail & Playback ---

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
                            homeError = "加载「${site.name}」失败：${ex.message ?: "网络异常"}",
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
                onSuccess = { items -> _uiState.update { it.copy(homeItems = items, loadingHome = false) } },
                onFailure = { ex ->
                    _uiState.update { it.copy(loadingHome = false, homeError = "分类加载失败：${ex.message ?: "网络异常"}") }
                },
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        suggestJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            _uiState.update { it.copy(searchSuggestions = emptyList()) }
            return
        }
        suggestJob = viewModelScope.launch {
            delay(180L)
            val suggestions = searchSuggestClient.fetchSuggestions(trimmed)
            if (_uiState.value.searchQuery.trim() == trimmed) {
                _uiState.update { it.copy(searchSuggestions = suggestions) }
            }
        }
    }

    fun performSearch(query: String = _uiState.value.searchQuery) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        val sites = _uiState.value.activeSites
        if (sites.isEmpty()) {
            showPill(icon = "⚠", text = "还没有片源，请先在首页点击「一键自动找片源」", isWarning = true)
            return
        }
        val shortOnly = _uiState.value.searchShortDramaOnly
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(searchQuery = trimmed, searching = true, fuzzyResult = null, searchResults = emptyList()) }
            val healthMap = _uiState.value.siteHealthReports.associateBy { it.siteKey }
            val rawResults = sourceManager.searchAcrossSites(sites, trimmed, healthMap)
            val results = if (shortOnly) {
                // Prioritize short-drama matches (remarks/title/genre hints), keeping all if filter yields 0
                val filtered = rawResults.filter { item ->
                    item.title.contains("短剧") ||
                        item.remarks.contains("全集") ||
                        item.remarks.contains("完结") ||
                        item.remarks.contains("短剧") ||
                        siteShortDramaCategoryCache[item.siteKey]?.isNotEmpty() == true
                }
                filtered.ifEmpty { rawResults }
            } else {
                rawResults
            }
            _uiState.update { it.copy(searching = false, searchResults = results) }
            showPill(
                icon = if (results.isNotEmpty()) "🔍" else "⚠",
                text = if (results.isNotEmpty()) "共找到 ${results.size} 条播放资源" else "暂时没找到「$trimmed」",
                isWarning = results.isEmpty(),
            )
        }
    }

    fun openVodDetail(siteKey: String, vodId: String, fromShortDrama: Boolean = false) {
        val site = _uiState.value.activeSites.firstOrNull { it.key == siteKey }
        if (site == null) {
            showPill(icon = "⚠", text = "该片源已不在当前列表中", isWarning = true)
            return
        }
        _uiState.update { it.copy(openingFromShortDrama = fromShortDrama) }
        _navEvents.tryEmit("detail")
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            _uiState.update { it.copy(currentDetail = null, loadingDetail = true, detailError = null) }
            val res = sourceManager.fetchDetail(site, vodId)
            res.fold(
                onSuccess = { detail -> _uiState.update { it.copy(currentDetail = detail, loadingDetail = false) } },
                onFailure = { ex ->
                    _uiState.update { it.copy(loadingDetail = false, detailError = "获取详情失败：${ex.message ?: "网络异常"}") }
                },
            )
        }
    }

    fun startVodPlayback(detail: VodDetail, groupIndex: Int, episodeIndex: Int) {
        val saved = _uiState.value.watchHistory.firstOrNull {
            it.siteKey == detail.siteKey && it.vodId == detail.id
        }
        val group = detail.playGroups.getOrNull(groupIndex)
        val epName = group?.episodes?.getOrNull(episodeIndex)?.name.orEmpty()
        val resumeMs = if (saved != null && saved.episodeName == epName) saved.positionMs else 0L
        val isShortDrama = _uiState.value.openingFromShortDrama ||
            detail.genre.contains("短剧") ||
            detail.remarks.contains("短剧") ||
            (group?.episodes?.size ?: 0) >= 35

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
                    isShortDrama = isShortDrama,
                ),
                companionDrawerOpen = false,
                companionAnswer = null,
                loadedSubtitles = emptyList(),
                subtitleDisplayEnabled = false,
                subtitleOffsetMs = 0L,
                subtitleCandidates = emptyList(),
                activeSubtitleIndex = -1,
                subtitleSourceLabel = "",
                adSkipIntervals = emptyList(),
                subtitleTranslationProgress = "",
            )
        }
        _navEvents.tryEmit("player")
        // Silently fetch & mount best public subtitle in background (display stays OFF to avoid doubling hardcoded subs)
        autoSearchSubtitlesForActivePlayback(showOverlayOnLoad = false)
    }

    fun openDirectStreamPlayback(title: String, streamUrl: String) {
        _uiState.update {
            it.copy(
                activePlayback = ActivePlaybackSession(
                    title = title,
                    playGroups = listOf(
                        VodPlayGroup(
                            flag = "直接播放",
                            episodes = listOf(VodEpisode(name = "正片", url = streamUrl)),
                        ),
                    ),
                ),
                companionDrawerOpen = false,
                companionAnswer = null,
                loadedSubtitles = emptyList(),
                subtitleDisplayEnabled = false,
                subtitleOffsetMs = 0L,
                subtitleCandidates = emptyList(),
                activeSubtitleIndex = -1,
                subtitleSourceLabel = "",
                adSkipIntervals = emptyList(),
                subtitleTranslationProgress = "",
            )
        }
        _navEvents.tryEmit("player")
        autoSearchSubtitlesForActivePlayback(showOverlayOnLoad = false)
    }

    fun switchPlaybackEpisode(groupIndex: Int, episodeIndex: Int, keepPositionMs: Long = 0L) {
        val prevEpisodeIdx = _uiState.value.activePlayback?.episodeIndex ?: -1
        var episodeChanged = false
        _uiState.update { state ->
            val current = state.activePlayback ?: return@update state
            val safeGroup = groupIndex.coerceIn(0, (current.playGroups.size - 1).coerceAtLeast(0))
            val episodes = current.playGroups.getOrNull(safeGroup)?.episodes.orEmpty()
            if (episodes.isEmpty()) return@update state
            val safeEp = episodeIndex.coerceIn(0, episodes.lastIndex)
            episodeChanged = safeEp != prevEpisodeIdx
            state.copy(
                activePlayback = current.copy(
                    groupIndex = safeGroup,
                    episodeIndex = safeEp,
                    resumePositionMs = keepPositionMs,
                ),
                loadedSubtitles = if (episodeChanged) emptyList() else state.loadedSubtitles,
                subtitleCandidates = if (episodeChanged) emptyList() else state.subtitleCandidates,
                activeSubtitleIndex = if (episodeChanged) -1 else state.activeSubtitleIndex,
                subtitleSourceLabel = if (episodeChanged) "" else state.subtitleSourceLabel,
                subtitleOffsetMs = if (episodeChanged) 0L else state.subtitleOffsetMs,
                adSkipIntervals = if (episodeChanged) emptyList() else state.adSkipIntervals,
            )
        }
        if (episodeChanged) {
            autoSearchSubtitlesForActivePlayback(showOverlayOnLoad = _uiState.value.subtitleDisplayEnabled)
        }
    }

    fun reportPlaybackPosition(positionMs: Long) {
        latestPlayerPositionMs = positionMs
    }

    fun saveWatchProgress(positionMs: Long, durationMs: Long) {
        latestPlayerPositionMs = positionMs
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

    fun clearWatchHistory() {
        viewModelScope.launch {
            timelineManager.clearWatchHistory()
            showPill(icon = "🗑", text = "已清空全部观看历史")
        }
    }

    fun reAuditActiveTimeline() {
        viewModelScope.launch {
            _uiState.update { it.copy(auditingTimeline = true) }
            showPill(icon = "🩺", text = "正在逐一检测当前片源是否可正常播放…")
            val res = timelineManager.reAuditActiveTimeline()
            _uiState.update { it.copy(auditingTimeline = false) }
            res.fold(
                onSuccess = { summary ->
                    showPill(
                        icon = "✅",
                        text = "检测完成：${summary.healthySites} 个可用，屏蔽 ${summary.prunedSites} 个失效源",
                    )
                },
                onFailure = { err ->
                    showPill(icon = "⚠", text = err.message ?: "检测失败", isWarning = true)
                },
            )
        }
    }

    fun rollbackTimeline(versionId: Long) {
        viewModelScope.launch {
            val res = timelineManager.rollbackTo(versionId)
            res.fold(
                onSuccess = { snap -> showPill(icon = "↩", text = "已恢复历史片源版本 #${snap.versionId}") },
                onFailure = { err -> showPill(icon = "⚠", text = err.message ?: "恢复失败", isWarning = true) },
            )
        }
    }

    fun testLlmConnection() {
        val cfg = llmConfigStore.current()
        if (!cfg.isConfigured) {
            showPill(icon = "⚠", text = "请先用手机扫码填写 AI API Key", isWarning = true)
            _uiState.update { it.copy(lastLlmCheckText = "尚未填写 API Key，请用手机扫左侧二维码配置") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(checkingLlm = true, lastLlmCheckText = "正在测试连接 ${cfg.fastModel}…") }
            val result = llmClient.testConnection(cfg)
            if (result.ok) {
                val msg = "连接成功 (${result.latencyMs}ms) · ${result.modelReply}"
                _uiState.update { it.copy(checkingLlm = false, lastLlmCheckText = msg) }
                showPill(icon = "✅", text = "AI 模型连接正常 (${result.latencyMs}ms)")
            } else {
                val msg = "连接失败 (${result.latencyMs}ms) · ${result.errorMessage}"
                _uiState.update { it.copy(checkingLlm = false, lastLlmCheckText = msg) }
                showPill(icon = "⚠", text = "模型连接失败：${result.errorMessage.take(36)}", isWarning = true)
            }
        }
    }

    fun showPill(icon: String, text: String, isWarning: Boolean = false) {
        val id = System.currentTimeMillis()
        _uiState.update {
            it.copy(activeStatusPill = StatusPillMessage(id = id, icon = icon, text = text, isWarning = isWarning))
        }
        viewModelScope.launch {
            delay(4_500L)
            _uiState.update { state ->
                if (state.activeStatusPill?.id == id) state.copy(activeStatusPill = null) else state
            }
        }
    }

    companion object {
        const val DEMO_HLS_STREAM_TITLE = "演示视频 · Big Buck Bunny"
        const val DEMO_HLS_STREAM_URL = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
    }
}
