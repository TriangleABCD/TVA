package com.tva.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.tva.core.designsystem.theme.TvaColors
import kotlinx.coroutines.delay

/**
 * Dedicated Watch History & Continue Watching screen (7-key TV remote standard).
 * Lists previously watched movies & series in a clean 5-column poster grid,
 * landing initial focus directly on the most recently watched item for 1-click resume.
 */
@Composable
fun WatchHistoryScreen(
    uiState: TvaUiState,
    onOpenVodDetail: (siteKey: String, vodId: String) -> Unit,
    onClearHistory: () -> Unit,
) {
    val firstItemFocus = remember { FocusRequester() }

    LaunchedEffect(uiState.watchHistory.size) {
        if (uiState.watchHistory.isNotEmpty()) {
            runCatching { firstItemFocus.requestFocus() }
            delay(150L)
            runCatching { firstItemFocus.requestFocus() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "🕒 观看历史",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvaColors.TvaAmber,
                )
                Text(
                    text = if (uiState.watchHistory.isNotEmpty()) {
                        "共记录 ${uiState.watchHistory.size} 部影片 · 按确定键进入继续观看"
                    } else {
                        "看过的所有电影和剧集都会自动保存在这里，方便随时接着看"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextSecondary,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (uiState.watchHistory.isNotEmpty()) {
                    TvaCompactIconButton(
                        iconEmoji = "🗑",
                        label = "清空历史",
                        onClick = onClearHistory,
                    )
                }
                Text(
                    text = "按返回键回首页",
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                )
            }
        }

        if (uiState.watchHistory.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(TvaColors.SurfaceCard)
                    .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(16.dp))
                    .padding(36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "还没有观看记录",
                        style = MaterialTheme.typography.titleLarge,
                        color = TvaColors.TextPrimary,
                    )
                    Text(
                        text = "回到首页随便挑一部电影或电视剧播放，进度会自动同步到这里。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvaColors.TextSecondary,
                    )
                }
            }
        } else {
            val rows = uiState.watchHistory.chunked(5)
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                rows.forEachIndexed { rowIdx, rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        rowItems.forEachIndexed { colIdx, hist ->
                            val isFirst = rowIdx == 0 && colIdx == 0
                            TvaPosterCard(
                                title = hist.title,
                                posterUrl = hist.posterUrl,
                                topBadge = hist.episodeName.ifBlank { "续播" },
                                subtitle = formatHistoryProgress(hist.positionMs, hist.durationMs),
                                onClick = { onOpenVodDetail(hist.siteKey, hist.vodId) },
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (isFirst) Modifier.focusRequester(firstItemFocus) else Modifier),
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

private fun formatHistoryProgress(positionMs: Long, durationMs: Long): String {
    val posSec = (positionMs / 1000L).coerceAtLeast(0L)
    val posLabel = "%02d:%02d".format(posSec / 60L, posSec % 60L)
    return if (durationMs > 0L) {
        val durSec = (durationMs / 1000L).coerceAtLeast(1L)
        val pct = ((posSec * 100L) / durSec).coerceIn(1L, 100L)
        "已看 $posLabel ($pct%)"
    } else {
        "已看 $posLabel"
    }
}
