package com.speech.wakeup.core

/**
 * Wakeup 事件监听器
 */
interface WakeupListener {

    /** 引擎就绪，开始监听 */
    fun onListening() {}

    /** 检测到唤醒词 */
    fun onWakeup(result: WakeupResult) {}

    /** 音量变化 */
    fun onRmsChanged(rmsdB: Float) {}

    /** 发生错误 */
    fun onError(error: WakeupError) {}

    /** 引擎停止 */
    fun onStopped() {}

    /** 引擎释放 */
    fun onReleased() {}
}

enum class WakeupErrorType {
    /** 音频录制错误 */
    AUDIO_ERROR,
    /** 模型加载错误 */
    MODEL_ERROR,
    /** 配置错误 */
    CONFIG_ERROR,
    /** 网络错误（仅在线模式） */
    NETWORK_ERROR,
    /** 权限错误 */
    PERMISSION_ERROR,
    /** 未知错误 */
    UNKNOWN
}

data class WakeupError(
    val type: WakeupErrorType,
    val code: Int = -1,
    val message: String,
    val cause: Throwable? = null
)
