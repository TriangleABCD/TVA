package com.tva.app.ui.screens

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
    onSelectSite: (String) -> Unit,
    onSelectCategory: (String) -> Unit,
    onOpenVodDetail: (siteKey: String, vodId: String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenTimelineHealth: () -> Unit,
    onOpenTemPadSettings: () -> Unit,
    onPlayDemo: (title: String, url: String) -> Unit,
    onProbeDemo: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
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
                        text = "TV AGENT · 神圣观影时间线",
                        style = MaterialTheme.typography.labelLarge,
                        color = TvaColors.TextPrimary,
                    )
                    Text(
                        text = if (uiState.activeSnapshot != null) {
                            "快照 #${uiState.activeSnapshot.versionId} · ${uiState.activeSites.size} 活跃站点"
                        } else {
                            "For All Timelines. Always Playable."
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = TvaColors.TextSecondary,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvaPillButton(text = "搜索", leadingEmoji = "🔍", onClick = onOpenSearch)
                TvaPillButton(
                    text = "时间线 (${uiState.activeSites.size})",
                    leadingEmoji = "🛰",
                    onClick = onOpenTimelineHealth,
                )
                TvaPillButton(text = "TemPad", leadingEmoji = "📱", onClick = onOpenTemPadSettings)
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
            // Empty-Shell Onboarding Hero
            EmptyTimelineHero(
                uiState = uiState,
                onPlayDemo = onPlayDemo,
                onProbeDemo = onProbeDemo,
                onOpenTemPadSettings = onOpenTemPadSettings,
                onOpenTimelineHealth = onOpenTimelineHealth,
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
                            Text("正在从当前站点加载片单…", color = TvaColors.TextSecondary)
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
                                    text = "前往时间线体检/换源",
                                    leadingEmoji = "🛰",
                                    onClick = onOpenTimelineHealth,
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
private fun EmptyTimelineHero(
    uiState: TvaUiState,
    onPlayDemo: (String, String) -> Unit,
    onProbeDemo: () -> Unit,
    onOpenTemPadSettings: () -> Unit,
    onOpenTimelineHealth: () -> Unit,
) {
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
                text = "神圣时间线待初始化 · 纯净空壳模式",
                color = TvaColors.TvaAmberSoft,
                bgColor = TvaColors.TvaAmberDim,
            )
            Text(
                text = "扫码打开「时间平板 TemPad」导入影视源或启动 AI 自动寻源体检",
                style = MaterialTheme.typography.headlineMedium,
                color = TvaColors.TextPrimary,
            )
            Text(
                text = "支持标准 TVBox JSON 链接、单站苹果 CMS API 接口或直接粘贴 JSON。导入后 TVA 将自动执行真起播探针、剪除失效/广告源并生成可回滚快照。",
                style = MaterialTheme.typography.bodyLarge,
                color = TvaColors.TextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvaPillButton(
                    text = "扫码配源 / TemPad",
                    leadingEmoji = "📱",
                    accent = true,
                    onClick = onOpenTemPadSettings,
                )
                TvaPillButton(
                    text = "播放 HLS 演示流",
                    leadingEmoji = "▶",
                    onClick = {
                        onPlayDemo(
                            TvaMainViewModel.DEMO_HLS_STREAM_TITLE,
                            TvaMainViewModel.DEMO_HLS_STREAM_URL,
                        )
                    },
                )
                TvaPillButton(
                    text = if (uiState.probingDemoStream) "探针测活中…" else "运行 L1 起播探针",
                    leadingEmoji = "🔍",
                    onClick = onProbeDemo,
                )
                TvaPillButton(
                    text = "时间线健康中心",
                    leadingEmoji = "🛰",
                    onClick = onOpenTimelineHealth,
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
