package com.tva.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.tva.app.ui.ActivePlaybackSession
import com.tva.app.ui.TvaMainViewModel
import com.tva.app.ui.screens.DetailScreen
import com.tva.app.ui.screens.HomeScreen
import com.tva.app.ui.screens.LiveTvScreen
import com.tva.app.ui.screens.PlayerScreen
import com.tva.app.ui.screens.SearchScreen
import com.tva.app.ui.screens.ShortDramaScreen
import com.tva.app.ui.screens.TemPadSettingsScreen
import com.tva.app.ui.screens.TimelineHealthScreen
import com.tva.app.ui.screens.WatchHistoryScreen
import com.tva.core.designsystem.components.TvaStatusPill
import com.tva.core.designsystem.theme.TvaTheme
import com.tva.core.model.VodEpisode
import com.tva.core.model.VodPlayGroup
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvaTheme {
                val navController = rememberNavController()
                val viewModel: TvaMainViewModel = hiltViewModel()
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(Unit) {
                    viewModel.navEvents.collect { route ->
                        navController.navigate(route) {
                            launchSingleTop = true
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = "home",
                    ) {
                        composable("home") {
                            HomeScreen(
                                uiState = uiState,
                                onAutoFindSources = { viewModel.autoFindSourcesFromDefaults() },
                                onAiDiscoverSources = { viewModel.aiAutoDiscoverSources() },
                                onSceneRecommend = { label, prompt -> viewModel.triggerSceneRecommendation(label, prompt) },
                                onClearSceneRecs = { viewModel.clearSceneRecommendation() },
                                onSelectSite = { viewModel.selectSite(it) },
                                onSelectCategory = { viewModel.selectCategory(it) },
                                onOpenVodDetail = { siteKey, vodId -> viewModel.openVodDetail(siteKey, vodId) },
                                onOpenLiveTv = { navController.navigate("live") },
                                onOpenShortDrama = { navController.navigate("short_drama") },
                                onOpenSearch = {
                                    viewModel.setSearchShortDramaOnly(false)
                                    navController.navigate("search")
                                },
                                onOpenHistory = { navController.navigate("history") },
                                onOpenTimelineHealth = { navController.navigate("timeline") },
                                onOpenTemPadSettings = { navController.navigate("tempad") },
                                onPlayDemo = { title, url -> viewModel.openDirectStreamPlayback(title, url) },
                                onShowPill = { icon, text -> viewModel.showPill(icon, text) },
                                onExitApp = { finish() },
                            )
                        }
                        composable("history") {
                            WatchHistoryScreen(
                                uiState = uiState,
                                onOpenVodDetail = { siteKey, vodId -> viewModel.openVodDetail(siteKey, vodId) },
                                onClearHistory = { viewModel.clearWatchHistory() },
                            )
                        }
                        composable("live") {
                            LiveTvScreen(
                                uiState = uiState,
                                playerFactory = viewModel.playerFactory,
                                onAutoLoadLive = { viewModel.autoLoadLiveChannels() },
                                onCleanLiveChannels = { viewModel.cleanLiveChannels() },
                                onSelectChannel = { chIdx, lineIdx -> viewModel.selectLiveChannel(chIdx, lineIdx) },
                                onRefreshEpg = { viewModel.refreshCurrentLiveEpg() },
                                onShowPill = { icon, text -> viewModel.showPill(icon, text) },
                            )
                        }
                        composable("short_drama") {
                            ShortDramaScreen(
                                uiState = uiState,
                                onLoadTag = { tag -> viewModel.loadShortDramas(tag, appendNextPage = false) },
                                onLoadMore = { viewModel.loadShortDramas(uiState.shortDramaSelectedTag, appendNextPage = true) },
                                onOpenShortDramaSearch = {
                                    viewModel.setSearchShortDramaOnly(true)
                                    navController.navigate("search")
                                },
                                onOpenDetail = { siteKey, vodId ->
                                    viewModel.openVodDetail(siteKey, vodId, fromShortDrama = true)
                                },
                            )
                        }
                        composable("search") {
                            SearchScreen(
                                uiState = uiState,
                                onQueryChange = { viewModel.updateSearchQuery(it) },
                                onSearch = { viewModel.performSearch(it) },
                                onFuzzySearch = { viewModel.performFuzzySearch(it) },
                                onToggleShortDramaOnly = { viewModel.setSearchShortDramaOnly(it) },
                                onVoiceWavCaptured = { wav -> viewModel.transcribeVoiceWavAndSearch(wav) },
                                onVoiceError = { msg -> viewModel.showPill("🎤", msg, isWarning = true) },
                                onOpenDetail = { siteKey, vodId ->
                                    viewModel.openVodDetail(siteKey, vodId, fromShortDrama = uiState.searchShortDramaOnly)
                                },
                            )
                        }
                        composable("detail") {
                            DetailScreen(
                                uiState = uiState,
                                onPlayEpisode = { detail, gIdx, epIdx ->
                                    viewModel.startVodPlayback(detail, gIdx, epIdx)
                                },
                            )
                        }
                        composable("timeline") {
                            TimelineHealthScreen(
                                uiState = uiState,
                                onAutoFindSources = { viewModel.autoFindSourcesFromDefaults() },
                                onAiDiscoverSources = { viewModel.aiAutoDiscoverSources() },
                                onReAudit = { viewModel.reAuditActiveTimeline() },
                                onRollback = { viewModel.rollbackTimeline(it) },
                                onOpenTemPad = { navController.navigate("tempad") },
                            )
                        }
                        composable("tempad") {
                            TemPadSettingsScreen(
                                uiState = uiState,
                                onTestLlm = { viewModel.testLlmConnection() },
                            )
                        }
                        composable("player") {
                            val session = uiState.activePlayback ?: ActivePlaybackSession(
                                title = TvaMainViewModel.DEMO_HLS_STREAM_TITLE,
                                playGroups = listOf(
                                    VodPlayGroup(
                                        flag = "演示视频",
                                        episodes = listOf(VodEpisode("正片", TvaMainViewModel.DEMO_HLS_STREAM_URL)),
                                    ),
                                ),
                            )
                            PlayerScreen(
                                uiState = uiState,
                                session = session,
                                playerFactory = viewModel.playerFactory,
                                onSwitchEpisode = { gIdx, epIdx, keepPos ->
                                    viewModel.switchPlaybackEpisode(gIdx, epIdx, keepPos)
                                },
                                onReportPosition = { viewModel.reportPlaybackPosition(it) },
                                onSaveProgress = { pos, dur -> viewModel.saveWatchProgress(pos, dur) },
                                onToggleCompanionDrawer = { viewModel.setCompanionDrawerOpen(it) },
                                onAskCompanion = { q, pos -> viewModel.askCompanionQuestion(q, pos) },
                                onToggleSubtitleDisplay = { viewModel.toggleSubtitleDisplay() },
                                onCycleSubtitle = { viewModel.cycleNextSubtitleCandidate() },
                                onSearchSubtitles = { viewModel.autoSearchSubtitlesForActivePlayback(showOverlayOnLoad = true) },
                                onAdjustSubtitleOffset = { delta -> viewModel.adjustSubtitleOffset(delta) },
                                onTranslateSubtitles = { pos -> viewModel.translateLoadedSubtitles(pos) },
                                onToggleBilingual = { viewModel.toggleBilingualSubtitles() },
                                onToggleAdSkip = { viewModel.toggleAdSkipEnabled() },
                                onShowPill = { icon, text -> viewModel.showPill(icon, text) },
                            )
                        }
                    }

                    // Global L1 Status Pill (top-center so it never obscures top-right controls)
                    val pill = uiState.activeStatusPill
                    TvaStatusPill(
                        visible = pill != null,
                        icon = pill?.icon.orEmpty(),
                        text = pill?.text.orEmpty(),
                        isWarning = pill?.isWarning == true,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 18.dp),
                    )
                }
            }
        }
    }
}
