package com.tva.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaFocusCard
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun TimelineHealthScreen(
    uiState: TvaUiState,
    onAutoFindSources: () -> Unit,
    onAiDiscoverSources: () -> Unit,
    onReAudit: () -> Unit,
    onRollback: (Long) -> Unit,
    onOpenTemPad: () -> Unit,
) {
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { primaryFocus.requestFocus() }
        delay(150L)
        runCatching { primaryFocus.requestFocus() }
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
            Column {
                Text(
                    text = "📡 片源管理与检测",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvaColors.TvaAmber,
                )
                Text(
                    text = "自动找可用片源、检测播放流畅度、过滤广告源，出错时可随时恢复历史版本",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextSecondary,
                )
            }
            Text(
                text = "按返回键回首页",
                style = MaterialTheme.typography.labelMedium,
                color = TvaColors.TextSecondary,
            )
        }

        // Summary Action Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(TvaColors.SurfaceCard)
                .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(16.dp))
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val snap = uiState.activeSnapshot
            Text(
                text = if (snap != null) "当前片源：版本 #${snap.versionId} · ${snap.label}" else "还没有配置任何片源",
                style = MaterialTheme.typography.titleLarge,
                color = TvaColors.TextPrimary,
            )
            Text(
                text = "可用片源 ${uiState.activeSites.size} 个 · 历史备份 ${uiState.snapshots.size} 份 · 平均流畅度评分 ${snap?.avgHealthScore?.roundToInt() ?: 0}",
                style = MaterialTheme.typography.bodyMedium,
                color = TvaColors.TextSecondary,
            )

            if (uiState.discoveryProgressText.isNotBlank()) {
                Text(
                    text = uiState.discoveryProgressText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TvaAmberSoft,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvaPillButton(
                    text = if (uiState.autoFindingSources) "正在找源…" else "一键自动找片源",
                    leadingEmoji = "🔍",
                    accent = true,
                    onClick = onAutoFindSources,
                    modifier = Modifier.focusRequester(primaryFocus),
                )
                TvaPillButton(
                    text = if (uiState.aiDiscoveringSources) "AI 搜索中…" else "AI 全网找新源",
                    leadingEmoji = "✨",
                    onClick = onAiDiscoverSources,
                )
                TvaPillButton(
                    text = if (uiState.auditingTimeline) "检测中…" else "检测当前片源",
                    leadingEmoji = "🩺",
                    onClick = onReAudit,
                )
                TvaPillButton(
                    text = "手机扫码导入",
                    leadingEmoji = "📱",
                    onClick = onOpenTemPad,
                )
            }
        }

        // Two-column layout: Site Health Board & Snapshot Rollback History
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1.2f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("片源可用性检测结果", style = MaterialTheme.typography.titleLarge, color = TvaColors.TextPrimary)
                if (uiState.siteHealthReports.isEmpty()) {
                    Text("暂无检测记录，按上方「一键自动找片源」即可自动获取并检测。", color = TvaColors.TextSecondary)
                } else {
                    uiState.siteHealthReports.forEach { report ->
                        val score = report.healthScore.roundToInt()
                        val (badgeColor, badgeBg) = when {
                            score >= 65 -> TvaColors.TimelineGreen to TvaColors.TimelineGreenDim
                            score >= 35 -> TvaColors.TvaAmber to TvaColors.TvaAmberDim
                            else -> TvaColors.PruneRed to TvaColors.PruneRedDim
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(TvaColors.SurfaceCard)
                                .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(12.dp))
                                .padding(14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(report.siteName, style = MaterialTheme.typography.titleMedium, color = TvaColors.TextPrimary)
                                    Text(report.note, style = MaterialTheme.typography.labelMedium, color = TvaColors.TextSecondary)
                                }
                                TvaBadge(text = "${score}分", color = badgeColor, bgColor = badgeBg)
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.weight(0.9f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("历史备份（点击一键恢复）", style = MaterialTheme.typography.titleLarge, color = TvaColors.TextPrimary)
                if (uiState.snapshots.isEmpty()) {
                    Text("暂无历史备份", color = TvaColors.TextSecondary)
                } else {
                    uiState.snapshots.take(8).forEach { snap ->
                        TvaFocusCard(
                            onClick = { if (!snap.active) onRollback(snap.versionId) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "#${snap.versionId} ${snap.label}",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = TvaColors.TextPrimary,
                                    )
                                    Text(
                                        text = "${snap.activeSiteCount} 个片源 · 均分 ${snap.avgHealthScore.roundToInt()}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TvaColors.TextSecondary,
                                    )
                                }
                                if (snap.active) {
                                    TvaBadge(text = "当前使用")
                                } else {
                                    TvaBadge(text = "↩ 恢复", color = TvaColors.TvaAmberSoft, bgColor = TvaColors.TvaAmberDim)
                                }
                            }
                        }
                    }
                }
            }
        }

        // QuickJS Spider Self-Heal Status Board
        if (uiState.quickJsSpiders.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(TvaColors.SurfaceCard)
                    .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(16.dp))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "🛠 已托管脚本源与 AI 自愈记录（可在手机助手查看代码变更与回滚）",
                    style = MaterialTheme.typography.titleMedium,
                    color = TvaColors.TvaAmberSoft,
                )
                uiState.quickJsSpiders.forEach { spider ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${spider.siteKey} · v${spider.version}",
                                style = MaterialTheme.typography.titleMedium,
                                color = TvaColors.TextPrimary,
                            )
                            Text(
                                text = spider.lastHealNote.ifBlank { "正常运行中" },
                                style = MaterialTheme.typography.labelMedium,
                                color = TvaColors.TextSecondary,
                            )
                        }
                        TvaBadge(text = "v${spider.version}")
                    }
                }
            }
        }
    }
}
