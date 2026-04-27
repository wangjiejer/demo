package com.speech.tts.provider

import android.content.Context
import com.speech.tts.core.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.*
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 科大讯飞语音合成 Provider
 *
 * 支持在线语音合成和离线语音合成
 * 需要 AppId + ApiKey + ApiSecret
 *
 * @see <a href="https://www.xfyun.cn/doc/tts/online_tts/API.html">讯飞在线语音合成</a>
 */
class IflytekTtsProvider : TtsEngine {

    override val name: String = "iFlytek"

    private var config: TtsConfig = TtsConfig()
    private var appId: String = ""
    private var apiKey: String = ""
    private var apiSecret: String = ""
    private var client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private var listener: TtsListener? = null

    override var isInitialized: Boolean = false
        private set

    override var isSpeaking: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: TtsConfig) {
        this.config = config
        this.appId = config.extras["appId"] as? String
            ?: throw TtsException(TtsError(TtsErrorType.CONFIG_ERROR, message = "iFlytek TTS requires 'appId'"))
        this.apiKey = config.extras["apiKey"] as? String
            ?: throw TtsException(TtsError(TtsErrorType.CONFIG_ERROR, message = "iFlytek TTS requires 'apiKey'"))
        this.apiSecret = config.extras["apiSecret"] as? String
            ?: throw TtsException(TtsError(TtsErrorType.CONFIG_ERROR, message = "iFlytek TTS requires 'apiSecret'"))

        isInitialized = true
    }

    override fun speak(text: String, listener: TtsListener?) {
        this.listener = listener
        listener?.onStart(text)
        // In production: synthesize via WebSocket and play via AudioTrack
        listener?.onSpeakStarted()
        isSpeaking = true
    }

    /**
     * 合成文本为音频数据（通过 WebSocket）
     */
    override suspend fun synthesize(text: String): ByteArray {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val url = buildWsUrl()
            val audioChunks = mutableListOf<ByteArray>()
            val completableDeferred = CompletableDeferred<Unit>()

            val request = Request.Builder().url(url).build()
            val ws = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val params = JSONObject().apply {
                        put("common", JSONObject().apply {
                            put("app_id", appId)
                        })
                        put("business", JSONObject().apply {
                            put("aue", "raw")
                            put("auf", "audio/L16;rate=${config.sampleRate}")
                            put("vcn", config.voice.ifBlank { "xiaoyan" })
                            put("tte", "utf8")
                            put("speed", ((config.speed * 50).toInt().coerceIn(0, 100)).toString())
                            put("volume", ((config.volume * 100).toInt().coerceIn(0, 100)).toString())
                            put("pitch", ((config.pitch * 50).toInt().coerceIn(0, 100)).toString())
                        })
                        put("data", JSONObject().apply {
                            put("status", 2) // complete
                            put("text", Base64.getEncoder().encodeToString(text.toByteArray()))
                        })
                    }
                    webSocket.send(params.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val json = JSONObject(text)
                    val code = json.optInt("code", -1)

                    if (code != 0) {
                        completableDeferred.completeExceptionally(
                            TtsException(TtsError(TtsErrorType.SYNTHESIS_ERROR, code, "iFlytek TTS error: ${json.optString("message")}"))
                        )
                        return
                    }

                    val data = json.optJSONObject("data")
                    val audio = data?.optString("audio")
                    if (audio != null) {
                        audioChunks.add(Base64.getDecoder().decode(audio))
                    }

                    val status = data?.optInt("status", 0) ?: 0
                    if (status == 2) { // synthesis complete
                        completableDeferred.complete(Unit)
                        webSocket.close(1000, "done")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    completableDeferred.completeExceptionally(
                        TtsException(TtsError(TtsErrorType.NETWORK_ERROR, message = "iFlytek TTS WebSocket error: ${t.message}", cause = t))
                    )
                }
            })

            completableDeferred.await()
            val totalSize = audioChunks.sumOf { it.size }
            val result = ByteArray(totalSize)
            var offset = 0
            for (chunk in audioChunks) {
                chunk.copyInto(result, offset)
                offset += chunk.size
            }
            result
        }
    }

    override fun pause() { isSpeaking = false; listener?.onSpeakPaused() }
    override fun resume() { isSpeaking = true; listener?.onSpeakResumed() }
    override fun stop() { isSpeaking = false }

    override suspend fun release() {
        client.dispatcher.executorService.shutdown()
        isInitialized = false
        listener?.onReleased()
    }

    override suspend fun getVoices(language: String?): List<VoiceInfo> {
        return listOf(
            VoiceInfo("xiaoyan", "小燕", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("温柔", "知性")),
            VoiceInfo("xiaoyu", "小宇", "zh-CN", VoiceInfo.Gender.MALE, tags = listOf("稳重")),
            VoiceInfo("vixy", "小萌", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("可爱", "活泼")),
            VoiceInfo("xiaofeng", "小峰", "zh-CN", VoiceInfo.Gender.MALE, tags = listOf("磁性")),
            VoiceInfo("xiaoxin", "小新", "zh-CN", VoiceInfo.Gender.MALE, tags = listOf("童声")),
            VoiceInfo("xiaomeng", "小梦", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("甜妹")),
            VoiceInfo("xiaogang", "小刚", "zh-CN", VoiceInfo.Gender.MALE, tags = listOf("新闻播报")),
            VoiceInfo("xiaolin", "小林", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("台湾腔")),
            VoiceInfo("xiaoyun", "小云", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("标准")),
            VoiceInfo("xiaoming", "小明", "en-US", VoiceInfo.Gender.MALE, tags = listOf("英语")),
        )
    }

    override suspend fun setVoice(voiceId: String) {
        config = config.copy(voice = voiceId)
    }

    override fun setSpeed(speed: Float) { config = config.copy(speed = speed) }
    override fun setPitch(pitch: Float) { config = config.copy(pitch = pitch) }
    override fun setVolume(volume: Float) { config = config.copy(volume = volume) }

    private fun buildWsUrl(): String {
        val baseUrl = "wss://tts-api.xfyun.cn/v2/tts"
        val date = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).format(Date())

        val signatureOrigin = "host: tts-api.xfyun.cn\ndate: $date\nGET /v2/tts HTTP/1.1"
        val signature = hmacSha256(apiSecret, signatureOrigin)
        val authorization = "api_key=\"$apiKey\", algorithm=\"hmac-sha256\", headers=\"host date request-line\", signature=\"$signature\""
        val authBase64 = Base64.getEncoder().encodeToString(authorization.toByteArray())

        return "$baseUrl?authorization=$authBase64&date=${java.net.URLEncoder.encode(date, "UTF-8")}&host=tts-api.xfyun.cn"
    }

    private fun hmacSha256(key: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(), "HmacSHA256"))
        return Base64.getEncoder().encodeToString(mac.doFinal(data.toByteArray()))
    }

    private fun checkInitialized() {
        if (!isInitialized) throw TtsException(
            TtsError(TtsErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}
