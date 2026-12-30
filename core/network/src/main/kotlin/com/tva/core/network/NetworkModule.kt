package com.tva.core.network

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ProbeHttpClient

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class LlmHttpClient

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; TVA Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    @Provides
    @Singleton
    fun provideDefaultOkHttpClient(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val req = if (original.header("User-Agent") == null) {
                    original.newBuilder()
                        .header("User-Agent", DEFAULT_USER_AGENT)
                        .build()
                } else {
                    original
                }
                chain.proceed(req)
            }
            .build()

    @Provides
    @Singleton
    @ProbeHttpClient
    fun provideProbeOkHttpClient(base: OkHttpClient): OkHttpClient =
        base.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()

    @Provides
    @Singleton
    @LlmHttpClient
    fun provideLlmOkHttpClient(base: OkHttpClient): OkHttpClient =
        base.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
}
