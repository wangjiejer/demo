package com.speech.wakeup.core

import android.content.Context

/**
 * Wakeup（唤醒词检测）引擎核心接口
 *
 * 支持自定义唤醒词、灵敏度调节、连续监听。
 * 设计为低功耗长时间运行。
 */
interface WakeupEngine {

    /** 引擎名称 */
    val name: String

    /** 引擎是否已初始化 */
    val isInitialized: Boolean

    /** 是否正在监听 */
    val isListening: Boolean

    /**
     * 初始化引擎
     */
    suspend fun initialize(context: Context, config: WakeupConfig)

    /**
     * 开始监听唤醒词
     * @param listener 唤醒事件监听器
     */
    fun startListening(listener: WakeupListener)

    /**
     * 停止监听
     */
    fun stopListening()

    /**
     * 释放引擎资源
     */
    suspend fun release()

    /**
     * 更新唤醒词
     * @param wakeWords 新的唤醒词列表
     */
    suspend fun updateWakeWords(wakeWords: List<String>)

    /**
     * 更新灵敏度
     * @param sensitivity 灵敏度 (0.0 ~ 1.0)
     */
    suspend fun updateSensitivity(sensitivity: Float)

    /**
     * 获取当前支持的唤醒词
     */
    fun getSupportedWakeWords(): List<String>

    companion object {
        fun create(providerClass: Class<out WakeupEngine>): WakeupEngine {
            return providerClass.getDeclaredConstructor().newInstance()
        }
    }
}

class WakeupException(
    val error: WakeupError,
    cause: Throwable? = null
) : Exception(error.message, cause)
