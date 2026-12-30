package com.tva.app.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tva.app.ui.TvaUiState
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaFocusCard
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors
import com.tva.core.model.VodDetail
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(
    uiState: TvaUiState,
    onPlayEpisode: (detail: VodDetail, groupIndex: Int, episodeIndex: Int) -> Unit,
) {
    val playButtonFocus = remember { FocusRequester() }
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
            .verticalScroll(scrollState)
            .padding(horizontal = 48.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "🎬 影片详情",
                style = MaterialTheme.typography.headlineMedium,
                color = TvaColors.TvaAmber,
            )
            Text(
                text = "按遥控器返回键返回",
                style = MaterialTheme.typography.labelMedium,
                color = TvaColors.TextSecondary,
            )
        }

        when {
            uiState.loadingDetail -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = TvaColors.TvaAmber)
                }
            }

            uiState.detailError != null -> {
                Text(uiState.detailError, color = TvaColors.PruneRed, style = MaterialTheme.typography.titleMedium)
            }

            uiState.currentDetail != null -> {
                val detail = uiState.currentDetail
                var selectedGroupIdx by remember(detail.id) { mutableIntStateOf(0) }
                var showPruned by remember(detail.id) { mutableStateOf(false) }
                var synopsisExpanded by remember(detail.id) { mutableStateOf(false) }
                var hasSynopsisOverflow by remember(detail.id) { mutableStateOf(false) }

                val cleanGroups = detail.playGroups.filter { !it.pruned }
                val prunedCount = detail.playGroups.size - cleanGroups.size
                val visibleGroups = if (showPruned || cleanGroups.isEmpty()) detail.playGroups else cleanGroups
                val safeGroupIdx = selectedGroupIdx.coerceIn(0, (visibleGroups.size - 1).coerceAtLeast(0))
                val activeGroup = visibleGroups.getOrNull(safeGroupIdx)
                val realGroupIdx = activeGroup?.let { detail.playGroups.indexOf(it).coerceAtLeast(0) } ?: 0

                // Always start cleanly at the top so poster, title and synopsis are never clipped on entry
                LaunchedEffect(detail.id) {
                    scrollState.scrollTo(0)
                }

                // Top Hero Metadata Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .width(210.dp)
                            .aspectRatio(0.72f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(TvaColors.SurfaceCard)
                            .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(14.dp)),
                    ) {
                        if (detail.posterUrl.isNotBlank()) {
                            AsyncImage(
                                model = detail.posterUrl,
                                contentDescription = detail.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = detail.title,
                            style = MaterialTheme.typography.displaySmall,
                            color = TvaColors.TextPrimary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvaBadge(text = detail.siteName, color = TvaColors.TvaAmberSoft, bgColor = TvaColors.TvaAmberDim)
                            if (detail.year.isNotBlank()) TvaBadge(text = detail.year)
                            if (detail.genre.isNotBlank()) TvaBadge(text = detail.genre)
                            if (detail.rating.isNotBlank()) TvaBadge(text = "★ ${detail.rating}")
                            if (detail.remarks.isNotBlank()) TvaBadge(text = detail.remarks)
                        }
                        if (detail.actors.isNotBlank()) {
                            Text(
                                text = "主演：${detail.actors}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TvaColors.TextSecondary,
                                maxLines = 2,
                            )
                        }
                        val synopsisText = detail.synopsis.trim().ifBlank { "暂无剧情简介" }
                        TvaFocusCard(
                            onClick = {
                                if (hasSynopsisOverflow || synopsisExpanded) {
                                    synopsisExpanded = !synopsisExpanded
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            containerColor = TvaColors.SurfaceCard.copy(alpha = 0.55f),
                            focusedScale = 1.015f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateContentSize()
                                .onFocusChanged { state ->
                                    if (state.isFocused || state.hasFocus) {
                                        coroutineScope.launch { scrollState.animateScrollTo(0) }
                                    }
                                },
                        ) { focused ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = synopsisText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = TvaColors.TextPrimary.copy(alpha = if (focused) 0.98f else 0.88f),
                                    maxLines = if (synopsisExpanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { result ->
                                        if (!synopsisExpanded) {
                                            hasSynopsisOverflow = result.hasVisualOverflow
                                        }
                                    },
                                )
                                if (hasSynopsisOverflow || synopsisExpanded) {
                                    Text(
                                        text = if (synopsisExpanded) {
                                            "▲ 按确定键收起简介"
                                        } else {
                                            "▼ 简介较长 · 按确定键展开全文"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (focused) TvaColors.TvaAmberSoft else TvaColors.TextSecondary,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        if (activeGroup != null && activeGroup.episodes.isNotEmpty()) {
                            LaunchedEffect(detail.id) {
                                runCatching { playButtonFocus.requestFocus() }
                                delay(150L)
                                runCatching { playButtonFocus.requestFocus() }
                                scrollState.scrollTo(0)
                            }
                            TvaPillButton(
                                text = "立即播放 · ${activeGroup.episodes.first().name}",
                                leadingEmoji = "▶",
                                accent = true,
                                onClick = { onPlayEpisode(detail, realGroupIdx, 0) },
                                modifier = Modifier
                                    .focusRequester(playButtonFocus)
                                    .onFocusChanged { state ->
                                        if ((state.isFocused || state.hasFocus) && !synopsisExpanded) {
                                            coroutineScope.launch { scrollState.animateScrollTo(0) }
                                        }
                                    },
                            )
                        }
                    }
                }

                // Play Line Selector (Pruner-cleaned)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "播放线路（已自动过滤广告与低质线路）",
                            style = MaterialTheme.typography.titleLarge,
                            color = TvaColors.TextPrimary,
                        )
                        if (prunedCount > 0) {
                            TvaPillButton(
                                text = if (showPruned) "隐藏已屏蔽线路 ($prunedCount)" else "显示已屏蔽低质线路 ($prunedCount)",
                                onClick = { showPruned = !showPruned },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        visibleGroups.forEachIndexed { idx, group ->
                            val label = if (group.pruned) "⚠ ${group.flag} (${group.pruneReason})" else "✨ ${group.flag}"
                            TvaPillButton(
                                text = label,
                                selected = idx == safeGroupIdx,
                                accent = idx == safeGroupIdx,
                                onClick = { selectedGroupIdx = idx },
                            )
                        }
                    }
                }

                // Episode Grid (6 per row, auto-segmented by 30 episodes for long series & short dramas)
                if (activeGroup != null) {
                    val allEpisodes = activeGroup.episodes
                    val pageSize = 30
                    val totalPages = (allEpisodes.size + pageSize - 1) / pageSize
                    var epPage by remember(detail.id, safeGroupIdx) { mutableIntStateOf(0) }

                    Text(
                        text = "选集 (${allEpisodes.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = TvaColors.TextPrimary,
                    )
                    if (totalPages > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (p in 0 until totalPages) {
                                val from = p * pageSize + 1
                                val to = ((p + 1) * pageSize).coerceAtMost(allEpisodes.size)
                                TvaPillButton(
                                    text = "$from-$to 集",
                                    selected = p == epPage,
                                    accent = p == epPage,
                                    onClick = { epPage = p },
                                )
                            }
                        }
                    }
                    val pageStart = (epPage * pageSize).coerceIn(0, (allEpisodes.size - 1).coerceAtLeast(0))
                    val pageEnd = (pageStart + pageSize).coerceAtMost(allEpisodes.size)
                    val epRows = (pageStart until pageEnd).map { idx -> IndexedValue(idx, allEpisodes[idx]) }.chunked(6)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        epRows.forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                row.forEach { (epIdx, ep) ->
                                    TvaPillButton(
                                        text = ep.name,
                                        onClick = { onPlayEpisode(detail, realGroupIdx, epIdx) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(6 - row.size) {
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
