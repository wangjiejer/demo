package com.speech.wakeup.core

/**
 * 唤醒事件结果
 */
data class WakeupResult(
    /** 检测到的唤醒词 */
    val wakeWord: String,

    /** 置信度 (0.0 ~ 1.0) */
    val confidence: Float = 0f,

    /** 唤醒时间戳 (ms) */
    val timestampMs: Long = System.currentTimeMillis(),

    /** 关键词在音频中的起始位置 (ms) */
    val startMs: Long = 0,

    /** 关键词在音频中的结束位置 (ms) */
    val endMs: Long = 0
)
