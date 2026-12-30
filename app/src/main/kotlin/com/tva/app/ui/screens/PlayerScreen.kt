package com.tva.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import com.tva.app.ui.ActivePlaybackSession
import com.tva.core.designsystem.components.TvaBadge
import com.tva.core.designsystem.components.TvaPillButton
import com.tva.core.designsystem.theme.TvaColors
import com.tva.engine.playback.TvaPlayerFactory
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(
    session: ActivePlaybackSession,
    playerFactory: TvaPlayerFactory,
    onSwitchEpisode: (groupIndex: Int, episodeIndex: Int, keepPositionMs: Long) -> Unit,
    onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onShowPill: (icon: String, text: String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val streamUrl = session.currentEpisode?.url.orEmpty()
    val episodeLabel = session.currentEpisode?.name.orEmpty()

    var isBuffering by remember(streamUrl) { mutableStateOf(true) }
    var playbackError by remember(streamUrl) { mutableStateOf<String?>(null) }
    var showOverlay by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1.0f) }

    BackHandler(enabled = showOverlay) {
        showOverlay = false
    }

    val exoPlayer = remember(streamUrl) {
        playerFactory.create(context).apply {
            addListener(
                object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        isBuffering = playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_IDLE
                        if (playbackState == Player.STATE_ENDED) {
                            val totalEps = session.currentGroup?.episodes?.size ?: 0
                            if (session.episodeIndex + 1 < totalEps) {
                                onShowPill("⏭", "本集结束，自动连播下一集")
                                onSwitchEpisode(session.groupIndex, session.episodeIndex + 1, 0L)
                            }
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        isBuffering = false
                        playbackError = "播放失败 (${error.errorCodeName})：${error.localizedMessage ?: "可按向下键切换备用线路"}"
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

    // Periodic watch progress saver every 10s
    LaunchedEffect(exoPlayer) {
        while (true) {
            delay(10_000L)
            if (exoPlayer.duration > 0L) {
                onSaveProgress(exoPlayer.currentPosition, exoPlayer.duration)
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (showOverlay) return@onPreviewKeyEvent false

                when (event.key) {
                    Key.Menu, Key.DirectionDown, Key.DirectionUp -> {
                        showOverlay = true
                        true
                    }

                    Key.DirectionRight -> {
                        val target = (exoPlayer.currentPosition + 15_000L).coerceAtMost(exoPlayer.duration.coerceAtLeast(0L))
                        exoPlayer.seekTo(target)
                        onShowPill("⏩", "快进 15 秒")
                        true
                    }

                    Key.DirectionLeft -> {
                        val target = (exoPlayer.currentPosition - 15_000L).coerceAtLeast(0L)
                        exoPlayer.seekTo(target)
                        onShowPill("⏪", "快退 15 秒")
                        true
                    }

                    Key.DirectionCenter, Key.Enter -> {
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                            onShowPill("⏸", "已暂停（按上下键打开选集/线路/倍速）")
                        } else {
                            exoPlayer.play()
                            onShowPill("▶", "继续播放")
                        }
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
                }
            },
        )

        if (isBuffering && playbackError == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = TvaColors.TvaAmber)
                Text(
                    text = "正在连接媒体流…",
                    style = MaterialTheme.typography.titleMedium,
                    color = TvaColors.TextPrimary,
                )
            }
        }

        playbackError?.let { err ->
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
                    TvaPillButton(text = "重试播放", leadingEmoji = "🔄", accent = true, onClick = {
                        playbackError = null
                        isBuffering = true
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    })
                    if (session.playGroups.size > 1) {
                        TvaPillButton(text = "切下一条备用线", leadingEmoji = "✨", onClick = {
                            val nextGroup = (session.groupIndex + 1) % session.playGroups.size
                            onSwitchEpisode(nextGroup, session.episodeIndex, exoPlayer.currentPosition)
                        })
                    }
                }
            }
        }

        // Top Bar & Bottom TVA Control Drawer (shown on Menu/Up/Down or initially)
        AnimatedVisibility(
            visible = showOverlay,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopStart)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 36.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TvaBadge(text = "TVA PLAYER", color = TvaColors.TvaAmberSoft, bgColor = TvaColors.TvaAmberDim)
                        Text(
                            text = "${session.title} ${if (episodeLabel.isNotBlank()) "· $episodeLabel" else ""}",
                            style = MaterialTheme.typography.titleMedium,
                            color = TvaColors.TextPrimary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvaPillButton(text = "收起面板", onClick = { showOverlay = false })
                        TvaPillButton(text = "退出播放", leadingEmoji = "←", onClick = onBack)
                    }
                }

                // Bottom TVA Control Drawer: Speed + Play Line Switch + Episode Switch
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomStart)
                        .background(TvaColors.SurfaceGlass)
                        .border(1.dp, TvaColors.BorderSubtle)
                        .padding(horizontal = 36.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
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
                                        onShowPill("✨", "正在无缝切换至线路：${group.flag}")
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
    }
}
