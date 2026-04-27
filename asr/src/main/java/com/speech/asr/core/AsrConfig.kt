package com.speech.asr.core

/**
 * ASR 引擎配置
 */
data class AsrConfig(
    /** 语言代码，如 "zh-CN", "en-US" */
    val language: String = "zh-CN",

    /** 采样率 (Hz) */
    val sampleRate: Int = 16000,

    /** 音频编码格式 */
    val encoding: AudioEncoding = AudioEncoding.PCM_16BIT,

    /** 是否启用标点 */
    val enablePunctuation: Boolean = true,

    /** 是否返回中间结果（流式识别时） */
    val enablePartialResults: Boolean = true,

    /** 最大录音时长（毫秒），0 表示无限制 */
    val maxRecordingMs: Long = 0,

    /** 超时时间（毫秒），静音超过此时间自动停止 */
    val silenceTimeoutMs: Long = 3000,

    /** Provider 特定参数 */
    val extras: Map<String, Any> = emptyMap()
) {
    enum class AudioEncoding {
        PCM_16BIT,
        PCM_8BIT,
        OPUS,
        FLAC,
        AMR,
        AAC
    }
}
