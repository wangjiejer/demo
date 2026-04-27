package com.speech.tts.core

/**
 * TTS 引擎配置
 */
data class TtsConfig(
    /** 语言代码 */
    val language: String = "zh-CN",

    /** 语音名称，如 "zh-CN-XiaoxiaoNeural" */
    val voice: String = "",

    /** 语速 (0.5 ~ 2.0, 1.0 为正常) */
    val speed: Float = 1.0f,

    /** 音调 (0.5 ~ 2.0, 1.0 为正常) */
    val pitch: Float = 1.0f,

    /** 音量 (0.0 ~ 1.0) */
    val volume: Float = 1.0f,

    /** 音频编码格式 */
    val encoding: AudioFormat = AudioFormat.PCM_16BIT,

    /** 采样率 */
    val sampleRate: Int = 16000,

    /** 输出流类型（Android AudioManager.STREAM_*） */
    val streamType: Int = 3, // STREAM_MUSIC

    /** Provider 特定参数 */
    val extras: Map<String, Any> = emptyMap()
) {
    enum class AudioFormat {
        PCM_16BIT,
        MP3,
        OGG_OPUS,
        AAC,
        WAV
    }
}
