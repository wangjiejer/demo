package com.speech.tts.provider

import android.content.Context
import com.speech.tts.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Azure Speech Services TTS Provider
 *
 * 支持 SSML 标记，语音质量极高（Neural 语音）
 * 需要 Azure Speech Key + Region
 *
 * @see <a href="https://learn.microsoft.com/azure/cognitive-services/speech-service/">Azure Speech Services</a>
 */
class AzureTtsProvider : TtsEngine {

    override val name: String = "Azure"

    private var config: TtsConfig = TtsConfig()
    private var speechKey: String = ""
    private var region: String = ""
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
        this.speechKey = config.extras["speechKey"] as? String
            ?: throw TtsException(TtsError(TtsErrorType.CONFIG_ERROR, message = "Azure TTS requires 'speechKey'"))
        this.region = config.extras["region"] as? String
            ?: throw TtsException(TtsError(TtsErrorType.CONFIG_ERROR, message = "Azure TTS requires 'region'"))

        isInitialized = true
    }

    override fun speak(text: String, listener: TtsListener?) {
        this.listener = listener
        listener?.onStart(text)

        // Use SSML for better control
        val ssml = buildSSML(text)

        // In production, this should be async with audio streaming playback
        listener?.onSpeakStarted()
        isSpeaking = true
    }

    /**
     * 合成文本为音频数据
     */
    override suspend fun synthesize(text: String): ByteArray {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val ssml = buildSSML(text)
            val url = "https://${region}.tts.speech.microsoft.com/cognitiveservices/v1"

            val audioFormat = when (config.encoding) {
                TtsConfig.AudioFormat.MP3 -> "audio-24khz-160kbitrate-mono-mp3"
                TtsConfig.AudioFormat.OGG_OPUS -> "ogg-24khz-16bit-mono-opus"
                TtsConfig.AudioFormat.PCM_16BIT -> "riff-24khz-16bit-mono-pcm"
                TtsConfig.AudioFormat.AAC -> "audio-24khz-160kbitrate-mono-aac"
                TtsConfig.AudioFormat.WAV -> "riff-24khz-16bit-mono-pcm"
            }

            val request = Request.Builder()
                .url(url)
                .addHeader("Ocp-Apim-Subscription-Key", speechKey)
                .addHeader("Content-Type", "application/ssml+xml")
                .addHeader("X-Microsoft-OutputFormat", audioFormat)
                .post(ssml.toRequestBody("application/ssml+xml".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            if (!response.isSuccessful) {
                val errorBody = response.body?.string() ?: ""
                throw TtsException(
                    TtsError(TtsErrorType.NETWORK_ERROR, message = "Azure TTS error ${response.code}: $errorBody")
                )
            }

            response.body?.bytes() ?: throw TtsException(
                TtsError(TtsErrorType.NETWORK_ERROR, message = "Empty response from Azure TTS")
            )
        }
    }

    /**
     * 合成并返回音频流（用于边合成边播放）
     */
    suspend fun synthesizeStream(text: String): ResponseBody {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val ssml = buildSSML(text)
            val url = "https://${region}.tts.speech.microsoft.com/cognitiveservices/v1"

            val request = Request.Builder()
                .url(url)
                .addHeader("Ocp-Apim-Subscription-Key", speechKey)
                .addHeader("Content-Type", "application/ssml+xml")
                .addHeader("X-Microsoft-OutputFormat", "ogg-24khz-16bit-mono-opus")
                .post(ssml.toRequestBody("application/ssml+xml".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            if (!response.isSuccessful) {
                throw TtsException(
                    TtsError(TtsErrorType.NETWORK_ERROR, message = "Azure TTS error ${response.code}")
                )
            }

            response.body ?: throw TtsException(
                TtsError(TtsErrorType.NETWORK_ERROR, message = "Empty response body")
            )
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
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val url = "https://${region}.tts.speech.microsoft.com/cognitiveservices/voices/list"
            val request = Request.Builder()
                .url(url)
                .addHeader("Ocp-Apim-Subscription-Key", speechKey)
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: "[]"
            val arr = JSONArray(body)

            val voices = mutableListOf<VoiceInfo>()
            for (i in 0 until arr.length()) {
                val v = arr.getJSONObject(i)
                val locale = v.optString("Locale", "")
                if (language != null && !locale.startsWith(language)) continue

                voices.add(
                    VoiceInfo(
                        id = v.getString("ShortName"),
                        name = v.getString("FriendlyName"),
                        language = locale,
                        gender = when (v.optString("Gender")) {
                            "Male" -> VoiceInfo.Gender.MALE
                            "Female" -> VoiceInfo.Gender.FEMALE
                            else -> VoiceInfo.Gender.UNKNOWN
                        },
                        isNeural = v.optString("VoiceType", "") == "Neural",
                        tags = v.optString("StyleList", "").split(",").filter { it.isNotBlank() }
                    )
                )
            }
            voices
        }
    }

    override suspend fun setVoice(voiceId: String) {
        config = config.copy(voice = voiceId)
    }

    override fun setSpeed(speed: Float) { config = config.copy(speed = speed) }
    override fun setPitch(pitch: Float) { config = config.copy(pitch = pitch) }
    override fun setVolume(volume: Float) { config = config.copy(volume = volume) }

    private fun buildSSML(text: String): String {
        val voice = config.voice.ifBlank { "zh-CN-XiaoxiaoNeural" }
        val speedPercent = ((config.speed - 1.0f) * 100).toInt()
        val pitchPercent = ((config.pitch - 1.0f) * 100).toInt()
        val volumePercent = (config.volume * 100).toInt()

        return """
            <speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='${config.language}'>
                <voice name='$voice'>
                    <prosody rate='${speedPercent}%' pitch='${pitchPercent}%' volume='$volumePercent'>
                        ${escapeXml(text)}
                    </prosody>
                </voice>
            </speak>
        """.trimIndent()
    }

    private fun escapeXml(text: String): String {
        return text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    private fun checkInitialized() {
        if (!isInitialized) throw TtsException(
            TtsError(TtsErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}
