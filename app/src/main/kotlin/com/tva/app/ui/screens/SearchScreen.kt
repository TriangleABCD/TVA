package com.tva.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.tva.app.ui.TvaUiState
import com.tva.app.ui.components.TvaPosterCard
import com.tva.app.voice.TvAudioRecorder
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaFocusCard
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors
import kotlinx.coroutines.delay

/**
 * TV-native two-column Search Screen (zero clunky system IME popups):
 * - Left pane: Query bar, DeepSeek ASR Voice button (triggered via OK key, bypassing TV system Voice key hijack)
 *   with live microphone amplitude meter, and built-in 26-letter + 0-9 grid keyboard.
 * - Right pane: Real-time Pinyin-initial suggestions (e.g. "LLDQ" -> "流浪地球2"), trending hot chips,
 *   AI fuzzy plot search results, 4-column poster results, and compact QR code for mobile voice fallback.
 */
@Composable
fun SearchScreen(
    uiState: TvaUiState,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onFuzzySearch: (String) -> Unit,
    onToggleShortDramaOnly: (Boolean) -> Unit,
    onVoiceWavCaptured: (ByteArray) -> Unit,
    onVoiceError: (String) -> Unit,
    onOpenDetail: (siteKey: String, vodId: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recorder = remember { TvAudioRecorder() }
    val isRecording by recorder.isRecording.collectAsState()
    val micAmplitude by recorder.amplitude.collectAsState()
    val elapsedSec by recorder.elapsedSec.collectAsState()

    val voiceButtonFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { voiceButtonFocus.requestFocus() }
        delay(120L)
        runCatching { voiceButtonFocus.requestFocus() }
    }

    DisposableEffect(Unit) {
        onDispose { recorder.cancel() }
    }

    // Back cancels active recording before leaving search screen
    BackHandler(enabled = isRecording) {
        recorder.cancel()
    }

    fun startRecordingInternal() {
        recorder.start(
            scope = scope,
            maxDurationMs = 15_000L,
            onAutoStopped = { wav ->
                if (wav.size > 44) onVoiceWavCaptured(wav)
            },
            onError = onVoiceError,
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startRecordingInternal()
        } else {
            onVoiceError("未获得电视录音权限，可使用内置首字母键盘或右下角手机扫码语音搜片")
        }
    }

    fun onVoiceButtonClick() {
        if (uiState.transcribingVoice) return
        if (isRecording) {
            val wav = recorder.stopAndGetWav()
            if (wav.size > 44) {
                onVoiceWavCaptured(wav)
            } else {
                onVoiceError("录音时间太短，请按确定键开始说话，说完再按一次确定键")
            }
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            startRecordingInternal()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(TvaColors.BackgroundDeep)
            .padding(horizontal = 36.dp, vertical = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        // LEFT PANE: Built-in TV Keyboard & DeepSeek Voice Search
        Column(
            modifier = Modifier
                .width(418.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(18.dp))
                .background(TvaColors.SurfaceCard)
                .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(18.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Query Display Box (never opens clunky system IME)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(TvaColors.SurfaceDark)
                    .border(
                        1.5.dp,
                        if (isRecording) TvaColors.PruneRed else TvaColors.TvaAmber.copy(alpha = 0.7f),
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    text = uiState.searchQuery.ifBlank { "按字母输入首字母（如 LLDQ）或语音搜片" },
                    style = MaterialTheme.typography.titleMedium,
                    color = if (uiState.searchQuery.isBlank()) TvaColors.TextSecondary else TvaColors.TvaAmberSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Prominent DeepSeek ASR Voice Search Button (OK key trigger, bypasses system Voice key hijack)
            TvaPillButton(
                text = when {
                    uiState.transcribingVoice -> "DeepSeek 正在识别语音…"
                    isRecording -> "正在听 (${elapsedSec}s) · 说完按确定键搜片"
                    else -> "语音搜片（按确定键说话 · DeepSeek）"
                },
                leadingEmoji = if (isRecording) "⏹" else "🎤",
                accent = true,
                onClick = { onVoiceButtonClick() },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(voiceButtonFocus),
            )

            // Live Microphone Amplitude Meter (immediately confirms if TV far-field mic captures voice)
            if (isRecording) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { micAmplitude.coerceIn(0.06f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = TvaColors.TimelineGreen,
                        trackColor = TvaColors.BorderSubtle,
                    )
                    Text(
                        text = "请对着电视直接说出片名或剧情，说完再按一次「确定键」（返回键取消）",
                        style = MaterialTheme.typography.labelMedium,
                        color = TvaColors.TvaAmberSoft,
                    )
                }
            } else if (uiState.voiceStatusText.isNotBlank()) {
                Text(
                    text = uiState.voiceStatusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Quick Edit & Search Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactActionKey(
                    label = "⌫ 退格",
                    onClick = {
                        if (uiState.searchQuery.isNotEmpty()) {
                            onQueryChange(uiState.searchQuery.dropLast(1))
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                CompactActionKey(
                    label = "🗑 清空",
                    onClick = { onQueryChange("") },
                    modifier = Modifier.weight(1f),
                )
                CompactActionKey(
                    label = if (uiState.searching) "搜索中" else "🔍 搜片",
                    accent = true,
                    onClick = { onSearch(uiState.searchQuery) },
                    modifier = Modifier.weight(1.1f),
                )
                CompactActionKey(
                    label = "✨ AI找",
                    onClick = { onFuzzySearch(uiState.searchQuery) },
                    modifier = Modifier.weight(1.1f),
                )
            }

            // 6x6 Built-in 26 Letters + 0-9 TV Grid Keyboard
            val keys = listOf(
                listOf("A", "B", "C", "D", "E", "F"),
                listOf("G", "H", "I", "J", "K", "L"),
                listOf("M", "N", "O", "P", "Q", "R"),
                listOf("S", "T", "U", "V", "W", "X"),
                listOf("Y", "Z", "1", "2", "3", "4"),
                listOf("5", "6", "7", "8", "9", "0"),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                keys.forEach { rowKeys ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        rowKeys.forEach { ch ->
                            TvaFocusCard(
                                onClick = {
                                    if (uiState.searchQuery.length < 24) {
                                        onQueryChange(uiState.searchQuery + ch)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                containerColor = TvaColors.SurfaceDark,
                                focusedScale = 1.08f,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            ) { focused ->
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = ch,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (focused) TvaColors.TvaAmberSoft else TvaColors.TextPrimary,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // RIGHT PANE: Suggestions, Mode Switch, Hot Chips, QR Fallback & Search Results
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (uiState.searchShortDramaOnly) "🔥 搜短剧" else "🔍 搜影视",
                        style = MaterialTheme.typography.headlineMedium,
                        color = TvaColors.TvaAmber,
                        maxLines = 1,
                    )
                    TvaPillButton(
                        text = if (uiState.searchShortDramaOnly) "仅搜短剧（切全部）" else "全部影视（切短剧）",
                        selected = uiState.searchShortDramaOnly,
                        onClick = { onToggleShortDramaOnly(!uiState.searchShortDramaOnly) },
                    )
                }
                Text(
                    text = "返回键回首页",
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            // Real-time Pinyin-initial Suggestions (e.g. LLDQ -> 流浪地球 / 流浪地球2)
            if (uiState.searchSuggestions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "✨ 首字母 / 智能联想（点击直接搜索）",
                        style = MaterialTheme.typography.titleMedium,
                        color = TvaColors.TvaAmberSoft,
                    )
                    val sugRows = uiState.searchSuggestions.take(8).chunked(4)
                    sugRows.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEach { title ->
                                CompactSearchChip(
                                    label = title,
                                    accent = true,
                                    onClick = { onSearch(title) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(4 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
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
                        .padding(14.dp),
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
                    val rows = uiState.searchResults.chunked(4)
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        rows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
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
                                repeat(4 - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }
                }

                else -> {
                    // Trending Hot Search Chips
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (uiState.searchShortDramaOnly) "🔥 热门短剧搜索词" else "🔥 大家都在搜",
                            style = MaterialTheme.typography.titleMedium,
                            color = TvaColors.TextPrimary,
                        )
                        val hotList = if (uiState.searchShortDramaOnly) {
                            listOf("逆袭", "战神", "闪婚", "甜宠", "穿越", "重生", "神豪", "古风")
                        } else {
                            uiState.hotSearchKeywords.take(8)
                        }
                        hotList.chunked(4).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                row.forEach { kw ->
                                    CompactSearchChip(
                                        label = kw,
                                        onClick = { onSearch(kw) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(4 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }

                    // AI Plot Search Examples
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "✨ 忘了片名？试试 AI 凭剧情找片",
                            style = MaterialTheme.typography.titleMedium,
                            color = TvaColors.TvaAmberSoft,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompactSearchChip(
                                label = "✨ 火星种土豆的科幻片",
                                onClick = { onFuzzySearch("男主被困在火星种土豆的电影") },
                                modifier = Modifier.weight(1f),
                            )
                            CompactSearchChip(
                                label = "✨ 东北下岗工人查案悬疑剧",
                                onClick = { onFuzzySearch("东北下岗工人查案的悬疑剧") },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompactSearchChip(
                                label = "✨ 周星驰包租婆功夫电影",
                                onClick = { onFuzzySearch("周星驰有包租婆的功夫电影") },
                                modifier = Modifier.weight(1f),
                            )
                            CompactSearchChip(
                                label = "✨ 穿越回古代经商的爽剧",
                                onClick = { onFuzzySearch("穿越回古代经商逆袭的爽剧") },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    // Mobile QR Voice Search Fallback Card
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(TvaColors.SurfaceCard)
                            .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val bmp = uiState.temPadQrBitmap
                        if (bmp != null) {
                            Box(
                                modifier = Modifier
                                    .size(84.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White)
                                    .padding(4.dp),
                            ) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "手机语音搜片二维码",
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            TvaBadge(text = "📱 手机扫码语音搜片（备用）", color = TvaColors.TvaAmberSoft, bgColor = TvaColors.TvaAmberDim)
                            Text(
                                text = "如果电视麦克风被系统占用，手机扫码用手机输入法语音说片名秒发电视。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TvaColors.TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = uiState.temPadUrl,
                                style = MaterialTheme.typography.labelMedium,
                                color = TvaColors.TvaAmberSoft,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactSearchChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    TvaFocusCard(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        containerColor = if (accent) TvaColors.TvaAmberDim else TvaColors.SurfaceCard,
        focusedScale = 1.04f,
        modifier = modifier.height(42.dp),
    ) { focused ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (focused || accent) TvaColors.TvaAmberSoft else TvaColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CompactActionKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    TvaFocusCard(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        containerColor = if (accent) TvaColors.TvaAmber else TvaColors.SurfaceDark,
        focusedScale = 1.06f,
        modifier = modifier.height(42.dp),
    ) { focused ->
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = when {
                    accent -> TvaColors.TextOnAmber
                    focused -> TvaColors.TvaAmberSoft
                    else -> TvaColors.TextPrimary
                },
                maxLines = 1,
            )
        }
    }
}
