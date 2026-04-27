package com.speech.asr.core

import android.content.Context
import kotlinx.coroutines.flow.Flow

/**
 * ASR 引擎核心接口
 *
 * 所有 ASR Provider 必须实现此接口。
 * 设计原则：
 * 1. 协程驱动，支持流式和一次性识别
 * 2. 生命周期感知，支持 start/stop/release
 * 3. 线程安全
 */
interface AsrEngine {

    /** 引擎名称 */
    val name: String

    /** 引擎是否已初始化 */
    val isInitialized: Boolean

    /** 是否正在录音识别中 */
    val isListening: Boolean

    /**
     * 初始化引擎
     * @param context Android Context
     * @param config 配置参数
     * @throws AsrException 初始化失败时抛出
     */
    suspend fun initialize(context: Context, config: AsrConfig)

    /**
     * 开始一次性识别（识别完成后自动停止）
     * @param listener 事件监听器
     */
    fun startListening(listener: AsrListener)

    /**
     * 开始流式识别（持续监听，通过 Flow 返回结果）
     * @return 识别结果流
     */
    fun startStreaming(): Flow<AsrResult>

    /**
     * 停止识别
     */
    fun stopListening()

    /**
     * 取消识别（不触发 onResult）
     */
    fun cancel()

    /**
     * 释放引擎资源
     */
    suspend fun release()

    /**
     * 设置识别语言
     */
    suspend fun setLanguage(language: String)

    companion object {
        /**
         * 通过 Provider 类名创建引擎
         */
        fun create(providerClass: Class<out AsrEngine>): AsrEngine {
            return providerClass.getDeclaredConstructor().newInstance()
        }
    }
}

/**
 * ASR 异常
 */
class AsrException(
    val error: AsrError,
    cause: Throwable? = null
) : Exception(error.message, cause)
