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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import com.tva.app.ui.ActivePlaybackSession
import com.tva.app.ui.TvaUiState
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors
import com.tva.core.model.SubtitleCue
import com.tva.engine.playback.SrtParser
import com.tva.engine.playback.TvaPlayerFactory
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(
    uiState: TvaUiState,
    session: ActivePlaybackSession,
    playerFactory: TvaPlayerFactory,
    onSwitchEpisode: (groupIndex: Int, episodeIndex: Int, keepPositionMs: Long) -> Unit,
    onReportPosition: (positionMs: Long) -> Unit,
    onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onToggleCompanionDrawer: (Boolean) -> Unit,
    onAskCompanion: (question: String, positionMs: Long) -> Unit,
    onToggleSubtitleDisplay: () -> Unit,
    onCycleSubtitle: () -> Unit,
    onSearchSubtitles: () -> Unit,
    onAdjustSubtitleOffset: (deltaMs: Long) -> Unit,
    onTranslateSubtitles: (positionMs: Long) -> Unit,
    onToggleBilingual: () -> Unit,
    onToggleAdSkip: () -> Unit,
    onShowPill: (icon: String, text: String) -> Unit,
) {
    val context = LocalContext.current
    val streamUrl = session.currentEpisode?.url.orEmpty()
    val episodeLabel = session.currentEpisode?.name.orEmpty()

    var isBuffering by remember(streamUrl) { mutableStateOf(true) }
    var isPlaying by remember(streamUrl) { mutableStateOf(true) }
    var playbackError by remember(streamUrl) { mutableStateOf<String?>(null) }
    var showOverlay by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var currentPosMs by remember { mutableLongStateOf(session.resumePositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var activeCue by remember { mutableStateOf<SubtitleCue?>(null) }

    // Mini HUD for seek / play-pause visual feedback
    var miniHudText by remember { mutableStateOf<String?>(null) }
    var miniHudVersion by remember { mutableLongStateOf(0L) }
    var pendingSeekTargetMs by remember(streamUrl) { mutableLongStateOf(-1L) }
    var lastSeekAtMs by remember(streamUrl) { mutableLongStateOf(0L) }
    var consumeNextConfirmKeyUp by remember { mutableStateOf(false) }

    // Explicit TV focus anchors so D-pad keys ALWAYS reach the active layer
    val playerFocusRequester = remember { FocusRequester() }
    val overlayFocusRequester = remember { FocusRequester() }
    val companionFocusRequester = remember { FocusRequester() }
    val errorRetryFocusRequester = remember { FocusRequester() }

    val triedGroups = remember(session.vodId, session.episodeIndex) { mutableSetOf(session.groupIndex) }
    var adSkipUndoReturnMs by remember { mutableStateOf<Long?>(null) }
    var adSkipUndoExpireAt by remember { mutableLongStateOf(0L) }
    val skippedAdStarts = remember(streamUrl) { mutableSetOf<Long>() }

    fun triggerMiniHud(text: String) {
        miniHudText = text
        miniHudVersion = System.currentTimeMillis()
    }

    LaunchedEffect(miniHudVersion) {
        if (miniHudVersion > 0L) {
            val ver = miniHudVersion
            delay(2_800L)
            if (miniHudVersion == ver) {
                miniHudText = null
            }
        }
    }

    fun tryAutoSwitchBackup(currentPositionMs: Long, reason: String): Boolean {
        val nextIdx = session.playGroups.indices.firstOrNull { idx ->
            idx !in triedGroups && !session.playGroups[idx].pruned
        } ?: session.playGroups.indices.firstOrNull { it !in triedGroups }
        return if (nextIdx != null) {
            triedGroups += nextIdx
            val nextFlag = session.playGroups[nextIdx].flag
            onShowPill("✨", "$reason，已自动切换到「$nextFlag」并续播")
            onSwitchEpisode(nextIdx, session.episodeIndex, currentPositionMs)
            true
        } else {
            false
        }
    }

    val exoPlayer = remember(streamUrl) {
        playerFactory.create(context).apply {
            addListener(
                object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        isBuffering = playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_IDLE
                        if (playbackState == Player.STATE_READY && duration > 0L) {
                            durationMs = duration
                        }
                        if (playbackState == Player.STATE_ENDED) {
                            val totalEps = session.currentGroup?.episodes?.size ?: 0
                            if (session.episodeIndex + 1 < totalEps) {
                                onShowPill("⏭", "本集结束，自动连播下一集")
                                onSwitchEpisode(session.groupIndex, session.episodeIndex + 1, 0L)
                            }
                        }
                    }

                    override fun onIsPlayingChanged(playing: Boolean) {
                        isPlaying = playing
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        isBuffering = false
                        val switched = tryAutoSwitchBackup(currentPosition, "当前线路异常")
                        if (!switched) {
                            playbackError = "播放失败 (${error.errorCodeName})：${error.localizedMessage ?: "请按上下键切换线路"}"
                        }
                    }
                },
            )
            if (streamUrl.isNotBlank()) {
                setMediaItem(playerFactory.buildMediaItem(streamUrl))
                prepare()
                if (session.resumePositionMs > 3_000L) {
                    seekTo(session.resumePositionMs)
                }
                playWhenReady = true
            }
        }
    }

    // Re-acquire D-pad focus cleanly on every UI layer transition!
    LaunchedEffect(showOverlay, uiState.companionDrawerOpen, playbackError, streamUrl) {
        delay(60L)
        when {
            uiState.companionDrawerOpen -> runCatching { companionFocusRequester.requestFocus() }
            showOverlay -> runCatching { overlayFocusRequester.requestFocus() }
            playbackError != null -> runCatching { errorRetryFocusRequester.requestFocus() }
            else -> runCatching { playerFocusRequester.requestFocus() }
        }
    }

    // Pause video automatically when Spoiler-Free Companion Drawer opens
    LaunchedEffect(uiState.companionDrawerOpen) {
        if (uiState.companionDrawerOpen && exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
    }

    // Back key handling priority: 1) Ad-skip undo (5s) -> 2) Close Companion Drawer -> 3) Close Control Drawer
    BackHandler(enabled = adSkipUndoReturnMs != null && System.currentTimeMillis() < adSkipUndoExpireAt) {
        val backTarget = adSkipUndoReturnMs
        adSkipUndoReturnMs = null
        if (backTarget != null) {
            exoPlayer.seekTo(backTarget)
            onShowPill("↩", "已为您跳回刚才的片段")
        }
    }
    BackHandler(enabled = uiState.companionDrawerOpen) {
        onToggleCompanionDrawer(false)
        exoPlayer.play()
    }
    BackHandler(enabled = showOverlay && !uiState.companionDrawerOpen) {
        showOverlay = false
    }

    // 250ms playback ticker: position, subtitle sync, ad-skip, stall watchdog, periodic progress save
    LaunchedEffect(
        exoPlayer,
        uiState.loadedSubtitles,
        uiState.subtitleOffsetMs,
        uiState.adSkipIntervals,
        uiState.adSkipEnabled,
    ) {
        var bufferingTicks = 0
        var saveCounter = 0
        while (true) {
            delay(250L)
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            currentPosMs = pos
            if (dur > 0L) durationMs = dur
            onReportPosition(pos)

            activeCue = if (uiState.loadedSubtitles.isNotEmpty()) {
                val syncedPos = (pos + uiState.subtitleOffsetMs).coerceAtLeast(0L)
                SrtParser.findActiveCue(uiState.loadedSubtitles, syncedPos)
            } else {
                null
            }

            if (uiState.adSkipEnabled && exoPlayer.isPlaying && uiState.adSkipIntervals.isNotEmpty()) {
                val hit = uiState.adSkipIntervals.firstOrNull { interval ->
                    pos in interval.startMs until (interval.endMs - 1_000L) && interval.startMs !in skippedAdStarts
                }
                if (hit != null) {
                    skippedAdStarts += hit.startMs
                    adSkipUndoReturnMs = pos
                    adSkipUndoExpireAt = System.currentTimeMillis() + 6_000L
                    exoPlayer.seekTo(hit.endMs)
                    val sec = ((hit.endMs - hit.startMs) / 1000L).coerceAtLeast(1L)
                    onShowPill("⏭", "已跳过 ${sec} 秒${hit.reason}（5秒内按返回键可回看）")
                }
            }

            if (isBuffering && playbackError == null && exoPlayer.playWhenReady) {
                bufferingTicks++
                if (bufferingTicks >= 48) {
                    bufferingTicks = 0
                    tryAutoSwitchBackup(pos, "当前线路持续卡顿")
                }
            } else {
                bufferingTicks = 0
            }

            saveCounter++
            if (saveCounter >= 40) {
                saveCounter = 0
                if (dur > 0L) {
                    onSaveProgress(pos, dur)
                }
            }
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            if (exoPlayer.duration > 0L) {
                onSaveProgress(exoPlayer.currentPosition, exoPlayer.duration)
            }
            exoPlayer.release()
        }
    }

    fun seekByDelta(deltaMs: Long) {
        val now = System.currentTimeMillis()
        val basePos = if (pendingSeekTargetMs >= 0L && now - lastSeekAtMs < 1_200L) {
            pendingSeekTargetMs
        } else {
            exoPlayer.currentPosition.coerceAtLeast(0L)
        }
        val knownDur = exoPlayer.duration.takeIf { it > 0L } ?: durationMs.takeIf { it > 0L }
        val rawTarget = (basePos + deltaMs).coerceAtLeast(0L)
        val target = if (knownDur != null) rawTarget.coerceAtMost(knownDur) else rawTarget
        pendingSeekTargetMs = target
        lastSeekAtMs = now
        exoPlayer.seekTo(target)
        currentPosMs = target
        val durSuffix = if (knownDur != null && knownDur > 0L) " / ${formatPlayerTime(knownDur)}" else ""
        val secLabel = kotlin.math.abs(deltaMs / 1000L)
        val prefix = if (deltaMs >= 0L) "⏩ 快进 ${secLabel} 秒" else "⏪ 快退 ${secLabel} 秒"
        triggerMiniHud("$prefix · ${formatPlayerTime(target)}$durSuffix")
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                val isConfirmKey = event.key == Key.DirectionCenter ||
                    event.key == Key.Enter ||
                    event.key == Key.NumPadEnter

                // Swallow the matching KeyUp when KeyDown just opened the overlay,
                // so the newly focused overlay button never gets accidentally clicked.
                if (event.type == KeyEventType.KeyUp) {
                    if (consumeNextConfirmKeyUp && isConfirmKey) {
                        consumeNextConfirmKeyUp = false
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                // While companion drawer is open, let Compose focus navigate drawer buttons normally.
                if (uiState.companionDrawerOpen) return@onPreviewKeyEvent false

                // While control overlay is open, let Compose focus navigate overlay controls normally,
                // except Menu key toggles overlay closed.
                if (showOverlay) {
                    if (event.key == Key.Menu) {
                        showOverlay = false
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }

                // While playback error dialog is visible, allow Up/Down/Menu to open full overlay,
                // and let Left/Right/Enter operate the Retry / Switch Line buttons.
                if (playbackError != null) {
                    return@onPreviewKeyEvent when (event.key) {
                        Key.Menu, Key.DirectionDown, Key.DirectionUp -> {
                            showOverlay = true
                            true
                        }
                        else -> false
                    }
                }

                when (event.key) {
                    Key.Menu, Key.DirectionDown, Key.DirectionUp -> {
                        showOverlay = true
                        true
                    }

                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        consumeNextConfirmKeyUp = true
                        showOverlay = true
                        true
                    }

                    Key.DirectionRight, Key.MediaFastForward -> {
                        seekByDelta(15_000L)
                        true
                    }

                    Key.DirectionLeft, Key.MediaRewind -> {
                        seekByDelta(-15_000L)
                        true
                    }

                    Key.Spacebar, Key.MediaPlayPause -> {
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                            triggerMiniHud("⏸ 已暂停 · 按 确定 / ↑ / ↓ 打开菜单")
                        } else {
                            exoPlayer.play()
                            triggerMiniHud("▶ 继续播放 · ${formatPlayerTime(exoPlayer.currentPosition)}")
                        }
                        true
                    }

                    else -> false
                }
            },
    ) {
        // Non-focusable video surface so legacy View never steals D-pad focus from Compose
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

        // Fullscreen invisible focus catcher (active whenever overlay, error dialog & companion drawer are closed)
        if (!showOverlay && !uiState.companionDrawerOpen && playbackError == null) {
            LaunchedEffect(Unit) {
                // Acquire immediately on mount, and re-assert after NavHost transition settles
                runCatching { playerFocusRequester.requestFocus() }
                delay(150L)
                runCatching { playerFocusRequester.requestFocus() }
                delay(650L)
                runCatching { playerFocusRequester.requestFocus() }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(playerFocusRequester)
                    .focusable()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { showOverlay = true })
                    },
            )
        }

        // Mini Seek / Pause Progress HUD (bottom center, auto-hides after 2.8s)
        AnimatedVisibility(
            visible = miniHudText != null && !showOverlay && !uiState.companionDrawerOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 72.dp, vertical = 32.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.7f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(TvaColors.SurfaceGlass)
                    .border(1.dp, TvaColors.TvaAmber.copy(alpha = 0.75f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = miniHudText.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    color = TvaColors.TextPrimary,
                )
                if (durationMs > 0L) {
                    val progress = (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = TvaColors.TvaAmber,
                        trackColor = TvaColors.BorderSubtle,
                    )
                }
            }
        }

        // Big-Screen Bilingual Subtitle Overlay (hidden by default on auto-mount to avoid overlapping hardcoded subs)
        val cue = activeCue
        if (cue != null && uiState.subtitleDisplayEnabled && !uiState.companionDrawerOpen) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        horizontal = 72.dp,
                        vertical = when {
                            showOverlay -> 230.dp
                            miniHudText != null -> 126.dp
                            else -> 44.dp
                        },
                    )
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val zh = cue.translatedText?.trim().orEmpty()
                if (zh.isNotBlank()) {
                    Text(
                        text = zh,
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    if (uiState.bilingualSubtitleEnabled && zh != cue.text.trim()) {
                        Text(
                            text = cue.text.trim(),
                            style = MaterialTheme.typography.titleMedium,
                            color = TvaColors.TvaAmberSoft.copy(alpha = 0.9f),
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    Text(
                        text = cue.text.trim(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        if (isBuffering && playbackError == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = TvaColors.TvaAmber)
                Text(
                    text = "正在连接播放线路…",
                    style = MaterialTheme.typography.titleMedium,
                    color = TvaColors.TextPrimary,
                )
            }
        }

        playbackError?.let { err ->
            LaunchedEffect(err) {
                runCatching { errorRetryFocusRequester.requestFocus() }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(TvaColors.SurfaceGlass)
                    .border(1.dp, TvaColors.PruneRed, RoundedCornerShape(14.dp))
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(text = "⚠ $err", style = MaterialTheme.typography.titleMedium, color = TvaColors.PruneRed)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvaPillButton(
                        text = "重试播放",
                        leadingEmoji = "🔄",
                        accent = true,
                        onClick = {
                            playbackError = null
                            isBuffering = true
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        },
                        modifier = Modifier.focusRequester(errorRetryFocusRequester),
                    )
                    if (session.playGroups.size > 1) {
                        TvaPillButton(text = "切换备用线路", leadingEmoji = "✨", onClick = {
                            val nextGroup = (session.groupIndex + 1) % session.playGroups.size
                            onSwitchEpisode(nextGroup, session.episodeIndex, exoPlayer.currentPosition)
                        })
                    }
                }
            }
        }

        // Control Overlay (Top Header + Bottom Drawer)
        AnimatedVisibility(
            visible = showOverlay && !uiState.companionDrawerOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            LaunchedEffect(Unit) {
                runCatching { overlayFocusRequester.requestFocus() }
                delay(80L)
                runCatching { overlayFocusRequester.requestFocus() }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopStart)
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 36.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TvaBadge(text = "正在播放", color = TvaColors.TvaAmberSoft, bgColor = TvaColors.TvaAmberDim)
                        Text(
                            text = "${session.title} ${if (episodeLabel.isNotBlank()) "· $episodeLabel" else ""} · ${formatPlayerTime(currentPosMs)} / ${formatPlayerTime(durationMs)}",
                            style = MaterialTheme.typography.titleMedium,
                            color = TvaColors.TextPrimary,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TvaPillButton(
                            text = if (isPlaying) "暂停" else "播放",
                            leadingEmoji = if (isPlaying) "⏸" else "▶",
                            onClick = {
                                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            },
                            modifier = Modifier.focusRequester(overlayFocusRequester),
                        )
                        TvaPillButton(
                            text = "AI 伴看问答",
                            leadingEmoji = "🛡",
                            accent = true,
                            onClick = {
                                showOverlay = false
                                onToggleCompanionDrawer(true)
                            },
                        )
                        Text(
                            text = "返回键收起/退出 · 菜单键开关",
                            style = MaterialTheme.typography.labelMedium,
                            color = TvaColors.TextSecondary,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomStart)
                        .background(TvaColors.SurfaceGlass)
                        .border(1.dp, TvaColors.BorderSubtle)
                        .padding(horizontal = 36.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Progress bar inside overlay
                    if (durationMs > 0L) {
                        val progress = (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = TvaColors.TvaAmber,
                            trackColor = TvaColors.BorderSubtle,
                        )
                    }

                    // Quick Seek + Ad Skip Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("控制", style = MaterialTheme.typography.labelLarge, color = TvaColors.TvaAmberSoft)
                        TvaPillButton(text = "快退 30s", leadingEmoji = "⏪", onClick = {
                            val target = (exoPlayer.currentPosition - 30_000L).coerceAtLeast(0L)
                            exoPlayer.seekTo(target)
                            currentPosMs = target
                        })
                        TvaPillButton(text = "快进 30s", leadingEmoji = "⏩", onClick = {
                            val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: (exoPlayer.currentPosition + 30_000L)
                            val target = (exoPlayer.currentPosition + 30_000L).coerceAtMost(maxDur)
                            exoPlayer.seekTo(target)
                            currentPosMs = target
                        })
                        TvaPillButton(
                            text = if (uiState.adSkipEnabled) "跳过中插广告：开" else "跳过中插广告：关",
                            leadingEmoji = "⏭",
                            selected = uiState.adSkipEnabled,
                            onClick = onToggleAdSkip,
                        )
                    }

                    // Auto Subtitle Controls Row (Display toggle, Candidate Switcher, AI Bilingual Polish, Offset)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("字幕", style = MaterialTheme.typography.labelLarge, color = TvaColors.TvaAmberSoft)
                        val displayLabel = when {
                            uiState.searchingSubtitles -> "正在搜字幕…"
                            uiState.subtitleDisplayEnabled -> {
                                val src = uiState.subtitleSourceLabel.ifBlank { "已挂载" }
                                "外挂字幕：开 · $src"
                            }
                            uiState.loadedSubtitles.isNotEmpty() -> {
                                val cnt = uiState.subtitleCandidates.size.coerceAtLeast(1)
                                "外挂字幕：关 (已备${cnt}份)"
                            }
                            else -> "自动搜字幕"
                        }
                        TvaPillButton(
                            text = displayLabel,
                            leadingEmoji = if (uiState.subtitleDisplayEnabled) "💬" else "👁",
                            selected = uiState.subtitleDisplayEnabled,
                            accent = uiState.subtitleDisplayEnabled,
                            onClick = onToggleSubtitleDisplay,
                        )
                        if (uiState.subtitleCandidates.size > 1) {
                            val curNum = (uiState.activeSubtitleIndex + 1).coerceAtLeast(1)
                            TvaPillButton(
                                text = "切字幕 ($curNum/${uiState.subtitleCandidates.size})",
                                leadingEmoji = "🔄",
                                onClick = onCycleSubtitle,
                            )
                        } else if (!uiState.searchingSubtitles && uiState.loadedSubtitles.isEmpty()) {
                            TvaPillButton(
                                text = "重新检索",
                                leadingEmoji = "🔍",
                                onClick = onSearchSubtitles,
                            )
                        }
                        TvaPillButton(
                            text = if (uiState.translatingSubtitles) uiState.subtitleTranslationProgress else "AI 双语精翻",
                            leadingEmoji = "✨",
                            onClick = { onTranslateSubtitles(currentPosMs) },
                        )
                        if (uiState.subtitleDisplayEnabled && uiState.loadedSubtitles.isNotEmpty()) {
                            TvaPillButton(
                                text = if (uiState.bilingualSubtitleEnabled) "双语" else "仅中文",
                                onClick = onToggleBilingual,
                            )
                            val offsetTag = if (uiState.subtitleOffsetMs != 0L) {
                                val sec = uiState.subtitleOffsetMs / 1000.0
                                " (${if (uiState.subtitleOffsetMs > 0) "+" else ""}%.1fs)".format(sec)
                            } else {
                                ""
                            }
                            TvaPillButton(
                                text = "提前0.5s$offsetTag",
                                leadingEmoji = "⏱",
                                onClick = { onAdjustSubtitleOffset(-500L) },
                            )
                            TvaPillButton(
                                text = "延后0.5s",
                                leadingEmoji = "⏱",
                                onClick = { onAdjustSubtitleOffset(500L) },
                            )
                        }
                    }

                    // Playback Speed
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("倍速", style = MaterialTheme.typography.labelLarge, color = TvaColors.TextSecondary)
                        listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { rate ->
                            TvaPillButton(
                                text = "${rate}x",
                                selected = speed == rate,
                                accent = speed == rate,
                                onClick = {
                                    speed = rate
                                    exoPlayer.playbackParameters = PlaybackParameters(rate)
                                    onShowPill("⚡", "已切换至 ${rate}x 倍速")
                                },
                            )
                        }
                    }

                    // Line Switcher
                    if (session.playGroups.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("线路", style = MaterialTheme.typography.labelLarge, color = TvaColors.TextSecondary)
                            session.playGroups.forEachIndexed { idx, group ->
                                TvaPillButton(
                                    text = if (group.pruned) "⚠ ${group.flag}" else "✨ ${group.flag}",
                                    selected = idx == session.groupIndex,
                                    accent = idx == session.groupIndex,
                                    onClick = {
                                        showOverlay = false
                                        onShowPill("✨", "正在切换至线路：${group.flag}")
                                        onSwitchEpisode(idx, session.episodeIndex, exoPlayer.currentPosition)
                                    },
                                )
                            }
                        }
                    }

                    // Episode Switcher
                    val episodes = session.currentGroup?.episodes.orEmpty()
                    if (episodes.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("选集", style = MaterialTheme.typography.labelLarge, color = TvaColors.TextSecondary)
                            episodes.forEachIndexed { idx, ep ->
                                TvaPillButton(
                                    text = ep.name,
                                    selected = idx == session.episodeIndex,
                                    accent = idx == session.episodeIndex,
                                    onClick = {
                                        showOverlay = false
                                        onSwitchEpisode(session.groupIndex, idx, 0L)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // L3 Right-Side 38% Translucent Glass "防剧透伴看抽屉"
        AnimatedVisibility(
            visible = uiState.companionDrawerOpen,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(0.38f),
        ) {
            LaunchedEffect(Unit) {
                runCatching { companionFocusRequester.requestFocus() }
                delay(80L)
                runCatching { companionFocusRequester.requestFocus() }
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TvaColors.SurfaceGlass)
                    .border(1.5.dp, TvaColors.TvaAmber.copy(alpha = 0.65f))
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "✨ AI 伴看助手",
                        style = MaterialTheme.typography.titleLarge,
                        color = TvaColors.TvaAmber,
                    )
                    Text(
                        text = "按返回键继续观看",
                        style = MaterialTheme.typography.labelMedium,
                        color = TvaColors.TextSecondary,
                    )
                }

                Text(
                    text = "${session.title} ${if (episodeLabel.isNotBlank()) "· $episodeLabel" else ""} · ${formatPlayerTime(currentPosMs)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextSecondary,
                )

                TvaBadge(
                    text = "🛡 防剧透保护已开启 · 仅回答当前进度之前的内容",
                    color = TvaColors.TimelineGreen,
                    bgColor = TvaColors.TimelineGreenDim,
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val presets = listOf(
                        "📖" to "30秒回顾前情（不剧透）",
                        "👥" to "梳理主要人物和关系",
                        "💬" to "解释刚才的台词或背景梗",
                    )
                    presets.forEachIndexed { idx, (emoji, prompt) ->
                        TvaPillButton(
                            text = prompt,
                            leadingEmoji = emoji,
                            onClick = { onAskCompanion(prompt, currentPosMs) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (idx == 0) Modifier.focusRequester(companionFocusRequester) else Modifier),
                        )
                    }
                }

                Text(
                    text = "想问更具体的问题？手机打开「手机助手 → AI观影」直接发问题，答案同步显示在这里。",
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                )

                if (uiState.companionAsking) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        CircularProgressIndicator(color = TvaColors.TvaAmber)
                        Text("AI 正在整理防剧透回答…", color = TvaColors.TvaAmberSoft)
                    }
                } else {
                    uiState.companionAnswer?.let { qa ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(TvaColors.SurfaceCard)
                                .border(1.dp, TvaColors.BorderSubtle, RoundedCornerShape(12.dp))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "问：${qa.question}",
                                style = MaterialTheme.typography.labelLarge,
                                color = TvaColors.TvaAmberSoft,
                            )
                            Text(
                                text = qa.answer,
                                style = MaterialTheme.typography.bodyLarge,
                                color = TvaColors.TextPrimary,
                            )
                            if (qa.followUpChips.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                qa.followUpChips.forEach { chip ->
                                    TvaPillButton(
                                        text = chip,
                                        leadingEmoji = "↳",
                                        onClick = { onAskCompanion(chip, currentPosMs) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatPlayerTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hour = totalSec / 3600L
    val min = (totalSec % 3600L) / 60L
    val sec = totalSec % 60L
    return if (hour > 0L) "%02d:%02d:%02d".format(hour, min, sec) else "%02d:%02d".format(min, sec)
}
