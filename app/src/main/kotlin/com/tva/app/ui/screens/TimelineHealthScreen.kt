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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.tva.app.ui.TvaUiState
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaFocusCard
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors
import kotlin.math.roundToInt

@Composable
fun TimelineHealthScreen(
    uiState: TvaUiState,
    onReAudit: () -> Unit,
    onRollback: (Long) -> Unit,
    onOpenTemPad: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "🛰 神圣时间线 · 源健康与快照中心",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvaColors.TvaAmber,
                )
                Text(
                    text = "通过手机 TemPad 导入源或启动 AI 自动寻源；此处随时重测体检与一键回滚",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextSecondary,
                )
            }
            TvaPillButton(text = "返回首页", leadingEmoji = "←", onClick = onBack)
        }

        // Summary Action Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(TvaColors.SurfaceCard)
                .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(16.dp))
                .padding(22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val snap = uiState.activeSnapshot
                Text(
                    text = if (snap != null) "当前生效：快照 #${snap.versionId} · ${snap.label}" else "当前尚未激活任何影视源",
                    style = MaterialTheme.typography.titleLarge,
                    color = TvaColors.TextPrimary,
                )
                Text(
                    text = "活跃站点 ${uiState.activeSites.size} 个 · 历史快照 ${uiState.snapshots.size} 版 · 平均健康分 ${snap?.avgHealthScore?.roundToInt() ?: 0}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextSecondary,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvaPillButton(
                    text = if (uiState.auditingTimeline) "全站体检中…" else "重新全站起播体检",
                    leadingEmoji = "🩺",
                    accent = true,
                    onClick = onReAudit,
                )
                TvaPillButton(
                    text = "扫码导入 / AI寻源",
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
                Text("站点起播健康榜单", style = MaterialTheme.typography.titleLarge, color = TvaColors.TextPrimary)
                if (uiState.siteHealthReports.isEmpty()) {
                    Text("暂无体检记录，请在 TemPad 导入影视源并开启体检。", color = TvaColors.TextSecondary)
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
                Text("历史快照（点击一键回滚）", style = MaterialTheme.typography.titleLarge, color = TvaColors.TextPrimary)
                if (uiState.snapshots.isEmpty()) {
                    Text("暂无历史快照", color = TvaColors.TextSecondary)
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
                                        text = "${snap.activeSiteCount} 站点 · 均分 ${snap.avgHealthScore.roundToInt()}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TvaColors.TextSecondary,
                                    )
                                }
                                if (snap.active) {
                                    TvaBadge(text = "当前生效")
                                } else {
                                    TvaBadge(text = "↩ 回滚", color = TvaColors.TvaAmberSoft, bgColor = TvaColors.TvaAmberDim)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
