package com.tva.engine.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TvaPlayerFactory @Inject constructor(
    private val okHttpClient: OkHttpClient,
) {
    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        customHeaders: Map<String, String> = emptyMap(),
    ): ExoPlayer {
        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient).apply {
            if (customHeaders.isNotEmpty()) {
                setDefaultRequestProperties(customHeaders)
            }
        }
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    fun buildMediaItem(url: String): MediaItem = MediaItem.fromUri(url)
}
