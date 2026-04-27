package com.speech.wakeup.provider

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.speech.wakeup.core.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 基于 VAD (Voice Activity Detection) + 关键词匹配的自定义唤醒词 Provider
 *
 * 不依赖第三方唤醒词引擎，适用于以下场景：
 * - 需要完全自定义唤醒词逻辑
 * - 使用自训练的关键词模型
 * - 作为其他唤醒方案的补充
 *
 * 工作原理：
 * 1. VAD 检测语音活动
 * 2. 检测到语音后，将音频帧送入关键词检测器
 * 3. 关键词匹配成功后触发唤醒回调
 *
 * 注意：这是一个简化实现，生产环境建议使用：
 * - TensorFlow Lite 自训练关键词模型
 * - 或将音频帧发送到 ASR 引擎做关键词匹配
 */
class CustomWakeupProvider : WakeupEngine {

    override val name: String = "Custom"

    companion object {
        private const val TAG = "CustomWakeup"
        private const val VAD_THRESHOLD = 0.015f // RMS threshold for voice detection
        private const val MIN_SPEECH_FRAMES = 10
        private const val MAX_SPEECH_FRAMES = 200
        private const val SILENCE_FRAMES = 15
    }

    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null
    private val isRecording = AtomicBoolean(false)

    private var config: WakeupConfig = WakeupConfig()
    private var listener: WakeupListener? = null
    private var lastWakeupTime: Long = 0

    // Keyword detector callback - can be set to custom implementation
    var keywordDetector: KeywordDetector? = null

    override var isInitialized: Boolean = false
        private set

    override var isListening: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: WakeupConfig) {
        this.config = config

        // Initialize default keyword detector if not set
        if (keywordDetector == null) {
            keywordDetector = SimpleKeywordDetector(config.wakeWords)
        }

        isInitialized = true
    }

    override fun startListening(listener: WakeupListener) {
        if (!isInitialized) {
            listener.onError(WakeupError(WakeupErrorType.CONFIG_ERROR, message = "Engine not initialized"))
            return
        }

        this.listener = listener

        val sampleRate = config.sampleRate
        val frameSize = (sampleRate * 0.03).toInt() // 30ms frames

        val bufferSize = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(frameSize * 2)

        try {
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: SecurityException) {
            listener.onError(WakeupError(WakeupErrorType.PERMISSION_ERROR, message = "Microphone permission denied", cause = e))
            return
        }

        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            listener.onError(WakeupError(WakeupErrorType.AUDIO_ERROR, message = "AudioRecord init failed"))
            return
        }

        isRecording.set(true)
        audioRecord?.startRecording()
        isListening = true
        listener.onListening()

        recordingThread = Thread {
            val buffer = ShortArray(frameSize)
            var speechFrameCount = 0
            var silenceFrameCount = 0
            var isSpeaking = false
            val speechBuffer = mutableListOf<Short>()

            while (isRecording.get()) {
                val read = audioRecord?.read(buffer, 0, frameSize) ?: -1
                if (read <= 0) continue

                val rms = calculateRMS(buffer, read)
                listener.onRmsChanged(rms)

                if (rms > VAD_THRESHOLD) {
                    // Voice detected
                    if (!isSpeaking) {
                        isSpeaking = true
                        speechBuffer.clear()
                        speechFrameCount = 0
                        silenceFrameCount = 0
                    }
                    speechBuffer.addAll(buffer.take(read))
                    speechFrameCount++
                    silenceFrameCount = 0
                } else {
                    // Silence
                    if (isSpeaking) {
                        silenceFrameCount++
                        if (silenceFrameCount >= SILENCE_FRAMES || speechFrameCount >= MAX_SPEECH_FRAMES) {
                            // End of speech segment
                            isSpeaking = false

                            if (speechFrameCount >= MIN_SPEECH_FRAMES) {
                                // Enough speech to check for keyword
                                val audioData = speechBuffer.toShortArray()
                                val detected = keywordDetector?.detect(audioData, config.sampleRate)

                                if (detected != null) {
                                    val currentTime = System.currentTimeMillis()
                                    if (currentTime - lastWakeupTime > config.cooldownMs) {
                                        lastWakeupTime = currentTime
                                        listener.onWakeup(
                                            WakeupResult(
                                                wakeWord = detected,
                                                confidence = 0.8f,
                                                timestampMs = currentTime
                                            )
                                        )
                                    }
                                }
                            }

                            speechBuffer.clear()
                            speechFrameCount = 0
                            silenceFrameCount = 0
                        }
                    }
                }
            }
        }.apply {
            name = "custom-wakeup-recording"
            isDaemon = true
            start()
        }
    }

    override fun stopListening() {
        isRecording.set(false)
        recordingThread?.join(1000)
        recordingThread = null

        try {
            audioRecord?.stop()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "AudioRecord stop error: ${e.message}")
        }
        audioRecord?.release()
        audioRecord = null

        isListening = false
        listener?.onStopped()
    }

    override suspend fun release() {
        stopListening()
        isInitialized = false
        listener?.onReleased()
    }

    override suspend fun updateWakeWords(wakeWords: List<String>) {
        config = config.copy(wakeWords = wakeWords)
        keywordDetector = SimpleKeywordDetector(wakeWords)
    }

    override suspend fun updateSensitivity(sensitivity: Float) {
        config = config.copy(sensitivity = sensitivity)
    }

    override fun getSupportedWakeWords(): List<String> {
        return config.wakeWords
    }

    private fun calculateRMS(buffer: ShortArray, length: Int): Float {
        var sum = 0.0
        for (i in 0 until length) {
            sum += buffer[i].toDouble() * buffer[i].toDouble()
        }
        return sqrt(sum / length).toFloat() / Short.MAX_VALUE
    }
}

/**
 * 关键词检测器接口
 */
interface KeywordDetector {
    /**
     * 检测音频中是否包含关键词
     * @param audio PCM 16-bit 音频数据
     * @param sampleRate 采样率
     * @return 检测到的关键词，null 表示未检测到
     */
    fun detect(audio: ShortArray, sampleRate: Int): String?
}

/**
 * 简单关键词检测器（基于能量和过零率的启发式方法）
 *
 * 注意：这是一个占位实现。生产环境应使用：
 * - TFLite 自训练关键词模型
 * - 或接入 ASR 引擎做文本匹配
 */
class SimpleKeywordDetector(
    private val keywords: List<String>
) : KeywordDetector {

    override fun detect(audio: ShortArray, sampleRate: Int): String? {
        // Simplified: check audio characteristics
        // In production, replace with actual keyword model inference

        val durationMs = (audio.size.toFloat() / sampleRate * 1000).toLong()

        // Heuristic: keywords typically last 0.5s ~ 2s
        if (durationMs < 300 || durationMs > 3000) return null

        // Check energy pattern
        val rms = calculateRMS(audio)
        if (rms < 0.02f) return null

        // For demo: return first keyword if audio characteristics match
        // In production: use TFLite model or ASR-based matching
        return keywords.firstOrNull()
    }

    private fun calculateRMS(audio: ShortArray): Float {
        var sum = 0.0
        for (sample in audio) {
            sum += sample.toDouble() * sample.toDouble()
        }
        return sqrt(sum / audio.size).toFloat() / Short.MAX_VALUE
    }
}
