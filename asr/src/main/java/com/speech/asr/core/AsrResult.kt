package com.speech.asr.core

/**
 * ASR 识别结果
 */
data class AsrResult(
    /** 识别出的文本 */
    val text: String,

    /** 置信度 (0.0 ~ 1.0) */
    val confidence: Float = 0f,

    /** 是否为最终结果 */
    val isFinal: Boolean = true,

    /** 词级别时间戳 */
    val words: List<WordInfo> = emptyList(),

    /** 原始 Provider 返回数据 */
    val rawResponse: Any? = null
)

/**
 * 词级别信息
 */
data class WordInfo(
    val word: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val confidence: Float = 0f
)
