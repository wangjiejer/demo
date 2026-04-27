package com.speech.nlu.core

/**
 * NLU 事件监听器
 */
interface NluListener {

    /** 理解完成 */
    fun onResult(result: NluResult) {}

    /** 发生错误 */
    fun onError(error: NluError) {}
}

enum class NluErrorType {
    /** 网络错误 */
    NETWORK_ERROR,
    /** 配置错误 */
    CONFIG_ERROR,
    /** 服务不可用 */
    SERVICE_UNAVAILABLE,
    /** 输入过长 */
    INPUT_TOO_LONG,
    /** 未知错误 */
    UNKNOWN
}

data class NluError(
    val type: NluErrorType,
    val code: Int = -1,
    val message: String,
    val cause: Throwable? = null
)
