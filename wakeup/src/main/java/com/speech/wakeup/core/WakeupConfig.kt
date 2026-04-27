package com.speech.wakeup.core

/**
 * Wakeup 引擎配置
 */
data class WakeupConfig(
    /** 唤醒词列表 */
    val wakeWords: List<String> = listOf("你好小助手"),

    /** 灵敏度 (0.0 ~ 1.0)，越高越灵敏，误唤醒率也越高 */
    val sensitivity: Float = 0.5f,

    /** 音频采样率 (Hz) */
    val sampleRate: Int = 16000,

    /** 是否在检测到唤醒词后自动停止 */
    val autoStopAfterWake: Boolean = false,

    /** 连续唤醒间隔限制（毫秒），防止重复唤醒 */
    val cooldownMs: Long = 2000,

    /** Provider 特定参数 */
    val extras: Map<String, Any> = emptyMap()
)
