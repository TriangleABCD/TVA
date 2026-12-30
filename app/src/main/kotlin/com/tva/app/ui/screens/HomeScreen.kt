package com.tva.app.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors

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
    onOpenSearch: () -> Unit,
    onOpenTimelineHealth: () -> Unit,
    onOpenTemPadSettings: () -> Unit,
    onPlayDemo: (title: String, url: String) -> Unit,
    onShowPill: (icon: String, text: String) -> Unit,
    onExitApp: () -> Unit,
) {
    var lastBackPressedAt by remember { mutableLongStateOf(0L) }

    // TV standard double-Back to exit so users don't leave the app accidentally
    BackHandler {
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
            .padding(horizontal = 48.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "TVA",
                    style = MaterialTheme.typography.displaySmall,
                    color = TvaColors.TvaAmber,
                )
                Column {
                    Text(
                        text = "智能电视影视",
                        style = MaterialTheme.typography.labelLarge,
                        color = TvaColors.TextPrimary,
                    )
                    Text(
                        text = if (uiState.activeSites.isNotEmpty()) {
                            "当前已有 ${uiState.activeSites.size} 个可用片源"
                        } else {
                            "自动找片源 · 省心看大片"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = TvaColors.TextSecondary,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvaPillButton(
                    text = if (uiState.liveChannels.isNotEmpty()) "电视直播 (${uiState.liveChannels.size})" else "电视直播",
                    leadingEmoji = "📺",
                    onClick = onOpenLiveTv,
                )
                TvaPillButton(text = "搜片/AI找片", leadingEmoji = "🔍", onClick = onOpenSearch)
                TvaPillButton(
                    text = "片源管理 (${uiState.activeSites.size})",
                    leadingEmoji = "📡",
                    onClick = onOpenTimelineHealth,
                )
                TvaPillButton(text = "手机助手", leadingEmoji = "📱", onClick = onOpenTemPadSettings)
            }
        }

        // L2 Zero-Typing AI Scene Recommendation Pills (when sources exist)
        if (uiState.activeSites.isNotEmpty()) {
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
                scenes.forEach { (emoji, label, prompt) ->
                    TvaPillButton(
                        text = label,
                        leadingEmoji = emoji,
                        selected = uiState.activeSceneRecs?.sceneLabel == label,
                        onClick = { onSceneRecommend(label, prompt) },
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

        // Watch History Row ("继续观看")
        if (uiState.watchHistory.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "继续观看",
                    style = MaterialTheme.typography.titleLarge,
                    color = TvaColors.TextPrimary,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    uiState.watchHistory.take(8).forEach { hist ->
                        TvaPosterCard(
                            title = hist.title,
                            posterUrl = hist.posterUrl,
                            topBadge = hist.episodeName.ifBlank { "续播" },
                            subtitle = formatMinutes(hist.positionMs),
                            onClick = { onOpenVodDetail(hist.siteKey, hist.vodId) },
                            modifier = Modifier.width(160.dp),
                        )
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
