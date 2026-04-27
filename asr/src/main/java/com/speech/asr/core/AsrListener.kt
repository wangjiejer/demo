package com.speech.asr.core

/**
 * ASR 事件监听器
 */
interface AsrListener {

    /** 准备开始识别 */
    fun onReady() {}

    /** 开始录音 */
    fun onBeginningOfSpeech() {}

    /** 音量变化 (0.0 ~ 1.0) */
    fun onRmsChanged(rmsdB: Float) {}

    /** 结束录音 */
    fun onEndOfSpeech() {}

    /** 收到部分结果（流式） */
    fun onPartialResult(result: AsrResult) {}

    /** 收到最终结果 */
    fun onResult(result: AsrResult) {}

    /** 发生错误 */
    fun onError(error: AsrError) {}

    /** 引擎释放完成 */
    fun onReleased() {}
}

/**
 * ASR 错误类型
 */
enum class AsrErrorType {
    /** 网络错误 */
    NETWORK_ERROR,
    /** 音频录制错误 */
    AUDIO_ERROR,
    /** 识别服务不可用 */
    SERVICE_UNAVAILABLE,
    /** 无语音输入 */
    NO_SPEECH,
    /** 权限被拒绝 */
    PERMISSION_DENIED,
    /** 配置错误 */
    CONFIG_ERROR,
    /** 未知错误 */
    UNKNOWN
}

data class AsrError(
    val type: AsrErrorType,
    val code: Int = -1,
    val message: String,
    val cause: Throwable? = null
)
