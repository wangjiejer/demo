package com.speech.nlu.core

/**
 * NLU 理解结果
 */
data class NluResult(
    /** 原始输入文本 */
    val input: String,

    /** 识别到的意图列表，按置信度降序 */
    val intents: List<Intent>,

    /** 识别到的实体列表 */
    val entities: List<Entity>,

    /** 整体置信度 */
    val confidence: Float = 0f,

    /** 语言检测结果 */
    val detectedLanguage: String = "",

    /** 情感分析结果 */
    val sentiment: Sentiment? = null,

    /** 原始 Provider 返回数据 */
    val rawResponse: Any? = null
)

/**
 * 意图
 */
data class Intent(
    /** 意图名称 */
    val name: String,

    /** 置信度 (0.0 ~ 1.0) */
    val confidence: Float,

    /** 意图描述 */
    val description: String = ""
)

/**
 * 实体（命名实体识别）
 */
data class Entity(
    /** 实体类型（如 "location", "person", "datetime", "number"） */
    val type: String,

    /** 实体值 */
    val value: String,

    /** 原始文本中的起始位置 */
    val startIndex: Int = 0,

    /** 原始文本中的结束位置 */
    val endIndex: Int = 0,

    /** 置信度 */
    val confidence: Float = 0f,

    /** 归一化值（如日期转为 ISO 格式） */
    val normalizedValue: String = ""
)

/**
 * 情感分析
 */
data class Sentiment(
    /** 情感极性 */
    val polarity: Polarity,

    /** 情感分数 (-1.0 ~ 1.0) */
    val score: Float
) {
    enum class Polarity {
        POSITIVE, NEGATIVE, NEUTRAL, MIXED
    }
}
