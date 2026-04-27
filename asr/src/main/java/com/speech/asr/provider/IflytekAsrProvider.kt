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
import java.security.MessageDigest
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 科大讯飞语音识别 Provider
 *
 * 支持实时语音识别（WebSocket）和录音文件识别（REST）
 * 需要 AppId + ApiKey + ApiSecret
 *
 * @see <a href="https://www.xfyun.cn/doc/asr/rtasr/API.html">讯飞实时语音识别</a>
 */
class IflytekAsrProvider : AsrEngine {

    override val name: String = "iFlytek"

    private var config: AsrConfig = AsrConfig()
    private var appId: String = ""
    private var apiKey: String = ""
    private var apiSecret: String = ""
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
        this.appId = config.extras["appId"] as? String
            ?: throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "iFlytek ASR requires 'appId'"))
        this.apiKey = config.extras["apiKey"] as? String
            ?: throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "iFlytek ASR requires 'apiKey'"))
        this.apiSecret = config.extras["apiSecret"] as? String
            ?: throw AsrException(AsrError(AsrErrorType.CONFIG_ERROR, message = "iFlytek ASR requires 'apiSecret'"))

        isInitialized = true
    }

    override fun startListening(listener: AsrListener) {
        this.listener = listener
        listener.onReady()
    }

    /**
     * 录音文件识别（REST API）
     */
    suspend fun recognize(audioData: ByteArray): AsrResult {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val audioBase64 = Base64.getEncoder().encodeToString(audioData)
            val curTime = (System.currentTimeMillis() / 1000).toString()

            val param = JSONObject().apply {
                put("engine_type", "sms16k")
                put("aue", "raw")
            }

            val xParam = Base64.getEncoder().encodeToString(param.toString().toByteArray())

            val body = "audio=$audioBase64"
            val url = "https://api.xf-yun.com/v1/private/sms16k"

            val checkSum = md5(apiKey + curTime + xParam)

            val request = Request.Builder()
                .url(url)
                .addHeader("Content-Type", "application/x-www-form-urlencoded")
                .addHeader("X-Appid", appId)
                .addHeader("X-CurTime", curTime)
                .addHeader("X-Param", xParam)
                .addHeader("X-CheckSum", checkSum)
                .post(body.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            val respBody = response.body?.string() ?: throw AsrException(
                AsrError(AsrErrorType.NETWORK_ERROR, message = "Empty response from iFlytek ASR")
            )

            if (!response.isSuccessful) {
                throw AsrException(
                    AsrError(AsrErrorType.NETWORK_ERROR, message = "iFlytek ASR error ${response.code}: $respBody")
                )
            }

            parseIflytekResponse(respBody)
        }
    }

    /**
     * 实时语音识别（WebSocket）
     * 注意：需要通过 WebSocket 持续发送音频帧
     */
    fun startRealtimeRecognition(): WebSocket {
        checkInitialized()

        val url = buildRealtimeUrl()
        val request = Request.Builder().url(url).build()

        return client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isListening = true
                listener?.onReady()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val result = parseIflytekResponse(text)
                listener?.onResult(result)
                _streamFlow.tryEmit(result)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                listener?.onError(
                    AsrError(AsrErrorType.NETWORK_ERROR, message = "iFlytek WebSocket error: ${t.message}", cause = t)
                )
                isListening = false
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isListening = false
            }
        })
    }

    /**
     * 通过 WebSocket 发送音频帧
     */
    fun sendAudioFrame(webSocket: WebSocket, audioData: ByteArray) {
        val frame = JSONObject().apply {
            put("data", JSONObject().apply {
                put("status", "continue")
                put("format", "audio/L16;rate=16000")
                put("encoding", "raw")
                put("audio", Base64.getEncoder().encodeToString(audioData))
            })
        }
        webSocket.send(frame.toString())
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

    private fun buildRealtimeUrl(): String {
        val baseUrl = "wss://rtasr.xfyun.cn/v1/ws"
        val ts = (System.currentTimeMillis() / 1000).toString()
        val signa = hmacSha1(apiSecret, appId + ts)
        return "$baseUrl?appid=$appId&ts=$ts&signa=${URLEncoder.encode(signa, "UTF-8")}"
    }

    private fun parseIflytekResponse(body: String): AsrResult {
        return try {
            val json = JSONObject(body)
            val code = json.optInt("code", -1)

            if (code != 0) {
                return AsrResult(text = "", confidence = 0f)
            }

            val data = json.optJSONObject("data")
            val result = data?.optJSONObject("result")
            val ws = result?.optJSONArray("ws")

            val text = StringBuilder()
            ws?.let { wordArr ->
                for (i in 0 until wordArr.length()) {
                    val cw = wordArr.getJSONObject(i).optJSONArray("cw")
                    cw?.let { cwArr ->
                        for (j in 0 until cwArr.length()) {
                            text.append(cwArr.getJSONObject(j).optString("w", ""))
                        }
                    }
                }
            }

            val isFinal = result?.optInt("pgs") == 2 // 2 = final

            AsrResult(text = text.toString(), confidence = 0.85f, isFinal = isFinal)
        } catch (e: Exception) {
            AsrResult(text = body, confidence = 0.5f)
        }
    }

    private fun md5(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun hmacSha1(key: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key.toByteArray(), "HmacSHA1"))
        val bytes = mac.doFinal(data.toByteArray())
        return Base64.getEncoder().encodeToString(bytes)
    }

    private fun checkInitialized() {
        if (!isInitialized) throw AsrException(
            AsrError(AsrErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}
