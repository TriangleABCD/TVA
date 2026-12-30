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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.tva.app.ui.TvaUiState
import com.tva.app.ui.components.TvaPosterCard
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors

@Composable
fun SearchScreen(
    uiState: TvaUiState,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onFuzzySearch: (String) -> Unit,
    onOpenDetail: (siteKey: String, vodId: String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 48.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "🔍 搜片 · 支持 AI 凭剧情找片",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvaColors.TvaAmber,
                )
                Text(
                    text = "忘了片名只记得剧情？直接输入描述点「✨ AI 凭剧情找片」，或用手机扫码助手发过来",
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = { Text("输入片名，或模糊剧情（如：男主困在火星种土豆）…", color = TvaColors.TextSecondary) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch(uiState.searchQuery) }),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = TvaColors.TvaAmber,
                    unfocusedBorderColor = TvaColors.BorderSubtle,
                    focusedTextColor = TvaColors.TextPrimary,
                    unfocusedTextColor = TvaColors.TextPrimary,
                    focusedContainerColor = TvaColors.SurfaceCard,
                    unfocusedContainerColor = TvaColors.SurfaceCard,
                ),
                modifier = Modifier.weight(1f),
            )
            TvaPillButton(
                text = if (uiState.searching) "搜索中…" else "精确搜片",
                leadingEmoji = "🔍",
                onClick = { onSearch(uiState.searchQuery) },
            )
            TvaPillButton(
                text = "AI 凭剧情找片",
                leadingEmoji = "✨",
                accent = true,
                onClick = { onFuzzySearch(uiState.searchQuery) },
            )
        }

        // Quick zero-typing fuzzy & hot search chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            listOf(
                "男主被困在火星种土豆的电影",
                "东北下岗工人查案的悬疑剧",
                "周星驰有包租婆的功夫电影",
            ).forEach { desc ->
                TvaPillButton(text = desc, leadingEmoji = "✨", onClick = { onFuzzySearch(desc) })
            }
            listOf("流浪地球", "三体", "星际穿越").forEach { kw ->
                TvaPillButton(text = kw, onClick = { onSearch(kw) })
            }
        }

        // AI Fuzzy Inference Banner
        uiState.fuzzyResult?.let { fuzzy ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(TvaColors.SurfaceCard)
                    .border(1.dp, TvaColors.TvaAmber.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "✨ AI 猜你想找：${fuzzy.inferredTitles.joinToString(" / ") { "《$it》" }}",
                        style = MaterialTheme.typography.titleMedium,
                        color = TvaColors.TvaAmberSoft,
                    )
                    if (fuzzy.explanation.isNotBlank()) {
                        Text(
                            text = fuzzy.explanation,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TvaColors.TextSecondary,
                        )
                    }
                }
            }
        }

        when {
            uiState.searching -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = TvaColors.TvaAmber)
                        Text(
                            text = "正在并发检索 ${uiState.activeSites.size} 个可用片源…",
                            color = TvaColors.TextSecondary,
                        )
                    }
                }
            }

            uiState.searchResults.isNotEmpty() -> {
                Text(
                    text = "共匹配到 ${uiState.searchResults.size} 条可播资源（按确定键看详情）",
                    style = MaterialTheme.typography.titleMedium,
                    color = TvaColors.TextSecondary,
                )
                val rows = uiState.searchResults.chunked(5)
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
                                    topBadge = item.siteName.ifBlank { item.siteKey },
                                    subtitle = item.reasonTag.ifBlank { item.remarks.ifBlank { item.year } },
                                    onClick = { onOpenDetail(item.siteKey, item.id) },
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

            uiState.searchQuery.isNotBlank() -> {
                Text(
                    text = "暂未找到相关影片，可尝试点「✨ AI 凭剧情找片」或前往「片源管理」更新更多片源。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = TvaColors.TextSecondary,
                )
            }
        }
    }
}
