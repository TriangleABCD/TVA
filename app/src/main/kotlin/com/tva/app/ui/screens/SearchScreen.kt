package com.tva.app.ui.screens

import androidx.compose.foundation.background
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
    onOpenDetail: (siteKey: String, vodId: String) -> Unit,
    onBack: () -> Unit,
) {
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
                    text = "🔍 全站并发聚合搜索",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvaColors.TvaAmber,
                )
                Text(
                    text = "支持在手机「TemPad → 推播」直接输入片名推送搜索，免去遥控器打字",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextSecondary,
                )
            }
            TvaPillButton(text = "返回首页", leadingEmoji = "←", onClick = onBack)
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
                placeholder = { Text("输入片名关键词…", color = TvaColors.TextSecondary) },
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
                text = if (uiState.searching) "搜索中…" else "立即搜索",
                leadingEmoji = "🔍",
                accent = true,
                onClick = { onSearch(uiState.searchQuery) },
            )
        }

        // Quick hot search tags (zero typing)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("流浪地球", "三体", "漫长的季节", "奥本海默", "星际穿越").forEach { kw ->
                TvaPillButton(text = kw, onClick = { onSearch(kw) })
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
                            text = "正在并发检索 ${uiState.activeSites.size} 个健康站点…",
                            color = TvaColors.TextSecondary,
                        )
                    }
                }
            }

            uiState.searchResults.isNotEmpty() -> {
                Text(
                    text = "共找到 ${uiState.searchResults.size} 条跨站结果",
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
                                    subtitle = item.remarks.ifBlank { item.year },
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
                    text = "暂未找到结果，可尝试更换关键词或在时间线健康中心导入更多源。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = TvaColors.TextSecondary,
                )
            }
        }
    }
}
