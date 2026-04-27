package com.speech.asr.provider

import android.content.Context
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
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 百度语音识别 Provider
 *
 * 支持 REST API 识别
 * 需要 Baidu API Key + Secret Key
 *
 * @see <a href="https://ai.baidu.com/tech/speech">百度语音技术</a>
 */
class BaiduAsrProvider : AsrEngine {

    override val name: String = "Baidu"

    private var config: AsrConfig = AsrConfig()
    private var apiKey: String = ""
    private var secretKey: String = ""
    private var accessToken: String = ""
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
            ?: throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "Baidu ASR requires 'apiKey'"))
        this.secretKey = config.extras["secretKey"] as? String
            ?: throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "Baidu ASR requires 'secretKey'"))

        this.accessToken = fetchAccessToken()
        isInitialized = true
    }

    override fun startListening(listener: AsrListener) {
        this.listener = listener
        listener.onReady()
    }

    /**
     * 对音频数据执行识别
     * @param audioData PCM 16-bit 16kHz 音频数据
     */
    suspend fun recognize(audioData: ByteArray): AsrResult {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val audioBase64 = Base64.getEncoder().encodeToString(audioData)

            val requestBody = JSONObject().apply {
                put("format", "pcm")
                put("rate", config.sampleRate)
                put("channel", 1)
                put("cuid", "speech_android_sdk")
                put("token", accessToken)
                put("speech", audioBase64)
                put("len", audioData.size)
                put("dev_pid", getDevPid())
                if (config.enablePunctuation) {
                    put("punc", 1)
                }
            }

            val request = Request.Builder()
                .url("https://vop.baidu.com/server_api")
                .post(requestBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: throw AsrException(
                AsrError(AsrErrorType.NETWORK_ERROR, message = "Empty response from Baidu ASR")
            )

            if (!response.isSuccessful) {
                throw AsrException(
                    AsrError(AsrErrorType.NETWORK_ERROR, message = "Baidu ASR error ${response.code}: $body")
                )
            }

            parseBaiduResponse(body)
        }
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

    private suspend fun fetchAccessToken(): String {
        return withContext(Dispatchers.IO) {
            val url = "https://aip.baidubce.com/oauth/2.0/token" +
                    "?grant_type=client_credentials&client_id=$apiKey&client_secret=$secretKey"

            val request = Request.Builder().url(url).post("".toRequestBody()).build()
            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: throw AsrException(
                AsrError(AsrErrorType.NETWORK_ERROR, message = "Failed to fetch Baidu access token")
            )

            val json = JSONObject(body)
            json.optString("access_token", "")
        }
    }

    private fun getDevPid(): Int {
        return when {
            config.language.startsWith("zh") -> 15372 // 普通话+英语
            config.language.startsWith("en") -> 1737  // 英语
            config.language.startsWith("ja") -> 1736  // 日语
            else -> 15372
        }
    }

    private fun parseBaiduResponse(body: String): AsrResult {
        val json = JSONObject(body)
        val errNo = json.optInt("err_no", -1)

        if (errNo != 0) {
            throw AsrException(
                AsrError(AsrErrorType.NETWORK_ERROR, message = "Baidu ASR error $errNo: ${json.optString("err_msg")}")
            )
        }

        val results = json.optJSONArray("result")
        val text = results?.optString(0) ?: ""

        return AsrResult(text = text, confidence = 0.9f, isFinal = true)
    }

    private fun checkInitialized() {
        if (!isInitialized) throw AsrException(
            AsrError(AsrErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}
