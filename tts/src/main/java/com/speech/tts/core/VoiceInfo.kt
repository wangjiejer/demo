package com.speech.tts.core

/**
 * TTS 语音信息
 */
data class VoiceInfo(
    /** 语音 ID */
    val id: String,

    /** 显示名称 */
    val name: String,

    /** 语言代码 */
    val language: String,

    /** 性别 */
    val gender: Gender = Gender.UNKNOWN,

    /** 是否为神经网络语音 */
    val isNeural: Boolean = false,

    /** 标签（如 "温暖", "活泼" 等风格标签） */
    val tags: List<String> = emptyList()
) {
    enum class Gender { MALE, FEMALE, UNKNOWN }
}
