package com.speech.wakeup.provider

import ai.picovoice.porcupine.Porcupine
import ai.picovoice.porcupine.PorcupineException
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

/**
 * 基于 Picovoice Porcupine 的唤醒词检测 Provider
 *
 * Porcupine 是目前最优秀的端侧唤醒词引擎之一：
 * - 极低功耗，适合 24/7 监听
 * - 高精度，误唤醒率极低
 * - 支持自定义唤醒词
 * - 完全端侧处理，无需网络
 *
 * 需要 Picovoice Access Key
 * @see <a href="https://picovoice.ai/platform/porcupine/">Porcupine</a>
 */
class PorcupineWakeupProvider : WakeupEngine {

    override val name: String = "Porcupine"

    companion object {
        private const val TAG = "PorcupineWakeup"
    }

    private var porcupine: Porcupine? = null
    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null
    private val isRecording = AtomicBoolean(false)

    private var config: WakeupConfig = WakeupConfig()
    private var accessKey: String = ""
    private var keywordPaths: Array<String> = emptyArray()
    private var sensitivities: FloatArray = floatArrayOf()

    private var listener: WakeupListener? = null
    private var lastWakeupTime: Long = 0

    override var isInitialized: Boolean = false
        private set

    override var isListening: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: WakeupConfig) {
        this.config = config
        this.accessKey = config.extras["accessKey"] as? String
            ?: throw WakeupException(
                WakeupError(WakeupErrorType.CONFIG_ERROR, message = "Porcupine requires 'accessKey' in extras")
            )

        // Check built-in keywords or use custom keyword paths
        this.keywordPaths = (config.extras["keywordPaths"] as? Array<String>) ?: emptyArray()
        this.sensitivities = (config.extras["sensitivities"] as? FloatArray)
            ?: FloatArray(config.wakeWords.size) { config.sensitivity }

        // If no custom keyword paths, use built-in keywords
        if (keywordPaths.isEmpty()) {
            resolveBuiltInKeywords(config.wakeWords)
        }

        try {
            porcupine = Porcupine.Builder()
                .setAccessKey(accessKey)
                .setKeywordPaths(keywordPaths)
                .setSensitivities(sensitivities)
                .build(context)

            isInitialized = true
            Log.i(TAG, "Porcupine initialized with ${keywordPaths.size} keywords")
        } catch (e: PorcupineException) {
            throw WakeupException(
                WakeupError(WakeupErrorType.MODEL_ERROR, message = "Porcupine init failed: ${e.message}", cause = e)
            )
        }
    }

    override fun startListening(listener: WakeupListener) {
        if (!isInitialized || porcupine == null) {
            listener.onError(WakeupError(WakeupErrorType.CONFIG_ERROR, message = "Engine not initialized"))
            return
        }

        this.listener = listener

        val sampleRate = porcupine!!.sampleRate
        val frameLength = porcupine!!.frameLength

        val bufferSize = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(frameLength * 2)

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
            val buffer = ShortArray(frameLength)
            while (isRecording.get()) {
                val read = audioRecord?.read(buffer, 0, frameLength) ?: -1
                if (read > 0) {
                    try {
                        val keywordIndex = porcupine!!.process(buffer)
                        if (keywordIndex >= 0) {
                            val currentTime = System.currentTimeMillis()
                            if (currentTime - lastWakeupTime > config.cooldownMs) {
                                lastWakeupTime = currentTime
                                val wakeWord = config.wakeWords.getOrElse(keywordIndex) { "unknown" }
                                listener.onWakeup(
                                    WakeupResult(
                                        wakeWord = wakeWord,
                                        confidence = 1.0f, // Porcupine doesn't provide confidence
                                        timestampMs = currentTime
                                    )
                                )
                            }
                        }
                    } catch (e: PorcupineException) {
                        listener.onError(
                            WakeupError(WakeupErrorType.UNKNOWN, message = "Process error: ${e.message}", cause = e)
                        )
                    }
                }
            }
        }.apply {
            name = "porcupine-recording"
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
        try {
            porcupine?.delete()
        } catch (e: Exception) {
            Log.w(TAG, "Porcupine delete error: ${e.message}")
        }
        porcupine = null
        isInitialized = false
        listener?.onReleased()
    }

    override suspend fun updateWakeWords(wakeWords: List<String>) {
        val wasListening = isListening
        if (wasListening) stopListening()

        // Reinitialize with new keywords
        resolveBuiltInKeywords(wakeWords)
        porcupine?.delete()

        try {
            porcupine = Porcupine.Builder()
                .setAccessKey(accessKey)
                .setKeywordPaths(keywordPaths)
                .setSensitivities(FloatArray(wakeWords.size) { config.sensitivity })
                .build(null) // context not needed for re-init
        } catch (e: PorcupineException) {
            throw WakeupException(
                WakeupError(WakeupErrorType.MODEL_ERROR, message = "Failed to update keywords: ${e.message}", cause = e)
            )
        }

        if (wasListening) {
            startListening(listener!!)
        }
    }

    override suspend fun updateSensitivity(sensitivity: Float) {
        config = config.copy(sensitivity = sensitivity)
        // Porcupine doesn't support runtime sensitivity changes; need to reinitialize
    }

    override fun getSupportedWakeWords(): List<String> {
        return listOf(
            "Alexa", "Americano", "Blueberry", "Bumblebee",
            "Computer", "Grapefruit", "Grasshopper", "Hey Google",
            "Hey Siri", "Jarvis", "Okay Google", "Picovoice",
            "Porcupine", "Terminator", "Victoria"
        )
    }

    private fun resolveBuiltInKeywords(wakeWords: List<String>) {
        val builtinKeywords = Porcupine.BuiltInKeyword.entries
        val resolved = mutableListOf<String>()
        val resolvedSensitivities = mutableListOf<Float>()

        for ((index, word) in wakeWords.withIndex()) {
            val builtin = builtinKeywords.find {
                it.name.equals(word, ignoreCase = true) ||
                it.name.lowercase().contains(word.lowercase())
            }
            if (builtin != null) {
                resolved.add(builtin.name)
                resolvedSensitivities.add(config.sensitivity)
            } else {
                // Treat as custom keyword path
                resolved.add(word)
                resolvedSensitivities.add(config.sensitivity)
            }
        }

        keywordPaths = resolved.toTypedArray()
        sensitivities = resolvedSensitivities.toFloatArray()
    }
}
