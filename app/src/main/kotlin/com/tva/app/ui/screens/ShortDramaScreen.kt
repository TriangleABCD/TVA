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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.tva.app.ui.TvaUiState
import com.tva.app.ui.components.TvaPosterCard
import com.tva.core.designsystem.components.TvaCompactIconButton
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors
import kotlinx.coroutines.delay

/**
 * Dedicated Short Drama Hub ("热门短剧") aggregating native short-drama channels
 * across all active CMS sources, with topic tags, pagination, dedicated short-drama search,
 * and automatic portrait-friendly ↑/↓ episode zapping playback.
 */
@Composable
fun ShortDramaScreen(
    uiState: TvaUiState,
    onLoadTag: (String) -> Unit,
    onLoadMore: () -> Unit,
    onOpenShortDramaSearch: () -> Unit,
    onOpenDetail: (siteKey: String, vodId: String) -> Unit,
) {
    val firstTagFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        if (uiState.shortDramaItems.isEmpty() && !uiState.loadingShortDramas) {
            onLoadTag(uiState.shortDramaSelectedTag)
        }
        runCatching { firstTagFocus.requestFocus() }
        delay(120L)
        runCatching { firstTagFocus.requestFocus() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 26.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "🔥 热门短剧",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvaColors.TvaAmber,
                )
                Text(
                    text = if (uiState.shortDramaSourceCount > 0) {
                        "已聚合 ${uiState.shortDramaSourceCount} 个片源的直连短剧库 · 播放中按 ↑/↓ 键直接刷上一集/下一集"
                    } else {
                        "聚合全网直连短剧 · 播放中按 ↑/↓ 键像刷短视频一样秒切上下集"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextSecondary,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TvaCompactIconButton(
                    iconEmoji = "🔍",
                    label = "搜短剧",
                    onClick = onOpenShortDramaSearch,
                )
                Text(
                    text = "按返回键回首页",
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                )
            }
        }

        // Topic Filter Pills
        val tags = listOf("全部热播", "AI短剧", "逆袭", "甜宠", "战神", "古风", "穿越", "悬疑", "都市")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            tags.forEachIndexed { idx, tag ->
                TvaPillButton(
                    text = tag,
                    selected = uiState.shortDramaSelectedTag == tag,
                    accent = uiState.shortDramaSelectedTag == tag,
                    onClick = { onLoadTag(tag) },
                    modifier = if (idx == 0) Modifier.focusRequester(firstTagFocus) else Modifier,
                )
            }
        }

        when {
            uiState.loadingShortDramas && uiState.shortDramaItems.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = TvaColors.TvaAmber)
                        Text("正在聚合全网热门短剧…", color = TvaColors.TextSecondary)
                    }
                }
            }

            uiState.shortDramaError != null && uiState.shortDramaItems.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(TvaColors.SurfaceCard)
                        .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(uiState.shortDramaError, color = TvaColors.TextSecondary, style = MaterialTheme.typography.titleMedium)
                        TvaPillButton(text = "🔍 去搜短剧", accent = true, onClick = onOpenShortDramaSearch)
                    }
                }
            }

            else -> {
                val rows = uiState.shortDramaItems.chunked(5)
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
                                    topBadge = item.remarks.ifBlank { "短剧" },
                                    subtitle = item.siteName.ifBlank { item.year },
                                    onClick = { onOpenDetail(item.siteKey, item.id) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(5 - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }

                    if (uiState.shortDramaSelectedTag == "全部热播" || uiState.shortDramaSelectedTag == "AI短剧") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            TvaPillButton(
                                text = if (uiState.loadingShortDramas) "正在加载更多…" else "加载更多短剧 (第 ${uiState.shortDramaPage + 1} 页)",
                                leadingEmoji = "➕",
                                onClick = onLoadMore,
                            )
                        }
                    }
                }
            }
        }
    }
}
