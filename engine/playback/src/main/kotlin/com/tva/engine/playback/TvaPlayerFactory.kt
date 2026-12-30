package com.tva.engine.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hardened Media3 ExoPlayer factory tuned for real Android TV boxes and Chinese CMS HLS streams:
 * - Tolerates heavy #EXT-X-DISCONTINUITY ad-spliced MPEG-TS playlists (FLAG_DETECT_ACCESS_UNITS | FLAG_ALLOW_NON_IDR_KEYFRAMES)
 * - Uses SeekParameters.CLOSEST_SYNC so D-pad fast-forward/rewind lands immediately on nearest keyframe without deadlocking
 * - Enables decoder fallback (hardware -> software) to prevent TV SoC MediaCodec stalls on discontinuity seeks
 * - Balanced streaming LoadControl for fast startup and rebuffer recovery
 */
@Singleton
class TvaPlayerFactory @Inject constructor(
    private val okHttpClient: OkHttpClient,
) {
    private val streamingClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        customHeaders: Map<String, String> = emptyMap(),
    ): ExoPlayer {
        val dataSourceFactory = OkHttpDataSource.Factory(streamingClient).apply {
            if (customHeaders.isNotEmpty()) {
                setDefaultRequestProperties(customHeaders)
            }
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 45_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)

        val defaultFactory = DefaultMediaSourceFactory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(/* minimumLoadableRetryCount = */ 4))

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(defaultFactory)
            .setLoadControl(loadControl)
            .setSeekParameters(SeekParameters.CLOSEST_SYNC)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    /**
     * Builds a MediaSource explicitly hardened for Chinese CMS HLS streams with dense
     * `#EXT-X-DISCONTINUITY` boundaries and non-IDR MPEG-TS segments, falling back cleanly
     * to DefaultMediaSourceFactory for MP4 / MKV / DASH / RTSP streams.
     */
    @OptIn(UnstableApi::class)
    fun buildMediaSource(
        url: String,
        customHeaders: Map<String, String> = emptyMap(),
    ): MediaSource {
        val dataSourceFactory = OkHttpDataSource.Factory(streamingClient).apply {
            if (customHeaders.isNotEmpty()) {
                setDefaultRequestProperties(customHeaders)
            }
        }
        val mediaItem = buildMediaItem(url)
        val isHls = url.contains(".m3u8", ignoreCase = true) ||
            url.contains("/hls/", ignoreCase = true)

        return if (isHls) {
            val hlsExtractorFactory = DefaultHlsExtractorFactory(
                DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or
                    DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES,
                /* exposeCea608WhenMissingDeclarations = */ true,
            )
            HlsMediaSource.Factory(dataSourceFactory)
                .setExtractorFactory(hlsExtractorFactory)
                .setAllowChunklessPreparation(true)
                .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(4))
                .createMediaSource(mediaItem)
        } else {
            DefaultMediaSourceFactory(dataSourceFactory)
                .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(4))
                .createMediaSource(mediaItem)
        }
    }

    fun buildMediaItem(url: String): MediaItem = MediaItem.fromUri(url)
}
