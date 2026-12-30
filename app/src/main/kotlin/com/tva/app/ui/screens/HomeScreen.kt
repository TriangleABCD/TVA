package com.tva.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.tva.app.ui.TvaMainViewModel
import com.tva.app.ui.TvaUiState
import com.tva.app.ui.components.TvaPosterCard
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaCompactIconButton
import com.tva.core.designsystem.components.TvaFeatureTileCard
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    uiState: TvaUiState,
    onAutoFindSources: () -> Unit,
    onAiDiscoverSources: () -> Unit,
    onSceneRecommend: (label: String, instruction: String) -> Unit,
    onClearSceneRecs: () -> Unit,
    onSelectSite: (String) -> Unit,
    onSelectCategory: (String) -> Unit,
    onOpenVodDetail: (siteKey: String, vodId: String) -> Unit,
    onOpenLiveTv: () -> Unit,
    onOpenShortDrama: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenTimelineHealth: () -> Unit,
    onOpenTemPadSettings: () -> Unit,
    onPlayDemo: (title: String, url: String) -> Unit,
    onShowPill: (icon: String, text: String) -> Unit,
    onExitApp: () -> Unit,
) {
    var lastBackPressedAt by remember { mutableLongStateOf(0L) }
    var showAiSceneBar by remember { mutableStateOf(false) }
    val primaryFeatureFocus = remember { FocusRequester() }
    val firstSceneFocus = remember { FocusRequester() }

    // Land initial TV focus directly on the primary large-icon feature dock (NOT top settings)
    LaunchedEffect(Unit) {
        runCatching { primaryFeatureFocus.requestFocus() }
        delay(120L)
        runCatching { primaryFeatureFocus.requestFocus() }
    }

    // Back key: collapse expanded AI scene bar first; otherwise double-Back to exit
    BackHandler {
        if (showAiSceneBar && uiState.activeSceneRecs == null) {
            showAiSceneBar = false
            return@BackHandler
        }
        val now = System.currentTimeMillis()
        if (now - lastBackPressedAt <= 2_200L) {
            onExitApp()
        } else {
            lastBackPressedAt = now
            onShowPill("↩", "再按一次返回键退出 TVA")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Menu) {
                    onOpenTimelineHealth()
                    true
                } else {
                    false
                }
            }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Top Utility Bar: Brand on left, compact low-frequency Settings/System icons on right
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "TVA",
                    style = MaterialTheme.typography.headlineLarge,
                    color = TvaColors.TvaAmber,
                )
                val statusParts = buildList {
                    if (uiState.activeSites.isNotEmpty()) add("${uiState.activeSites.size} 个影视片源")
                    if (uiState.liveChannels.isNotEmpty()) add("${uiState.liveChannels.size} 个直播频道")
                }
                Text(
                    text = if (statusParts.isNotEmpty()) {
                        statusParts.joinToString(" · ")
                    } else {
                        "智能电视影视 · 自动找片源"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                )
            }

            // Compact top settings icons (low-frequency maintenance & configuration)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvaCompactIconButton(
                    iconEmoji = "📡",
                    label = "片源管理",
                    badgeText = if (uiState.activeSites.isNotEmpty()) uiState.activeSites.size.toString() else null,
                    onClick = onOpenTimelineHealth,
                )
                TvaCompactIconButton(
                    iconEmoji = "📱",
                    label = "手机与AI设置",
                    badgeText = if (uiState.llmConfig.isConfigured) "已配" else null,
                    onClick = onOpenTemPadSettings,
                )
            }
        }

        // Primary Hero Feature Dock: 5 High-frequency TV viewing functions as Large Icon Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TvaFeatureTileCard(
                iconEmoji = "📺",
                title = "电视直播",
                subtitle = if (uiState.liveChannels.isNotEmpty()) "上下键换台 · 节目单" else "一键加载高清直播",
                badgeText = if (uiState.liveChannels.isNotEmpty()) "${uiState.liveChannels.size}台" else "直连",
                accentColor = Color(0xFF38BDF8),
                onClick = onOpenLiveTv,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(primaryFeatureFocus),
            )
            TvaFeatureTileCard(
                iconEmoji = "🔥",
                title = "热门短剧",
                subtitle = "竖屏爽剧 · ↑↓键刷剧",
                badgeText = "全网热播",
                accentColor = Color(0xFFFB7185),
                onClick = onOpenShortDrama,
                modifier = Modifier.weight(1f),
            )
            TvaFeatureTileCard(
                iconEmoji = "🔍",
                title = "搜片 / 语音",
                subtitle = "首字母 · 语音搜片",
                badgeText = "DeepSeek",
                accentColor = TvaColors.TvaAmber,
                onClick = onOpenSearch,
                modifier = Modifier.weight(1f),
            )
            TvaFeatureTileCard(
                iconEmoji = "✨",
                title = "AI 帮我挑片",
                subtitle = "AI 智能推荐 · 秒播",
                badgeText = if (showAiSceneBar || uiState.activeSceneRecs != null) "已展开" else "不踩雷",
                accentColor = TvaColors.TimelineGreen,
                selected = showAiSceneBar || uiState.activeSceneRecs != null,
                onClick = { showAiSceneBar = !showAiSceneBar },
                modifier = Modifier.weight(1f),
            )
            if (uiState.activeSites.isEmpty() && uiState.watchHistory.isEmpty()) {
                TvaFeatureTileCard(
                    iconEmoji = "⚡",
                    title = if (uiState.autoFindingSources) "正在找源…" else "一键找片源",
                    subtitle = "免手动找链接 · 自动测速",
                    badgeText = "快速开始",
                    accentColor = TvaColors.TvaAmber,
                    onClick = onAutoFindSources,
                    modifier = Modifier.weight(1f),
                )
            } else {
                val latestWatch = uiState.watchHistory.firstOrNull()
                TvaFeatureTileCard(
                    iconEmoji = "🕒",
                    title = "观看历史",
                    subtitle = if (latestWatch != null) {
                        "最近：${latestWatch.title}"
                    } else {
                        "看过的好剧一键续播"
                    },
                    badgeText = if (uiState.watchHistory.isNotEmpty()) "${uiState.watchHistory.size}部" else "续播",
                    accentColor = Color(0xFFA78BFA),
                    onClick = onOpenHistory,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Expandable Zero-Typing AI Scene Recommendation Bar (keeps home clean until tapped)
        AnimatedVisibility(visible = showAiSceneBar || uiState.loadingSceneRecs || uiState.activeSceneRecs != null) {
            LaunchedEffect(showAiSceneBar) {
                if (showAiSceneBar) {
                    delay(60L)
                    runCatching { firstSceneFocus.requestFocus() }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val scenes = listOf(
                    Triple("🎲", "今晚随便看", "节奏明快、口碑极佳、适合下班放松的热门高分电影或迷你剧"),
                    Triple("⏱", "90分钟轻松下饭", "片长适中、轻松解压、不烧脑、笑点自然的高分喜剧或温情片"),
                    Triple("🔥", "近期高分必看", "近三年口碑炸裂、悬疑或科幻题材的豆瓣高分电影和热播剧"),
                    Triple("👨‍👩‍👧", "适合全家看", "适合父母和孩子一起在客厅看、合家欢、无低俗和恐怖镜头的经典佳作"),
                )
                scenes.forEachIndexed { idx, (emoji, label, prompt) ->
                    TvaPillButton(
                        text = label,
                        leadingEmoji = emoji,
                        selected = uiState.activeSceneRecs?.sceneLabel == label,
                        onClick = { onSceneRecommend(label, prompt) },
                        modifier = if (idx == 0) Modifier.focusRequester(firstSceneFocus) else Modifier,
                    )
                }
            }
        }

        // Verified Non-Air AI Recommendations Row
        if (uiState.loadingSceneRecs) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(TvaColors.SurfaceCard)
                    .border(1.dp, TvaColors.TvaAmber.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(16.dp),
            ) {
                CircularProgressIndicator(
                    color = TvaColors.TvaAmber,
                    modifier = Modifier.height(22.dp).width(22.dp),
                    strokeWidth = 2.5.dp,
                )
                Text(
                    text = "AI 正在挑片并在你当前可用片源里逐一核验，确保每部点开就能播…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TvaAmberSoft,
                )
            }
        } else {
            uiState.activeSceneRecs?.let { recs ->
                if (recs.items.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(TvaColors.SurfaceCard)
                            .border(1.dp, TvaColors.TvaAmber.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    text = "✨ AI 精选可播 · ${recs.sceneLabel}",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = TvaColors.TvaAmberSoft,
                                )
                                if (recs.summary.isNotBlank()) {
                                    Text(
                                        text = recs.summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TvaColors.TextSecondary,
                                    )
                                }
                            }
                            TvaPillButton(text = "收起推荐", onClick = onClearSceneRecs)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            recs.items.forEach { item ->
                                TvaPosterCard(
                                    title = item.title,
                                    posterUrl = item.posterUrl,
                                    topBadge = "已验可播",
                                    subtitle = item.reasonTag.ifBlank { item.remarks },
                                    onClick = { onOpenVodDetail(item.siteKey, item.id) },
                                    modifier = Modifier.width(172.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (uiState.activeSites.isEmpty()) {
            EmptySourcesOnboardingCard(
                uiState = uiState,
                onAutoFindSources = onAutoFindSources,
                onAiDiscoverSources = onAiDiscoverSources,
                onOpenTemPadSettings = onOpenTemPadSettings,
                onPlayDemo = onPlayDemo,
            )
        } else {
            // Site Switcher Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                uiState.activeSites.forEach { site ->
                    TvaPillButton(
                        text = site.name,
                        selected = site.key == uiState.selectedSiteKey,
                        accent = site.key == uiState.selectedSiteKey,
                        onClick = { onSelectSite(site.key) },
                    )
                }
            }

            // Category Pills
            if (uiState.categories.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    uiState.categories.take(14).forEach { cat ->
                        TvaPillButton(
                            text = cat.typeName,
                            selected = cat.typeId == uiState.selectedCategoryId,
                            onClick = { onSelectCategory(cat.typeId) },
                        )
                    }
                }
            }

            // Loading / Error / 5-column Poster Grid
            when {
                uiState.loadingHome -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(color = TvaColors.TvaAmber)
                            Text("正在加载片单…", color = TvaColors.TextSecondary)
                        }
                    }
                }

                uiState.homeError != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(TvaColors.SurfaceCard)
                            .border(1.dp, TvaColors.PruneRed.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .padding(24.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(uiState.homeError, style = MaterialTheme.typography.titleMedium, color = TvaColors.PruneRed)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TvaPillButton(
                                    text = "重试加载",
                                    leadingEmoji = "🔄",
                                    accent = true,
                                    onClick = { onSelectSite(uiState.selectedSiteKey) },
                                )
                                TvaPillButton(
                                    text = "一键自动换新源",
                                    leadingEmoji = "🔍",
                                    onClick = onAutoFindSources,
                                )
                            }
                        }
                    }
                }

                else -> {
                    val rows = uiState.homeItems.chunked(5)
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        rows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                rowItems.forEach { item ->
                                    TvaPosterCard(
                                        title = item.title,
                                        posterUrl = item.posterUrl,
                                        topBadge = item.rating.ifBlank { item.year },
                                        subtitle = item.remarks,
                                        onClick = { onOpenVodDetail(item.siteKey, item.id) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(5 - rowItems.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptySourcesOnboardingCard(
    uiState: TvaUiState,
    onAutoFindSources: () -> Unit,
    onAiDiscoverSources: () -> Unit,
    onOpenTemPadSettings: () -> Unit,
    onPlayDemo: (String, String) -> Unit,
) {
    val busy = uiState.autoFindingSources || uiState.aiDiscoveringSources
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        TvaColors.SurfaceCard,
                        TvaColors.SurfaceDark,
                        TvaColors.TvaAmber.copy(alpha = 0.14f),
                    ),
                ),
            )
            .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(18.dp))
            .padding(28.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            TvaBadge(
                text = "欢迎使用 · 一键开始看片",
                color = TvaColors.TvaAmberSoft,
                bgColor = TvaColors.TvaAmberDim,
            )
            Text(
                text = "不用自己到处找链接，按一下确认键自动为您找好可用片源",
                style = MaterialTheme.typography.headlineMedium,
                color = TvaColors.TextPrimary,
            )
            Text(
                text = "已内置常用公开片源列表，点击即可自动测速、过滤广告与失效站点；如果未来默认片源失效，还可以用「AI 全网找新源」让 AI 自己上网搜最新可用片源。",
                style = MaterialTheme.typography.bodyLarge,
                color = TvaColors.TextSecondary,
            )

            if (busy || uiState.discoveryProgressText.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(TvaColors.SurfaceDark)
                        .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(10.dp))
                        .padding(14.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            color = TvaColors.TvaAmber,
                            modifier = Modifier.height(22.dp).width(22.dp),
                            strokeWidth = 2.5.dp,
                        )
                    }
                    Text(
                        text = uiState.discoveryProgressText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvaColors.TvaAmberSoft,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvaPillButton(
                    text = if (uiState.autoFindingSources) "正在自动找源测速…" else "一键自动找片源",
                    leadingEmoji = "🔍",
                    accent = true,
                    onClick = onAutoFindSources,
                )
                TvaPillButton(
                    text = if (uiState.aiDiscoveringSources) "AI 全网搜索中…" else "AI 全网找新源",
                    leadingEmoji = "✨",
                    onClick = onAiDiscoverSources,
                )
                TvaPillButton(
                    text = "手机扫码助手",
                    leadingEmoji = "📱",
                    onClick = onOpenTemPadSettings,
                )
                TvaPillButton(
                    text = "演示视频",
                    leadingEmoji = "▶",
                    onClick = {
                        onPlayDemo(
                            TvaMainViewModel.DEMO_HLS_STREAM_TITLE,
                            TvaMainViewModel.DEMO_HLS_STREAM_URL,
                        )
                    },
                )
            }
        }
    }
}

private fun formatMinutes(ms: Long): String {
    if (ms <= 0L) return "刚刚开始"
    val totalSec = ms / 1000L
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "已看 %02d:%02d".format(min, sec)
}
