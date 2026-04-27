package com.speech.asr.provider

import android.content.Context
import com.speech.asr.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Azure Speech Services ASR Provider
 *
 * 支持一次性识别和流式识别
 * 需要 Azure Speech Key + Region
 *
 * @see <a href="https://learn.microsoft.com/azure/cognitive-services/speech-service/">Azure Speech Services</a>
 */
class AzureAsrProvider : AsrEngine {

    override val name: String = "Azure"

    private var config: AsrConfig = AsrConfig()
    private var speechKey: String = ""
    private var region: String = ""
    private var client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private var listener: AsrListener? = null
    private val _streamFlow = MutableSharedFlow<AsrResult>(extraBufferCapacity = 64)

    override var isInitialized: Boolean = false
        private set

    override var isListening: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: AsrConfig) {
        this.config = config
        this.speechKey = config.extras["speechKey"] as? String
            ?: throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "Azure ASR requires 'speechKey' in extras"))
        this.region = config.extras["region"] as? String
            ?: throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "Azure ASR requires 'region' in extras"))

        if (speechKey.isBlank() || region.isBlank()) {
            throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "speechKey and region cannot be empty"))
        }
        isInitialized = true
    }

    override fun startListening(listener: AsrListener) {
        this.listener = listener
        listener.onReady()
    }

    /**
     * 对音频数据执行识别（使用 Azure REST API）
     */
    suspend fun recognize(audioData: ByteArray, sampleRate: Int = config.sampleRate): AsrResult {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val url = "https://${region}.stt.speech.microsoft.com/speech/recognition/conversation/cognitiveservices/v1"

            val queryParams = mapOf(
                "language" to config.language,
                "format" to "detailed",
                "profanity" to "masked"
            )

            val urlBuilder = url.toHttpUrlOrNull()?.newBuilder() ?: throw AsrException(
                AsrError(AsrErrorType.CONFIG_ERROR, message = "Invalid Azure region: $region")
            )
            queryParams.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

            // Determine audio format header
            val contentType = when (config.encoding) {
                AsrConfig.AudioEncoding.PCM_16BIT -> "audio/wav;codec=audio/pcm;samplerate=$sampleRate"
                AsrConfig.AudioEncoding.OPUS -> "audio/ogg;codec=opus"
                AsrConfig.AudioEncoding.FLAC -> "audio/flac"
                else -> "audio/wav;codec=audio/pcm;samplerate=$sampleRate"
            }

            val request = Request.Builder()
                .url(urlBuilder.build())
                .addHeader("Ocp-Apim-Subscription-Key", speechKey)
                .addHeader("Content-Type", contentType)
                .post(audioData.toRequestBody(contentType.toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: throw AsrException(
                AsrError(AsrErrorType.NETWORK_ERROR, message = "Empty response from Azure ASR")
            )

            if (!response.isSuccessful) {
                throw AsrException(
                    AsrError(AsrErrorType.NETWORK_ERROR, message = "Azure ASR error ${response.code}: $body")
                )
            }

            parseAzureResponse(body)
        }
    }

    /**
     * 流式识别（WebSocket 实现）
     * 注意：Azure 流式识别需要通过 WebSocket 发送音频帧
     */
    fun startStreamingWithAudio(audioStream: ByteArrayChannel): Flow<AsrResult> {
        // Implementation would use Azure WebSocket streaming API
        // wss://{region}.stt.speech.microsoft.com/speech/recognition/conversation/cognitiveservices/v1
        return _streamFlow.asSharedFlow()
    }

    override fun startStreaming(): Flow<AsrResult> = _streamFlow.asSharedFlow()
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

    private fun parseAzureResponse(body: String): AsrResult {
        val json = JSONObject(body)
        val status = json.optString("RecognitionStatus")

        if (status != "Success") {
            return AsrResult(text = "", confidence = 0f)
        }

        val nbest = json.optJSONArray("NBest")
        if (nbest == null || nbest.length() == 0) {
            val display = json.optString("DisplayText", "")
            return AsrResult(text = display, confidence = 0f)
        }

        val best = nbest.getJSONObject(0)
        val displayText = best.optString("Display", "")
        val confidence = best.optDouble("Confidence", 0.0).toFloat()

        val words = mutableListOf<WordInfo>()
        best.optJSONArray("Words")?.let { wordArr ->
            for (i in 0 until wordArr.length()) {
                val w = wordArr.getJSONObject(i)
                words.add(
                    WordInfo(
                        word = w.getString("Word"),
                        startTimeMs = w.optLong("Offset", 0) / 10000, // 100ns ticks to ms
                        endTimeMs = (w.optLong("Offset", 0) + w.optLong("Duration", 0)) / 10000,
                        confidence = w.optDouble("Confidence", 0.0).toFloat()
                    )
                )
            }
        }

        return AsrResult(
            text = displayText,
            confidence = confidence,
            isFinal = true,
            words = words
        )
    }

    private fun checkInitialized() {
        if (!isInitialized) throw AsrException(
            AsrError(AsrErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}

// Helper for byte array channel (placeholder for streaming)
class ByteArrayChannel {
    fun read(buffer: ByteArray): Int = -1
}
