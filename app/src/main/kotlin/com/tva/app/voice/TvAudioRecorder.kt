package com.tva.app.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Pure Android AudioRecord WAV recorder (16kHz, 16-bit PCM, Mono) tailored for TV far-field
 * microphone arrays (e.g., Skyworth 65A28D) and DeepSeek `/v1/tools/asr`.
 * Exposes live RMS volume amplitude so the TV UI gives immediate feedback on whether mic audio is captured.
 */
class TvAudioRecorder {

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _elapsedSec = MutableStateFlow(0)
    val elapsedSec: StateFlow<Int> = _elapsedSec.asStateFlow()

    private var recordJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var pcmBuffer = ByteArrayOutputStream()

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        maxDurationMs: Long = 15_000L,
        onAutoStopped: (ByteArray) -> Unit = {},
        onError: (String) -> Unit = {},
    ) {
        if (_isRecording.value) return

        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
            .coerceAtLeast(SAMPLE_RATE / 2)

        val recorder = createRecorder(MediaRecorder.AudioSource.VOICE_RECOGNITION, minBuf)
            ?: createRecorder(MediaRecorder.AudioSource.MIC, minBuf)

        if (recorder == null) {
            onError("未能打开电视麦克风（可能是系统限制或未授录音权限），可改用右下角手机扫码语音搜片")
            return
        }

        pcmBuffer = ByteArrayOutputStream()
        audioRecord = recorder
        _isRecording.value = true
        _amplitude.value = 0f
        _elapsedSec.value = 0

        recordJob = scope.launch(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val chunk = ShortArray(minBuf / 2)
            var peakRms = 0f
            try {
                recorder.startRecording()
                while (isActive && _isRecording.value) {
                    val readCount = recorder.read(chunk, 0, chunk.size)
                    if (readCount > 0) {
                        // Convert ShortArray to little-endian 16-bit PCM bytes & compute RMS level
                        val bytes = ByteArray(readCount * 2)
                        var sumSq = 0.0
                        for (i in 0 until readCount) {
                            val sample = chunk[i].toInt()
                            bytes[i * 2] = (sample and 0xFF).toByte()
                            bytes[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
                            sumSq += sample * sample
                        }
                        synchronized(pcmBuffer) {
                            pcmBuffer.write(bytes)
                        }
                        val rms = (sqrt(sumSq / readCount) / 8000.0).toFloat().coerceIn(0f, 1f)
                        if (rms > peakRms) peakRms = rms
                        _amplitude.value = rms
                    }
                    val elapsed = System.currentTimeMillis() - startedAt
                    _elapsedSec.value = (elapsed / 1000L).toInt()
                    if (elapsed >= maxDurationMs) {
                        break
                    }
                }
            } catch (e: Exception) {
                onError("录音异常：${e.message ?: "请检查麦克风权限"}")
            } finally {
                val autoTriggered = _isRecording.value && (System.currentTimeMillis() - startedAt >= maxDurationMs)
                val wav = releaseAndBuildWav()
                if (autoTriggered) {
                    onAutoStopped(wav)
                }
            }
        }
    }

    fun stopAndGetWav(): ByteArray {
        _isRecording.value = false
        recordJob?.cancel()
        recordJob = null
        return releaseAndBuildWav()
    }

    fun cancel() {
        _isRecording.value = false
        recordJob?.cancel()
        recordJob = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        synchronized(pcmBuffer) { pcmBuffer.reset() }
        _amplitude.value = 0f
        _elapsedSec.value = 0
    }

    @Synchronized
    private fun releaseAndBuildWav(): ByteArray {
        _isRecording.value = false
        _amplitude.value = 0f
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        val pcm = synchronized(pcmBuffer) {
            val data = pcmBuffer.toByteArray()
            pcmBuffer.reset()
            data
        }
        return if (pcm.isEmpty()) ByteArray(0) else encodePcm16ToWav(pcm, SAMPLE_RATE, channels = 1)
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(audioSource: Int, bufferSize: Int): AudioRecord? = runCatching {
        val rec = AudioRecord(audioSource, SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT, bufferSize * 2)
        if (rec.state == AudioRecord.STATE_INITIALIZED) rec else {
            rec.release()
            null
        }
    }.getOrNull()

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT

        /**
         * Prepends a standard 44-byte RIFF/WAVE header to raw 16-bit little-endian PCM bytes.
         */
        fun encodePcm16ToWav(pcmBytes: ByteArray, sampleRate: Int = 16_000, channels: Int = 1): ByteArray {
            val bitsPerSample = 16
            val byteRate = sampleRate * channels * bitsPerSample / 8
            val blockAlign = channels * bitsPerSample / 8
            val dataSize = pcmBytes.size
            val totalChunkSize = 36 + dataSize

            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(totalChunkSize)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM subchunk1 size
                putShort(1) // PCM format = 1
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign.toShort())
                putShort(bitsPerSample.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataSize)
            }.array()

            val out = ByteArray(44 + dataSize)
            System.arraycopy(header, 0, out, 0, 44)
            System.arraycopy(pcmBytes, 0, out, 44, dataSize)
            return out
        }
    }
}
