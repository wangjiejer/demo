package com.speech.tts.core

/**
 * TTS 事件监听器
 */
interface TtsListener {

    /** 引擎初始化完成 */
    fun onInitialized() {}

    /** 开始合成 */
    fun onStart(text: String) {}

    /** 合成完成，开始播放 */
    fun onSpeakStarted() {}

    /** 播放完成 */
    fun onSpeakCompleted() {}

    /** 播放暂停 */
    fun onSpeakPaused() {}

    /** 播放恢复 */
    fun onSpeakResumed() {}

    /** 合成进度 (字符偏移) */
    fun onProgress(text: String, charOffset: Int) {}

    /** 发生错误 */
    fun onError(error: TtsError) {}

    /** 引擎释放完成 */
    fun onReleased() {}
}

enum class TtsErrorType {
    /** 初始化失败 */
    INIT_ERROR,
    /** 网络错误 */
    NETWORK_ERROR,
    /** 合成失败 */
    SYNTHESIS_ERROR,
    /** 播放错误 */
    PLAYBACK_ERROR,
    /** 配置错误 */
    CONFIG_ERROR,
    /** 服务不可用 */
    SERVICE_UNAVAILABLE,
    /** 未知错误 */
    UNKNOWN
}

data class TtsError(
    val type: TtsErrorType,
    val code: Int = -1,
    val message: String,
    val cause: Throwable? = null
)
