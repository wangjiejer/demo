package com.speech.asr.provider

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import com.speech.asr.core.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 基于 Android 系统内置 SpeechRecognizer 的 ASR Provider
 *
 * 优点：无需网络、无需 API Key、开箱即用
 * 缺点：依赖 Google 服务（国内不可用），识别质量一般
 */
class AndroidAsrProvider : AsrEngine {

    override val name: String = "Android"

    private var speechRecognizer: SpeechRecognizer? = null
    private var config: AsrConfig = AsrConfig()
    private var listener: AsrListener? = null
    private val _streamFlow = MutableSharedFlow<AsrResult>(extraBufferCapacity = 64)

    override var isInitialized: Boolean = false
        private set

    override var isListening: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: AsrConfig) {
        this.config = config
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            throw AsrException(
                AsrError(AsrErrorType.SERVICE_UNAVAILABLE, message = "Speech recognition not available on this device")
            )
        }
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
        isInitialized = true
    }

    override fun startListening(listener: AsrListener) {
        this.listener = listener
        val intent = buildRecognizerIntent()
        speechRecognizer?.setRecognitionListener(createRecognitionListener())
        speechRecognizer?.startListening(intent)
        isListening = true
    }

    override fun startStreaming(): Flow<AsrResult> {
        val intent = buildRecognizerIntent().apply {
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        speechRecognizer?.setRecognitionListener(createRecognitionListener(isStream = true))
        speechRecognizer?.startListening(intent)
        isListening = true
        return _streamFlow.asSharedFlow()
    }

    override fun stopListening() {
        speechRecognizer?.stopListening()
        isListening = false
    }

    override fun cancel() {
        speechRecognizer?.cancel()
        isListening = false
    }

    override suspend fun release() {
        speechRecognizer?.destroy()
        speechRecognizer = null
        isInitialized = false
        listener?.onReleased()
    }

    override suspend fun setLanguage(language: String) {
        config = config.copy(language = language)
    }

    private fun buildRecognizerIntent(): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, config.language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, config.enablePartialResults)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            if (config.maxRecordingMs > 0) {
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, config.silenceTimeoutMs)
            }
        }
    }

    private fun createRecognitionListener(isStream: Boolean = false): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { listener?.onReady() }
            override fun onBeginningOfSpeech() { listener?.onBeginningOfSpeech() }
            override fun onRmsChanged(rmsdB: Float) { listener?.onRmsChanged(rmsdB) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { listener?.onEndOfSpeech() }

            override fun onError(error: Int) {
                val errorType = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> AsrErrorType.NO_SPEECH
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> AsrErrorType.NETWORK_ERROR
                    SpeechRecognizer.ERROR_AUDIO -> AsrErrorType.AUDIO_ERROR
                    SpeechRecognizer.ERROR_SERVER -> AsrErrorType.SERVICE_UNAVAILABLE
                    else -> AsrErrorType.UNKNOWN
                }
                listener?.onError(AsrError(errorType, error, "SpeechRecognizer error: $error"))
                isListening = false
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val confidences = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                val text = matches?.firstOrNull() ?: ""
                val confidence = confidences?.firstOrNull() ?: 0f
                val result = AsrResult(text = text, confidence = confidence, isFinal = true)
                listener?.onResult(result)
                if (isStream) _streamFlow.tryEmit(result)
                isListening = false
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull() ?: ""
                val result = AsrResult(text = text, confidence = 0f, isFinal = false)
                listener?.onPartialResult(result)
                if (isStream) _streamFlow.tryEmit(result)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }
}
