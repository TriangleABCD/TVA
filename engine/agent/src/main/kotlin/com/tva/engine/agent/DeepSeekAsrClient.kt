package com.tva.engine.agent

import com.tva.core.model.LlmConfig
import com.tva.core.network.LlmHttpClient
import com.tva.core.network.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cloud Speech-to-Text (ASR) client reusing the user's existing LLM API Key:
 * - Official DeepSeek ASR (`POST {baseUrl}/tools/asr`, multipart `file=speech.wav`, 16-bit PCM WAV)
 * - Automatic fallback to standard OpenAI-compatible `POST {baseUrl}/audio/transcriptions`
 *   for non-DeepSeek providers (e.g. SiliconFlow SenseVoiceSmall / OpenAI Whisper).
 */
@Singleton
class DeepSeekAsrClient @Inject constructor(
    @param:LlmHttpClient private val httpClient: OkHttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun transcribeWav(
        config: LlmConfig,
        wavBytes: ByteArray,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured) { "请先在「手机与AI设置」中填写 DeepSeek API 密钥以使用语音搜片" }
            require(wavBytes.size > 44) { "未录制到有效语音，请靠近电视说话后重试" }
            require(wavBytes.size <= MAX_WAV_BYTES) { "录音时长过长（超过 8MB 上限），请简短说出片名或剧情" }

            val base = config.baseUrl.trimEnd('/')
            val isDeepSeek = base.contains("deepseek", ignoreCase = true)
            val endpoint = if (isDeepSeek) {
                "$base/tools/asr"
            } else {
                "$base/audio/transcriptions"
            }

            val bodyBuilder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    "speech.wav",
                    wavBytes.toRequestBody("audio/wav".toMediaType()),
                )

            if (!isDeepSeek) {
                val model = if (base.contains("siliconflow", ignoreCase = true)) {
                    "FunAudioLLM/SenseVoiceSmall"
                } else {
                    "whisper-1"
                }
                bodyBuilder.addFormDataPart("model", model)
            }

            val req = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer ${config.apiKey}")
                .post(bodyBuilder.build())
                .build()

            val rawResp = withTimeoutOrNull(25_000L) {
                httpClient.executeCancellable(req).use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        error("语音识别接口错误 HTTP ${resp.code}：${text.take(180)}")
                    }
                    text
                }
            } ?: error("语音识别请求超时，请检查网络连接")

            val recognized = parseAsrText(rawResp).trim()
            require(recognized.isNotBlank()) { "没有听清内容，请再说一次" }
            // Strip trailing punctuation often appended by ASR models (e.g. "流浪地球2。" -> "流浪地球2")
            recognized.trimEnd('。', '！', '？', '.', '!', '?', '，', ',')
        }
    }

    internal fun parseAsrText(rawJson: String): String {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) return ""
        if (!trimmed.startsWith("{")) return trimmed
        return runCatching {
            val root = json.parseToJsonElement(trimmed).jsonObject
            root["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
        }.getOrDefault("")
    }

    companion object {
        private const val MAX_WAV_BYTES = 8 * 1024 * 1024
    }
}
