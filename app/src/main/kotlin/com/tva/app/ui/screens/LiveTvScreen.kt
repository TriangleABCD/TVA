package com.tva.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import com.tva.app.ui.TvaUiState
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors
import com.tva.engine.playback.TvaPlayerFactory
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fullscreen IPTV Live TV player designed around the 7-key TV remote standard:
 * - Up / Down: Instant channel zapping (prev / next channel) + EPG OSD banner
 * - OK (Center/Enter) or Left: Left-side Group & Channel Drawer
 * - Menu or Right: Right-side Backup Line Switcher & AI Channel Cleaner Drawer
 * - Back: Closes open drawer -> exits Live TV (zero redundant Back buttons!)
 */
@Composable
fun LiveTvScreen(
    uiState: TvaUiState,
    playerFactory: TvaPlayerFactory,
    onAutoLoadLive: () -> Unit,
    onCleanLiveChannels: () -> Unit,
    onSelectChannel: (channelIndex: Int, lineIndex: Int) -> Unit,
    onRefreshEpg: () -> Unit,
    onShowPill: (icon: String, text: String) -> Unit,
) {
    val channels = uiState.liveChannels
    val groups = uiState.liveGroups
    val currentIndex = uiState.currentLiveChannelIndex.coerceIn(0, (channels.size - 1).coerceAtLeast(0))
    val currentChannel = channels.getOrNull(currentIndex)
    val lines = currentChannel?.lines.orEmpty()
    val currentLineIndex = uiState.currentLiveLineIndex.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
    val currentLine = lines.getOrNull(currentLineIndex)

    if (channels.isEmpty() || currentChannel == null || currentLine == null) {
        val emptyFocusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            runCatching { emptyFocusRequester.requestFocus() }
            delay(150L)
            runCatching { emptyFocusRequester.requestFocus() }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(TvaColors.BackgroundDeep)
                .padding(48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(TvaColors.SurfaceCard)
                    .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(18.dp))
                    .padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "📺 电视直播 · 上下键秒换台",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvaColors.TvaAmber,
                )
                Text(
                    text = "支持 M3U / TXT 直播源、同名频道多线路自动合并、AI 测活去死台、节目单预告（EPG）以及断流自动切换备用线路。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = TvaColors.TextSecondary,
                )
                if (uiState.liveStatusMessage.isNotBlank()) {
                    Text(
                        text = uiState.liveStatusMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvaColors.TvaAmberSoft,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    TvaPillButton(
                        text = if (uiState.loadingLive) "正在加载直播源…" else "一键加载公开直播源",
                        leadingEmoji = "🔍",
                        accent = true,
                        onClick = onAutoLoadLive,
                        modifier = Modifier.focusRequester(emptyFocusRequester),
                    )
                }
                Text(
                    text = "提示：也可在「手机助手 → 电视直播」导入自定义 M3U / TXT 直播源 · 按遥控器返回键回首页",
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                )
            }
        }
        return
    }

    val context = LocalContext.current
    val streamUrl = currentLine.url
    val streamHeaders = remember(currentLine) {
        buildMap {
            if (currentLine.userAgent.isNotBlank()) put("User-Agent", currentLine.userAgent)
            if (currentLine.referer.isNotBlank()) put("Referer", currentLine.referer)
        }
    }

    var isBuffering by remember(streamUrl) { mutableStateOf(true) }
    var isReady by remember(streamUrl) { mutableStateOf(false) }
    var hasRenderedFirstFrame by remember(streamUrl) { mutableStateOf(false) }
    var playbackError by remember(streamUrl) { mutableStateOf<String?>(null) }
    var showChannelDrawer by remember { mutableStateOf(false) }
    var showMenuDrawer by remember { mutableStateOf(false) }
    var osdVersion by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showOsd by remember { mutableStateOf(true) }
    var consumeNextConfirmKeyUp by remember { mutableStateOf(false) }
    val triedLines = remember(currentChannel.id) { mutableSetOf(currentLineIndex) }

    val liveFocusRequester = remember { FocusRequester() }
    val channelDrawerFocusRequester = remember { FocusRequester() }
    val menuDrawerFocusRequester = remember { FocusRequester() }

    fun triggerOsd() {
        showOsd = true
        osdVersion = System.currentTimeMillis()
    }

    fun tryFailoverLine(reason: String): Boolean {
        val nextLineIdx = lines.indices.firstOrNull { it !in triedLines }
        return if (nextLineIdx != null) {
            triedLines += nextLineIdx
            onShowPill("✨", "$reason，已自动切换到 ${lines[nextLineIdx].label}")
            onSelectChannel(currentIndex, nextLineIdx)
            true
        } else {
            false
        }
    }

    LaunchedEffect(currentChannel.id, currentLineIndex) {
        triggerOsd()
    }

    LaunchedEffect(osdVersion) {
        val ver = osdVersion
        delay(4_200L)
        if (osdVersion == ver) {
            showOsd = false
        }
    }

    val exoPlayer = remember(streamUrl) {
        playerFactory.create(context, streamHeaders).apply {
            addListener(
                object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        isBuffering = playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_IDLE
                        isReady = playbackState == Player.STATE_READY
                        if (playbackState == Player.STATE_READY) {
                            playbackError = null
                        }
                        if (playbackState == Player.STATE_ENDED) {
                            isBuffering = false
                            val switched = tryFailoverLine("当前直播线路已中断")
                            if (!switched) {
                                playbackError = "当前频道线路已中断 · 按 ↑/↓ 换台或按菜单键切换/清洗直播源"
                            }
                        }
                    }

                    override fun onRenderedFirstFrame() {
                        hasRenderedFirstFrame = true
                        playbackError = null
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        isBuffering = false
                        isReady = false
                        val switched = tryFailoverLine("当前直播线路异常")
                        if (!switched) {
                            playbackError = "播放失败（${error.errorCodeName}）· 按 ↑/↓ 换台或按菜单键切换/清洗直播源"
                        }
                    }
                },
            )
            setMediaSource(playerFactory.buildMediaSource(streamUrl, streamHeaders))
            prepare()
            playWhenReady = true
        }
    }

    // Stall & no-video-frame watchdog: 10s continuous buffering OR 5s READY with no rendered frame -> auto-failover
    LaunchedEffect(exoPlayer, streamUrl) {
        var stallTicks = 0
        var blackFrameTicks = 0
        while (true) {
            delay(500L)
            if (isBuffering && playbackError == null && exoPlayer.playWhenReady) {
                stallTicks++
                if (stallTicks >= 20) {
                    stallTicks = 0
                    val switched = tryFailoverLine("当前线路持续卡顿")
                    if (!switched) {
                        isBuffering = false
                        playbackError = "当前线路连接超时 · 按 ↑/↓ 换台或按菜单键清洗死台"
                    }
                }
            } else {
                stallTicks = 0
            }

            if (isReady && !hasRenderedFirstFrame && playbackError == null && exoPlayer.playWhenReady) {
                blackFrameTicks++
                if (blackFrameTicks >= 10) {
                    blackFrameTicks = 0
                    val switched = tryFailoverLine("当前线路无视频画面")
                    if (!switched) {
                        playbackError = "该线路无画面（可能编码不支持或流已失效）· 按 ↑/↓ 换台或按菜单键清洗死台"
                    }
                }
            } else {
                blackFrameTicks = 0
            }
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose { exoPlayer.release() }
    }

    // Back key closes open drawer first; when no drawer is open, system Back returns to Home cleanly!
    BackHandler(enabled = showChannelDrawer || showMenuDrawer) {
        showChannelDrawer = false
        showMenuDrawer = false
    }

    // Focus handoff between fullscreen player, channel drawer, and menu drawer
    LaunchedEffect(showChannelDrawer, showMenuDrawer, streamUrl) {
        delay(60L)
        when {
            showChannelDrawer -> runCatching { channelDrawerFocusRequester.requestFocus() }
            showMenuDrawer -> runCatching { menuDrawerFocusRequester.requestFocus() }
            else -> runCatching { liveFocusRequester.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                val isConfirmKey = event.key == Key.DirectionCenter ||
                    event.key == Key.Enter ||
                    event.key == Key.NumPadEnter

                if (event.type == KeyEventType.KeyUp) {
                    if (consumeNextConfirmKeyUp && isConfirmKey) {
                        consumeNextConfirmKeyUp = false
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                if (showMenuDrawer) {
                    if (event.key == Key.Menu) {
                        showMenuDrawer = false
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (showChannelDrawer) {
                    if (event.key == Key.Menu) {
                        showChannelDrawer = false
                        showMenuDrawer = true
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }

                when (event.key) {
                    Key.DirectionUp -> {
                        val prev = if (currentIndex > 0) currentIndex - 1 else channels.lastIndex
                        onSelectChannel(prev, 0)
                        true
                    }

                    Key.DirectionDown -> {
                        val next = (currentIndex + 1) % channels.size
                        onSelectChannel(next, 0)
                        true
                    }

                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        consumeNextConfirmKeyUp = true
                        showChannelDrawer = true
                        true
                    }

                    Key.DirectionLeft -> {
                        showChannelDrawer = true
                        true
                    }

                    Key.Menu, Key.DirectionRight -> {
                        showMenuDrawer = true
                        true
                    }

                    else -> false
                }
            },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    keepScreenOn = true
                    isFocusable = false
                    isFocusableInTouchMode = false
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) {
                    view.player = exoPlayer
                }
            },
            onRelease = { view ->
                view.player = null
            },
        )

        // Fullscreen focus anchor when no drawer is open
        if (!showChannelDrawer && !showMenuDrawer) {
            LaunchedEffect(Unit) {
                runCatching { liveFocusRequester.requestFocus() }
                delay(150L)
                runCatching { liveFocusRequester.requestFocus() }
                delay(600L)
                runCatching { liveFocusRequester.requestFocus() }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(liveFocusRequester)
                    .focusable()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { showChannelDrawer = true })
                    },
            )
        }

        if (isBuffering && playbackError == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(color = TvaColors.TvaAmber)
                Text(
                    text = "正在缓冲 ${currentChannel.name} (${currentLine.label})…",
                    style = MaterialTheme.typography.titleMedium,
                    color = TvaColors.TextPrimary,
                )
            }
        }

        playbackError?.let { err ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(TvaColors.SurfaceGlass)
                    .border(1.dp, TvaColors.PruneRed, RoundedCornerShape(14.dp))
                    .padding(horizontal = 24.dp, vertical = 18.dp),
            ) {
                Text(text = "⚠ $err", style = MaterialTheme.typography.titleMedium, color = TvaColors.PruneRed)
            }
        }

        // Bottom-left Live Channel & EPG OSD Banner (auto-hides after 4.2s)
        AnimatedVisibility(
            visible = showOsd && !showChannelDrawer && !showMenuDrawer,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 48.dp, vertical = 34.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.65f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(TvaColors.SurfaceGlass)
                    .border(1.2.dp, TvaColors.TvaAmber.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 22.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TvaBadge(
                        text = "#${currentIndex + 1}",
                        color = TvaColors.TextOnAmber,
                        bgColor = TvaColors.TvaAmber,
                    )
                    Text(
                        text = currentChannel.name,
                        style = MaterialTheme.typography.headlineMedium,
                        color = TvaColors.TextPrimary,
                    )
                    TvaBadge(
                        text = currentChannel.groupName,
                        color = TvaColors.TvaAmberSoft,
                        bgColor = TvaColors.TvaAmberDim,
                    )
                    TvaBadge(
                        text = "${currentLine.label} (${currentLineIndex + 1}/${lines.size})",
                        color = TvaColors.TimelineGreen,
                        bgColor = TvaColors.TimelineGreenDim,
                    )
                }

                val curEpg = uiState.currentLiveEpg?.current
                val nextEpg = uiState.currentLiveEpg?.next
                if (curEpg != null) {
                    Text(
                        text = "正在播出：${curEpg.title} (${formatClock(curEpg.startEpochMs)}-${formatClock(curEpg.endEpochMs)})",
                        style = MaterialTheme.typography.bodyLarge,
                        color = TvaColors.TvaAmberSoft,
                    )
                }
                if (nextEpg != null) {
                    Text(
                        text = "即将播出：${nextEpg.title} (${formatClock(nextEpg.startEpochMs)})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvaColors.TextSecondary,
                    )
                }
                Text(
                    text = "↑/↓ 换台 · 确定/← 频道列表 · 菜单/→ 换线与清洗死台 · 返回退出",
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                )
            }
        }

        // Left-side Translucent Channel & Group Drawer
        AnimatedVisibility(
            visible = showChannelDrawer,
            enter = slideInHorizontally { -it } + fadeIn(),
            exit = slideOutHorizontally { -it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .fillMaxWidth(0.48f),
        ) {
            var selectedGroupIdx by remember(groups, currentChannel.groupName) {
                mutableIntStateOf(
                    groups.indexOfFirst { it.name == currentChannel.groupName }.coerceAtLeast(0),
                )
            }
            val visibleChannels = groups.getOrNull(selectedGroupIdx)?.channels.orEmpty()

            LaunchedEffect(Unit) {
                runCatching { channelDrawerFocusRequester.requestFocus() }
                delay(80L)
                runCatching { channelDrawerFocusRequester.requestFocus() }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TvaColors.SurfaceGlass)
                    .border(1.5.dp, TvaColors.TvaAmber.copy(alpha = 0.6f))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "📺 频道列表 (${channels.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = TvaColors.TvaAmber,
                    )
                    Text(
                        text = "按返回键关闭",
                        style = MaterialTheme.typography.labelMedium,
                        color = TvaColors.TextSecondary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Group column
                    LazyColumn(
                        modifier = Modifier
                            .width(155.dp)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(groups) { gIdx, grp ->
                            TvaPillButton(
                                text = "${grp.name} (${grp.channels.size})",
                                selected = gIdx == selectedGroupIdx,
                                accent = gIdx == selectedGroupIdx,
                                onClick = { selectedGroupIdx = gIdx },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    // Channel column
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(visibleChannels) { cIdx, ch ->
                            val globalIdx = channels.indexOfFirst { it.id == ch.id }.coerceAtLeast(0)
                            val isCurrent = ch.id == currentChannel.id
                            TvaPillButton(
                                text = "${ch.name} · ${ch.lines.size}线",
                                leadingEmoji = if (isCurrent) "▶" else null,
                                selected = isCurrent,
                                accent = isCurrent,
                                onClick = {
                                    showChannelDrawer = false
                                    onSelectChannel(globalIdx, 0)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (isCurrent || (cIdx == 0 && visibleChannels.none { it.id == currentChannel.id })) {
                                            Modifier.focusRequester(channelDrawerFocusRequester)
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
        }

        // Right-side Live Controls, Backup Line Switcher & AI Cleaner Drawer (Menu / Right key)
        AnimatedVisibility(
            visible = showMenuDrawer,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(0.36f),
        ) {
            LaunchedEffect(Unit) {
                runCatching { menuDrawerFocusRequester.requestFocus() }
                delay(80L)
                runCatching { menuDrawerFocusRequester.requestFocus() }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TvaColors.SurfaceGlass)
                    .border(1.5.dp, TvaColors.TvaAmber.copy(alpha = 0.6f))
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "⚙ 直播换线与维护",
                        style = MaterialTheme.typography.titleLarge,
                        color = TvaColors.TvaAmber,
                    )
                    Text(
                        text = "返回/菜单键关闭",
                        style = MaterialTheme.typography.labelMedium,
                        color = TvaColors.TextSecondary,
                    )
                }

                Text(
                    text = "${currentChannel.name} · 共 ${lines.size} 条可用线路",
                    style = MaterialTheme.typography.titleMedium,
                    color = TvaColors.TextPrimary,
                )

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(lines) { lIdx, line ->
                        val latencyTag = if (line.latencyMs > 0L) " · ${line.latencyMs}ms" else ""
                        TvaPillButton(
                            text = "${line.label}$latencyTag",
                            leadingEmoji = if (lIdx == currentLineIndex) "▶" else "📡",
                            selected = lIdx == currentLineIndex,
                            accent = lIdx == currentLineIndex,
                            onClick = {
                                showMenuDrawer = false
                                onSelectChannel(currentIndex, lIdx)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (lIdx == currentLineIndex) Modifier.focusRequester(menuDrawerFocusRequester) else Modifier),
                        )
                    }
                }

                if (uiState.liveStatusMessage.isNotBlank()) {
                    Text(
                        text = uiState.liveStatusMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = TvaColors.TvaAmberSoft,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvaPillButton(
                        text = if (uiState.cleaningLive) "正在测活清洗死台…" else "测活去死台（智能清洗）",
                        leadingEmoji = "🩺",
                        accent = true,
                        onClick = onCleanLiveChannels,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TvaPillButton(
                        text = if (uiState.loadingLive) "正在更新直播源…" else "重新拉取公开直播源",
                        leadingEmoji = "🔍",
                        onClick = onAutoLoadLive,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TvaPillButton(
                        text = "刷新当前节目单 (EPG)",
                        leadingEmoji = "🗓",
                        onClick = {
                            onRefreshEpg()
                            showMenuDrawer = false
                            triggerOsd()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

private fun formatClock(epochMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.US).format(Date(epochMs))
