package com.speech.tts.provider

import android.content.Context
import com.speech.tts.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 百度语音合成 Provider
 *
 * 支持基础音库和精品音库
 * 需要 Baidu API Key + Secret Key
 *
 * @see <a href="https://ai.baidu.com/tech/speech">百度语音合成</a>
 */
class BaiduTtsProvider : TtsEngine {

    override val name: String = "Baidu"

    private var config: TtsConfig = TtsConfig()
    private var apiKey: String = ""
    private var secretKey: String = ""
    private var accessToken: String = ""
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
        this.apiKey = config.extras["apiKey"] as? String
            ?: throw TtsException(TtsError(TtsErrorType.CONFIG_ERROR, message = "Baidu TTS requires 'apiKey'"))
        this.secretKey = config.extras["secretKey"] as? String
            ?: throw TtsException(TtsError(TtsErrorType.CONFIG_ERROR, message = "Baidu TTS requires 'secretKey'"))

        this.accessToken = fetchAccessToken()
        isInitialized = true
    }

    override fun speak(text: String, listener: TtsListener?) {
        this.listener = listener
        listener?.onStart(text)
        // In production: synthesize and play via AudioTrack
        listener?.onSpeakStarted()
        isSpeaking = true
    }

    /**
     * 合成文本为音频数据
     */
    override suspend fun synthesize(text: String): ByteArray {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val url = "https://tsn.baidu.com/text2audio"

            val formBody = FormBody.Builder()
                .add("tex", text)
                .add("tok", accessToken)
                .add("cuid", "speech_android_sdk")
                .add("ctp", "1")
                .add("lan", if (config.language.startsWith("zh")) "zh" else "en")
                .add("spd", ((config.speed * 5).toInt().coerceIn(0, 15)).toString())
                .add("pit", ((config.pitch * 5).toInt().coerceIn(0, 15)).toString())
                .add("vol", ((config.volume * 15).toInt().coerceIn(0, 15)).toString())
                .add("per", getSpeakerId())
                .add("aue", getAudioFormat())
                .build()

            val request = Request.Builder().url(url).post(formBody).build()
            val response = client.newCall(request).execute()

            val contentType = response.header("Content-Type", "")
            if (contentType?.contains("audio") == true) {
                response.body?.bytes() ?: throw TtsException(
                    TtsError(TtsErrorType.NETWORK_ERROR, message = "Empty audio response")
                )
            } else {
                val errorBody = response.body?.string() ?: ""
                throw TtsException(
                    TtsError(TtsErrorType.NETWORK_ERROR, message = "Baidu TTS error: $errorBody")
                )
            }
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
        // Baidu voices are predefined
        return listOf(
            VoiceInfo("0", "度小宇", "zh-CN", VoiceInfo.Gender.MALE, tags = listOf("标准")),
            VoiceInfo("1", "度小美", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("标准")),
            VoiceInfo("3", "度逍遥", "zh-CN", VoiceInfo.Gender.MALE, tags = listOf("情感")),
            VoiceInfo("4", "度丫丫", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("情感")),
            VoiceInfo("106", "度博文", "zh-CN", VoiceInfo.Gender.MALE, tags = listOf("精品")),
            VoiceInfo("103", "度米朵", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("精品")),
            VoiceInfo("110", "度小娇", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("精品", "温暖")),
            VoiceInfo("111", "度小萌", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("精品", "活泼")),
            VoiceInfo("5", "度小粤", "zh-CN", VoiceInfo.Gender.FEMALE, tags = listOf("粤语")),
            VoiceInfo("1000", "度小鹿", "en-US", VoiceInfo.Gender.MALE, tags = listOf("英语")),
        )
    }

    override suspend fun setVoice(voiceId: String) {
        config = config.copy(voice = voiceId)
    }

    override fun setSpeed(speed: Float) { config = config.copy(speed = speed) }
    override fun setPitch(pitch: Float) { config = config.copy(pitch = pitch) }
    override fun setVolume(volume: Float) { config = config.copy(volume = volume) }

    private fun getSpeakerId(): String {
        return config.voice.ifBlank { "0" }
    }

    private fun getAudioFormat(): String {
        return when (config.encoding) {
            TtsConfig.AudioFormat.MP3 -> "3"
            TtsConfig.AudioFormat.PCM_16BIT -> "4"
            TtsConfig.AudioFormat.AAC -> "0"
            TtsConfig.AudioFormat.OGG_OPUS -> "6"
            else -> "3"
        }
    }

    private suspend fun fetchAccessToken(): String {
        return withContext(Dispatchers.IO) {
            val url = "https://aip.baidubce.com/oauth/2.0/token" +
                    "?grant_type=client_credentials&client_id=$apiKey&client_secret=$secretKey"

            val request = Request.Builder().url(url).post("".toRequestBody()).build()
            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: throw TtsException(
                TtsError(TtsErrorType.NETWORK_ERROR, message = "Failed to fetch Baidu access token")
            )

            JSONObject(body).optString("access_token", "")
        }
    }

    private fun checkInitialized() {
        if (!isInitialized) throw TtsException(
            TtsError(TtsErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}
