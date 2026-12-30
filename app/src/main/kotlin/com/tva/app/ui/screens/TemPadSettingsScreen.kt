package com.tva.app.ui.screens

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.tva.app.ui.TvaUiState
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors

@Composable
fun TemPadSettingsScreen(
    uiState: TvaUiState,
    onTestLlm: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
            .padding(horizontal = 48.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "📱 时间平板 TemPad · 模型与伴侣连接",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvaColors.TvaAmber,
                )
                Text(
                    text = "告别遥控器输入长串 API Key：同一 Wi-Fi 下手机浏览器扫码即连",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextSecondary,
                )
            }
            TvaPillButton(text = "返回首页", leadingEmoji = "←", onClick = onBack)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // QR Panel
            Column(
                modifier = Modifier
                    .weight(0.9f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(TvaColors.SurfaceCard)
                    .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(16.dp))
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = uiState.temPadQrBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "TemPad QR Code",
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text("QR 生成中…", color = Color.Black)
                    }
                }
                Text(
                    text = uiState.temPadUrl,
                    style = MaterialTheme.typography.titleMedium,
                    color = TvaColors.TvaAmberSoft,
                )
                Text(
                    text = "电脑模拟器调试提示：执行\nadb forward tcp:9527 tcp:9527\n后，电脑浏览器直接打开 http://127.0.0.1:9527",
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                )
            }

            // LLM Status & Diagnostics Panel
            Column(
                modifier = Modifier
                    .weight(1.3f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(TvaColors.SurfaceCard)
                    .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(16.dp))
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "当前 LLM 模型配置",
                        style = MaterialTheme.typography.titleLarge,
                        color = TvaColors.TextPrimary,
                    )
                    TvaBadge(
                        text = if (uiState.llmConfig.isConfigured) "已配置" else "待配置",
                        color = if (uiState.llmConfig.isConfigured) TvaColors.TimelineGreen else TvaColors.TvaAmber,
                        bgColor = if (uiState.llmConfig.isConfigured) TvaColors.TimelineGreenDim else TvaColors.TvaAmberDim,
                    )
                }

                InfoLine("API Base URL", uiState.llmConfig.baseUrl)
                InfoLine("Fast 模型（主力）", uiState.llmConfig.fastModel)
                InfoLine("Smart 模型（自愈）", uiState.llmConfig.smartModel)
                InfoLine("API Key 状态", if (uiState.llmConfig.apiKey.isNotBlank()) "已加密保存于本机" else "未设置")

                Spacer(modifier = Modifier.height(4.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(TvaColors.SurfaceDark)
                        .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(10.dp))
                        .padding(14.dp),
                ) {
                    Text(
                        text = "自检状态：${uiState.lastLlmCheckText}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvaColors.TextPrimary,
                    )
                }

                TvaPillButton(
                    text = if (uiState.checkingLlm) "正在测试模型连通性…" else "测试 LLM 连通性",
                    leadingEmoji = "⚡",
                    accent = true,
                    onClick = onTestLlm,
                )
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = TvaColors.TextSecondary)
        Text(text = value, style = MaterialTheme.typography.bodyMedium, color = TvaColors.TextPrimary)
    }
}
