package com.speech.asr.provider

import android.content.Context
import com.speech.asr.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Whisper (OpenAI) ASR Provider
 *
 * 支持两种模式：
 * 1. 端侧推理（whisper.cpp Android binding）
 * 2. OpenAI API 云端调用
 *
 * 端侧模式需要先下载模型文件到本地
 * @see <a href="https://github.com/openai/whisper">Whisper</a>
 */
class WhisperAsrProvider : AsrEngine {

    override val name: String = "Whisper"

    private var config: AsrConfig = AsrConfig()
    private var apiKey: String = ""
    private var modelPath: String = ""
    private var useLocalModel: Boolean = false

    private var listener: AsrListener? = null
    private val _streamFlow = MutableSharedFlow<AsrResult>(extraBufferCapacity = 64)

    override var isInitialized: Boolean = false
        private set

    override var isListening: Boolean = false
        private set

    // Native handle for whisper.cpp
    private var nativeContext: Long = 0

    override suspend fun initialize(context: Context, config: AsrConfig) {
        this.config = config
        this.apiKey = config.extras["apiKey"] as? String ?: ""
        this.modelPath = config.extras["modelPath"] as? String ?: ""
        this.useLocalModel = config.extras["useLocalModel"] as? Boolean ?: false

        if (useLocalModel) {
            if (modelPath.isBlank()) {
                throw AsrException(
                    AsrError(AsrErrorType.CONFIG_ERROR, message = "Local mode requires 'modelPath' in extras")
                )
            }
            val modelFile = File(modelPath)
            if (!modelFile.exists()) {
                throw AsrException(
                    AsrError(AsrErrorType.CONFIG_ERROR, message = "Model file not found: $modelPath")
                )
            }
            nativeContext = nativeInit(modelPath)
            if (nativeContext == 0L) {
                throw AsrException(
                    AsrError(AsrErrorType.CONFIG_ERROR, message = "Failed to initialize whisper.cpp")
                )
            }
        } else {
            if (apiKey.isBlank()) {
                throw AsrException(
                    AsrError(AsrErrorType.CONFIG_ERROR, message = "Cloud mode requires 'apiKey' in extras (OpenAI API key)")
                )
            }
        }

        isInitialized = true
    }

    override fun startListening(listener: AsrListener) {
        this.listener = listener
        listener.onReady()
    }

    /**
     * 对音频数据执行识别
     * @param audioData PCM 16-bit float 音频数据（归一化到 -1.0 ~ 1.0）
     * @param sampleRate 采样率（Whisper 要求 16000Hz）
     */
    suspend fun recognize(audioData: FloatArray, sampleRate: Int = 16000): AsrResult {
        checkInitialized()
        return if (useLocalModel) {
            recognizeLocal(audioData, sampleRate)
        } else {
            recognizeCloud(audioData, sampleRate)
        }
    }

    /**
     * 识别 PCM ByteArray（自动转换为 float）
     */
    suspend fun recognize(audioData: ByteArray, sampleRate: Int = config.sampleRate): AsrResult {
        val floatData = pcm16ToFloat(audioData)
        return recognize(floatData, sampleRate)
    }

    private suspend fun recognizeLocal(audioData: FloatArray, sampleRate: Int): AsrResult {
        return withContext(Dispatchers.Default) {
            val result = nativeFullTranscribe(nativeContext, audioData, sampleRate)
            if (result == null) {
                AsrResult(text = "", confidence = 0f)
            } else {
                parseWhisperLocalResult(result)
            }
        }
    }

    private suspend fun recognizeCloud(audioData: FloatArray, sampleRate: Int): AsrResult {
        return withContext(Dispatchers.IO) {
            // Convert float to WAV bytes
            val wavBytes = floatToWav(audioData, sampleRate)

            val client = OkHttpClient.Builder()
                .connectTimeout(60, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file", "audio.wav",
                    wavBytes.toRequestBody("audio/wav".toMediaType())
                )
                .addFormDataPart("model", config.extras["model"] as? String ?: "whisper-1")
                .addFormDataPart("language", config.language.substringBefore("-"))
                .addFormDataPart("response_format", "verbose_json")
                .build()

            val request = Request.Builder()
                .url("https://api.openai.com/v1/audio/transcriptions")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(body)
                .build()

            val response = client.newCall(request).execute()
            val respBody = response.body?.string() ?: throw AsrException(
                AsrError(AsrErrorType.NETWORK_ERROR, message = "Empty response from Whisper API")
            )

            if (!response.isSuccessful) {
                throw AsrException(
                    AsrError(AsrErrorType.NETWORK_ERROR, message = "Whisper API error ${response.code}: $respBody")
                )
            }

            parseWhisperCloudResult(respBody)
        }
    }

    override fun startStreaming(): Flow<AsrResult> = _streamFlow.asSharedFlow()
    override fun stopListening() { isListening = false }
    override fun cancel() { isListening = false }

    override suspend fun release() {
        if (nativeContext != 0L) {
            nativeFree(nativeContext)
            nativeContext = 0
        }
        isInitialized = false
        listener?.onReleased()
    }

    override suspend fun setLanguage(language: String) {
        config = config.copy(language = language)
    }

    // --- Helper functions ---

    private fun pcm16ToFloat(pcm: ByteArray): FloatArray {
        val floatArray = FloatArray(pcm.size / 2)
        for (i in floatArray.indices) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val sample = (hi shl 8) or lo
            floatArray[i] = sample.toFloat() / 32768.0f
        }
        return floatArray
    }

    private fun floatToWav(samples: FloatArray, sampleRate: Int): ByteArray {
        val pcmBytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = (samples[i] * 32768.0f).toInt().coerceIn(-32768, 32767)
            pcmBytes[i * 2] = (s and 0xFF).toByte()
            pcmBytes[i * 2 + 1] = (s shr 8 and 0xFF).toByte()
        }

        val wav = ByteArray(44 + pcmBytes.size)
        // RIFF header
        "RIFF".toByteArray().copyInto(wav, 0)
        intToBytes(wav.size - 8, wav, 4)
        "WAVE".toByteArray().copyInto(wav, 8)
        "fmt ".toByteArray().copyInto(wav, 12)
        intToBytes(16, wav, 16) // chunk size
        wav[20] = 1; wav[21] = 0 // PCM
        wav[22] = 1; wav[23] = 0 // mono
        intToBytes(sampleRate, wav, 24)
        intToBytes(sampleRate * 2, wav, 28) // byte rate
        wav[32] = 2; wav[33] = 0 // block align
        wav[34] = 16; wav[35] = 0 // bits per sample
        "data".toByteArray().copyInto(wav, 36)
        intToBytes(pcmBytes.size, wav, 40)
        pcmBytes.copyInto(wav, 44)
        return wav
    }

    private fun intToBytes(value: Int, dest: ByteArray, offset: Int) {
        dest[offset] = (value and 0xFF).toByte()
        dest[offset + 1] = (value shr 8 and 0xFF).toByte()
        dest[offset + 2] = (value shr 16 and 0xFF).toByte()
        dest[offset + 3] = (value shr 24 and 0xFF).toByte()
    }

    private fun parseWhisperLocalResult(result: String): AsrResult {
        // whisper.cpp outputs plain text or JSON depending on params
        return AsrResult(text = result.trim(), confidence = 0.8f)
    }

    private fun parseWhisperCloudResult(body: String): AsrResult {
        val json = JSONObject(body)
        val text = json.optString("text", "")
        val language = json.optString("language", "")

        val words = mutableListOf<WordInfo>()
        json.optJSONArray("words")?.let { wordArr ->
            for (i in 0 until wordArr.length()) {
                val w = wordArr.getJSONObject(i)
                words.add(
                    WordInfo(
                        word = w.getString("word"),
                        startTimeMs = (w.optDouble("start", 0.0) * 1000).toLong(),
                        endTimeMs = (w.optDouble("end", 0.0) * 1000).toLong(),
                        confidence = w.optDouble("probability", 0.0).toFloat()
                    )
                )
            }
        }

        return AsrResult(
            text = text.trim(),
            confidence = if (words.isNotEmpty()) words.map { it.confidence }.average().toFloat() else 0.8f,
            isFinal = true,
            words = words
        )
    }

    private fun checkInitialized() {
        if (!isInitialized) throw AsrException(
            AsrError(AsrErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }

    // Native JNI methods (whisper.cpp binding)
    private external fun nativeInit(modelPath: String): Long
    private external fun nativeFullTranscribe(context: Long, samples: FloatArray, sampleRate: Int): String?
    private external fun nativeFree(context: Long)

    companion object {
        init {
            try {
                System.loadLibrary("whisper")
            } catch (e: UnsatisfiedLinkError) {
                // whisper.cpp not available; cloud mode only
            }
        }
    }
}
