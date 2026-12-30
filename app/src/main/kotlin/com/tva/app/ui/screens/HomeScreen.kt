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
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.tva.app.ui.TvaMainViewModel
import com.tva.app.ui.TvaUiState
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaFocusCard
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors

@Composable
fun HomeScreen(
    uiState: TvaUiState,
    onPlayDemo: (title: String, url: String) -> Unit,
    onOpenTemPadSettings: () -> Unit,
    onProbeDemo: () -> Unit,
    onScenePillClick: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        // Top Header Bar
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
                        text = "For All Timelines. Always Playable.",
                        style = MaterialTheme.typography.labelMedium,
                        color = TvaColors.TextSecondary,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvaBadge(
                    text = if (uiState.llmConfig.isConfigured) {
                        "✨ Agent 就绪 · ${uiState.llmConfig.fastModel}"
                    } else {
                        "⚠ 未配置 API Key"
                    },
                    color = if (uiState.llmConfig.isConfigured) TvaColors.TimelineGreen else TvaColors.TvaAmber,
                    bgColor = if (uiState.llmConfig.isConfigured) TvaColors.TimelineGreenDim else TvaColors.TvaAmberDim,
                )
                TvaPillButton(
                    text = "时间平板 TemPad",
                    leadingEmoji = "📱",
                    onClick = onOpenTemPadSettings,
                )
            }
        }

        // L2 Scene Pills (Zero-typing TV AI shortcuts)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val pills = listOf(
                "🎲" to "今晚随便看",
                "⏱" to "90分钟轻松下饭",
                "🔥" to "近期高分新片",
                "👨‍👩‍👧" to "适合全家看",
            )
            pills.forEach { (emoji, label) ->
                TvaPillButton(
                    text = label,
                    leadingEmoji = emoji,
                    onClick = { onScenePillClick(label) },
                )
            }
        }

        // Hero Banner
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
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TvaBadge(
                    text = "M0 工程底座已上线",
                    color = TvaColors.TvaAmberSoft,
                    bgColor = TvaColors.TvaAmberDim,
                )
                Text(
                    text = "告别失效源，用原生大屏 + 轻量 Agent 自动守护你的观影体验",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvaColors.TextPrimary,
                )
                Text(
                    text = "扫码打开手机「时间平板 TemPad」即可配置 DeepSeek / OpenAI / Gemini 兼容 API Key，并直接推送流媒体到大屏验证 Media3 播放。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = TvaColors.TextSecondary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    TvaPillButton(
                        text = "播放 HLS 演示流",
                        leadingEmoji = "▶",
                        accent = true,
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
                        text = "扫码配 Key / 设置",
                        leadingEmoji = "🔑",
                        onClick = onOpenTemPadSettings,
                    )
                }
            }
        }

        // Core Capability Cards
        Text(
            text = "神圣时间线核心引擎状态",
            style = MaterialTheme.typography.titleLarge,
            color = TvaColors.TextPrimary,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EngineCard(
                modifier = Modifier.weight(1f),
                badge = "TemPad 局域网服务",
                title = uiState.temPadUrl.ifBlank { "启动中…" },
                description = "手机扫码免装 App，配置 API Key、聊片单并一键推播到电视。",
                onClick = onOpenTemPadSettings,
            )
            EngineCard(
                modifier = Modifier.weight(1f),
                badge = "Media3 + 剪枝探针",
                title = "真·HLS分片起播探测",
                description = "自动校验 m3u8 首个媒体分片可达性，并过滤枪版与广告水印源。",
                onClick = onProbeDemo,
            )
            EngineCard(
                modifier = Modifier.weight(1f),
                badge = "TVA Agent Runtime",
                title = if (uiState.llmConfig.isConfigured) uiState.llmConfig.fastModel else "等待配置模型",
                description = "端侧有界步数 ReAct 工具引擎，支持防剧透伴看与 QuickJS 自愈。",
                onClick = onOpenTemPadSettings,
            )
        }
    }
}

@Composable
private fun EngineCard(
    badge: String,
    title: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TvaFocusCard(
        onClick = onClick,
        modifier = modifier.height(175.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            TvaBadge(
                text = badge,
                color = TvaColors.TvaAmberSoft,
                bgColor = TvaColors.TvaAmberDim,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = TvaColors.TextPrimary,
                    maxLines = 1,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextSecondary,
                    maxLines = 3,
                )
            }
        }
    }
}
