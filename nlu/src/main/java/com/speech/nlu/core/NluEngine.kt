package com.speech.nlu.core

import android.content.Context

/**
 * NLU（自然语言理解）引擎核心接口
 *
 * 支持意图识别、实体提取、情感分析。
 * 设计为可串联使用（pipeline）。
 */
interface NluEngine {

    /** 引擎名称 */
    val name: String

    /** 引擎是否已初始化 */
    val isInitialized: Boolean

    /**
     * 初始化引擎
     */
    suspend fun initialize(context: Context, config: NluConfig)

    /**
     * 理解文本
     * @param text 输入文本
     * @return 理解结果
     */
    suspend fun understand(text: String): NluResult

    /**
     * 理解文本（带回调）
     * @param text 输入文本
     * @param listener 结果监听器
     */
    fun understandAsync(text: String, listener: NluListener)

    /**
     * 批量理解
     * @param texts 输入文本列表
     * @return 理解结果列表
     */
    suspend fun understandBatch(texts: List<String>): List<NluResult>

    /**
     * 设置上下文（用于多轮对话）
     * @param context 上下文信息
     */
    suspend fun setContext(context: Map<String, Any>)

    /**
     * 清除上下文
     */
    suspend fun clearContext()

    /**
     * 释放引擎资源
     */
    suspend fun release()

    companion object {
        fun create(providerClass: Class<out NluEngine>): NluEngine {
            return providerClass.getDeclaredConstructor().newInstance()
        }
    }
}

class NluException(
    val error: NluError,
    cause: Throwable? = null
) : Exception(error.message, cause)
