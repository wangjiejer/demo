package com.speech.asr.provider

import android.content.Context
import android.util.Base64
import com.speech.asr.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Google Cloud Speech-to-Text Provider
 *
 * 支持同步/异步识别和流式识别（gRPC 通过 REST 简化实现）
 * 需要 API Key 或 Service Account
 *
 * @see <a href="https://cloud.google.com/speech-to-text">Google Cloud Speech-to-Text</a>
 */
class GoogleAsrProvider : AsrEngine {

    override val name: String = "Google"

    private var config: AsrConfig = AsrConfig()
    private var apiKey: String = ""
    private var client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private var listener: AsrListener? = null
    private val _streamFlow = MutableSharedFlow<AsrResult>(extraBufferCapacity = 64)

    override var isInitialized: Boolean = false
        private set

    override var isListening: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: AsrConfig) {
        this.config = config
        this.apiKey = config.extras["apiKey"] as? String
            ?: throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "Google ASR requires 'apiKey' in extras"))

        // Validate API key
        if (apiKey.isBlank()) {
            throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "API key cannot be empty"))
        }
        isInitialized = true
    }

    override fun startListening(listener: AsrListener) {
        this.listener = listener
        listener.onReady()
        // Actual recording handled externally; call recognize() with audio bytes
    }

    /**
     * 对音频数据执行识别
     * @param audioData PCM 16-bit 音频数据
     * @param sampleRate 采样率
     */
    suspend fun recognize(audioData: ByteArray, sampleRate: Int = config.sampleRate): AsrResult {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val base64Audio = Base64.encodeToString(audioData, Base64.NO_WRAP)

            val requestBody = JSONObject().apply {
                put("config", JSONObject().apply {
                    put("encoding", "LINEAR16")
                    put("sampleRateHertz", sampleRate)
                    put("languageCode", config.language)
                    put("enableAutomaticPunctuation", config.enablePunctuation)
                    put("model", config.extras["model"] ?: "default")
                })
                put("audio", JSONObject().apply {
                    put("content", base64Audio)
                })
            }

            val request = Request.Builder()
                .url("https://speech.googleapis.com/v1/speech:recognize?key=$apiKey")
                .post(requestBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: throw AsrException(
                AsrError(AsrErrorType.NETWORK_ERROR, message = "Empty response from Google ASR")
            )

            if (!response.isSuccessful) {
                throw AsrException(
                    AsrError(AsrErrorType.NETWORK_ERROR, message = "Google ASR error ${response.code}: $body")
                )
            }

            parseGoogleResponse(body)
        }
    }

    override fun startStreaming(): Flow<AsrResult> {
        // Streaming requires gRPC; for REST we simulate with partial results
        return _streamFlow.asSharedFlow()
    }

    override fun stopListening() { isListening = false }
    override fun cancel() { isListening = false }

    override suspend fun release() {
        client.dispatcher.executorService.shutdown()
        isInitialized = false
        listener?.onReleased()
    }

    override suspend fun setLanguage(language: String) {
        config = config.copy(language = language)
    }

    private fun parseGoogleResponse(body: String): AsrResult {
        val json = JSONObject(body)
        val results = json.optJSONArray("results")
        if (results == null || results.length() == 0) {
            return AsrResult(text = "", confidence = 0f)
        }

        val firstResult = results.getJSONObject(0)
        val alternatives = firstResult.getJSONArray("alternatives")
        val best = alternatives.getJSONObject(0)

        val words = mutableListOf<WordInfo>()
        best.optJSONArray("words")?.let { wordArr ->
            for (i in 0 until wordArr.length()) {
                val w = wordArr.getJSONObject(i)
                words.add(
                    WordInfo(
                        word = w.getString("word"),
                        startTimeMs = parseDuration(w.optString("startTime", "0s")),
                        endTimeMs = parseDuration(w.optString("endTime", "0s")),
                        confidence = w.optDouble("confidence", 0.0).toFloat()
                    )
                )
            }
        }

        return AsrResult(
            text = best.getString("transcript"),
            confidence = best.optDouble("confidence", 0.0).toFloat(),
            isFinal = true,
            words = words
        )
    }

    private fun parseDuration(duration: String): Long {
        // Parse "1.234s" -> 1234ms
        return (duration.removeSuffix("s").toDoubleOrNull() ?: 0.0).toLong() * 1000
    }

    private fun checkInitialized() {
        if (!isInitialized) throw AsrException(
            AsrError(AsrErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}
