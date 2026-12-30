package com.tva.app

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.tva.companion.tempad.TemPadServer
import dagger.hilt.android.HiltAndroidApp
import okhttp3.OkHttpClient
import javax.inject.Inject

@HiltAndroidApp
class TvaApplication : Application(), SingletonImageLoader.Factory {

    @Inject
    lateinit var temPadServer: TemPadServer

    @Inject
    lateinit var okHttpClient: OkHttpClient

    override fun onCreate() {
        super.onCreate()
        temPadServer.startIfNeeded()
    }

    override fun onTerminate() {
        temPadServer.stop()
        super.onTerminate()
    }

    /**
     * Low-RAM Android TV box (2GB) optimized Coil image pool:
     * caps RAM bitmap cache at 15% of app heap and disk cache at 64 MB,
     * sharing TVA's tuned OkHttp connection pool to prevent OOM on large poster grids.
     */
    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("tva_poster_cache"))
                    .maxSizeBytes(64L * 1024L * 1024L)
                    .build()
            }
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { okHttpClient }))
            }
            .crossfade(true)
            .build()
}
