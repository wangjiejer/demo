package com.speech.nlu.core

/**
 * NLU 引擎配置
 */
data class NluConfig(
    /** 语言代码 */
    val language: String = "zh-CN",

    /** 置信度阈值，低于此值的结果将被过滤 */
    val confidenceThreshold: Float = 0.3f,

    /** 最大返回意图数 */
    val maxIntents: Int = 5,

    /** 最大返回实体数 */
    val maxEntities: Int = 20,

    /** 是否启用上下文理解 */
    val enableContext: Boolean = true,

    /** 会话 ID（用于上下文关联） */
    val sessionId: String = "",

    /** Provider 特定参数 */
    val extras: Map<String, Any> = emptyMap()
)
