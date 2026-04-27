package com.speech.tts.core

import android.content.Context

/**
 * TTS 引擎核心接口
 *
 * 所有 TTS Provider 必须实现此接口。
 * 支持即时播放和音频数据获取两种模式。
 */
interface TtsEngine {

    /** 引擎名称 */
    val name: String

    /** 引擎是否已初始化 */
    val isInitialized: Boolean

    /** 是否正在播放 */
    val isSpeaking: Boolean

    /**
     * 初始化引擎
     */
    suspend fun initialize(context: Context, config: TtsConfig)

    /**
     * 播放文本（直接播放，不返回音频数据）
     * @param text 要播放的文本
     * @param listener 事件监听器
     */
    fun speak(text: String, listener: TtsListener? = null)

    /**
     * 合成文本为音频数据（不播放）
     * @param text 要合成的文本
     * @return 音频数据（PCM 或指定格式）
     */
    suspend fun synthesize(text: String): ByteArray

    /**
     * 暂停播放
     */
    fun pause()

    /**
     * 恢复播放
     */
    fun resume()

    /**
     * 停止播放
     */
    fun stop()

    /**
     * 释放引擎资源
     */
    suspend fun release()

    /**
     * 获取可用语音列表
     */
    suspend fun getVoices(language: String? = null): List<VoiceInfo>

    /**
     * 设置语音
     */
    suspend fun setVoice(voiceId: String)

    /**
     * 设置语速
     */
    fun setSpeed(speed: Float)

    /**
     * 设置音调
     */
    fun setPitch(pitch: Float)

    /**
     * 设置音量
     */
    fun setVolume(volume: Float)

    companion object {
        fun create(providerClass: Class<out TtsEngine>): TtsEngine {
            return providerClass.getDeclaredConstructor().newInstance()
        }
    }
}

class TtsException(
    val error: TtsError,
    cause: Throwable? = null
) : Exception(error.message, cause)
