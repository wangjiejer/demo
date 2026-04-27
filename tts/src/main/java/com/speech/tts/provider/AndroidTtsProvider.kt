package com.speech.tts.provider

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.speech.tts.core.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * 基于 Android 系统内置 TextToSpeech 的 Provider
 *
 * 优点：无需网络、无需 API Key、开箱即用
 * 缺点：语音质量一般，依赖设备 TTS 引擎
 */
class AndroidTtsProvider : TtsEngine {

    override val name: String = "Android"

    private var tts: TextToSpeech? = null
    private var config: TtsConfig = TtsConfig()
    private var listener: TtsListener? = null
    private var initDeferred: CompletableDeferred<Boolean>? = null

    override var isInitialized: Boolean = false
        private set

    override var isSpeaking: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: TtsConfig) {
        this.config = config
        initDeferred = CompletableDeferred()

        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val locale = Locale.forLanguageTag(config.language)
                tts?.language = locale

                // Apply config
                tts?.setSpeechRate(config.speed)
                tts?.setPitch(config.pitch)

                isInitialized = true
                initDeferred?.complete(true)
            } else {
                initDeferred?.complete(false)
                throw TtsException(TtsError(TtsErrorType.INIT_ERROR, message = "TTS init failed with status $status"))
            }
        }

        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                isSpeaking = true
                listener?.onSpeakStarted()
            }

            override fun onDone(utteranceId: String?) {
                isSpeaking = false
                listener?.onSpeakCompleted()
            }

            @Deprecated("Deprecated in API")
            override fun onError(utteranceId: String?) {
                isSpeaking = false
                listener?.onError(TtsError(TtsErrorType.SYNTHESIS_ERROR, message = "TTS synthesis error"))
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                isSpeaking = false
                listener?.onError(TtsError(TtsErrorType.SYNTHESIS_ERROR, errorCode, "TTS error: $errorCode"))
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                listener?.onProgress("", start)
            }
        })

        initDeferred?.await()
    }

    override fun speak(text: String, listener: TtsListener?) {
        this.listener = listener
        listener?.onStart(text)

        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, config.volume)
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, config.streamType)
        }

        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, System.currentTimeMillis().toString())
    }

    override suspend fun synthesize(text: String): ByteArray {
        // Android TTS supports synthesizeToFile; for raw audio, use a temp file
        val tempFile = java.io.File.createTempFile("tts_", ".wav")
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, config.volume)
        }

        tts?.synthesizeToFile(text, params, tempFile, System.currentTimeMillis().toString())

        // Wait for synthesis to complete (simplified; production should use listener)
        delay(1000 + text.length * 50L)

        val bytes = tempFile.readBytes()
        tempFile.delete()
        return bytes
    }

    override fun pause() {
        tts?.stop()
        listener?.onSpeakPaused()
    }

    override fun resume() {
        listener?.onSpeakResumed()
    }

    override fun stop() {
        tts?.stop()
        isSpeaking = false
    }

    override suspend fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        isInitialized = false
        listener?.onReleased()
    }

    override suspend fun getVoices(language: String?): List<VoiceInfo> {
        return tts?.voices
            ?.filter { voice -> language == null || voice.locale.toLanguageTag().startsWith(language) }
            ?.map { voice ->
                VoiceInfo(
                    id = voice.name,
                    name = voice.name,
                    language = voice.locale.toLanguageTag(),
                    gender = VoiceInfo.Gender.UNKNOWN,
                    isNeural = false,
                    tags = voice.features.toList()
                )
            } ?: emptyList()
    }

    override suspend fun setVoice(voiceId: String) {
        tts?.voices?.firstOrNull { it.name == voiceId }?.let { tts?.voice = it }
    }

    override fun setSpeed(speed: Float) {
        config = config.copy(speed = speed)
        tts?.setSpeechRate(speed)
    }

    override fun setPitch(pitch: Float) {
        config = config.copy(pitch = pitch)
        tts?.setPitch(pitch)
    }

    override fun setVolume(volume: Float) {
        config = config.copy(volume = volume)
    }
}
