package com.speech.nlu.provider

import android.content.Context
import com.speech.nlu.core.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.util.*

/**
 * 基于正则和规则的端侧 NLU Provider
 *
 * 完全离线运行，无需网络和 API Key。
 * 适用于：
 * - 简单指令识别（如 "打开设置"、"播放音乐"）
* - 基础实体提取（时间、数字、地点）
 * - 快速原型开发
 *
 * 不适用于：
 * - 复杂自然语言理解
 * - 多轮对话
 * - 歧义消解
 */
class LocalNluProvider : NluEngine {

    override val name: String = "Local"

    private var config: NluConfig = NluConfig()
    private var sessionContext: MutableMap<String, Any> = mutableMapOf()

    // Intent patterns: intentName -> list of regex patterns
    private val intentPatterns = mutableMapOf<String, MutableList<Regex>>()

    // Entity extractors
    private val entityExtractors = mutableListOf<EntityExtractor>()

    override var isInitialized: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: NluConfig) {
        this.config = config
        setupDefaultPatterns()
        setupDefaultExtractors()
        isInitialized = true
    }

    override suspend fun understand(text: String): NluResult {
        checkInitialized()
        val trimmedText = text.trim()
        if (trimmedText.isEmpty()) {
            return NluResult(input = text, intents = emptyList(), entities = emptyList())
        }

        // Intent matching
        val intents = matchIntents(trimmedText)

        // Entity extraction
        val entities = extractEntities(trimmedText)

        // Sentiment (simple keyword-based)
        val sentiment = analyzeSentiment(trimmedText)

        return NluResult(
            input = text,
            intents = intents,
            entities = entities,
            confidence = intents.firstOrNull()?.confidence ?: 0f,
            detectedLanguage = config.language,
            sentiment = sentiment
        )
    }

    override fun understandAsync(text: String, listener: NluListener) {
        // For local processing, we can do it synchronously
        try {
            val result = runBlocking { understand(text) }
            listener.onResult(result)
        } catch (e: Exception) {
            listener.onError(NluError(NluErrorType.UNKNOWN, message = e.message ?: "Unknown error", cause = e))
        }
    }

    override suspend fun understandBatch(texts: List<String>): List<NluResult> {
        return texts.map { understand(it) }
    }

    override suspend fun setContext(context: Map<String, Any>) {
        sessionContext.putAll(context)
    }

    override suspend fun clearContext() {
        sessionContext.clear()
    }

    override suspend fun release() {
        intentPatterns.clear()
        entityExtractors.clear()
        sessionContext.clear()
        isInitialized = false
    }

    /**
     * 注册自定义意图模式
     */
    fun addIntentPattern(intentName: String, patterns: List<String>) {
        val regexList = intentPatterns.getOrPut(intentName) { mutableListOf() }
        patterns.forEach { regexList.add(Regex(it, RegexOption.IGNORE_CASE)) }
    }

    /**
     * 注册自定义实体提取器
     */
    fun addEntityExtractor(extractor: EntityExtractor) {
        entityExtractors.add(extractor)
    }

    private fun matchIntents(text: String): List<Intent> {
        val results = mutableListOf<Pair<String, Float>>()

        for ((intentName, patterns) in intentPatterns) {
            var maxScore = 0f
            for (pattern in patterns) {
                if (pattern.containsMatchIn(text)) {
                    // Score based on match quality
                    val match = pattern.find(text)
                    val matchRatio = (match?.value?.length ?: 0).toFloat() / text.length
                    val score = (0.6f + matchRatio * 0.4f).coerceIn(0f, 1f)
                    maxScore = maxOf(maxScore, score)
                }
            }
            if (maxScore >= config.confidenceThreshold) {
                results.add(intentName to maxScore)
            }
        }

        return results
            .sortedByDescending { it.second }
            .take(config.maxIntents)
            .map { Intent(name = it.first, confidence = it.second) }
    }

    private fun extractEntities(text: String): List<Entity> {
        val entities = mutableListOf<Entity>()

        // Run custom extractors
        for (extractor in entityExtractors) {
            entities.addAll(extractor.extract(text))
        }

        return entities
            .sortedByDescending { it.confidence }
            .take(config.maxEntities)
    }

    private fun analyzeSentiment(text: String): Sentiment {
        val positiveWords = setOf("好", "棒", "喜欢", "爱", "开心", "满意", "不错", "可以", "行", "好的", "谢谢",
            "good", "great", "love", "like", "happy", "nice", "excellent", "wonderful", "perfect")
        val negativeWords = setOf("坏", "差", "讨厌", "恨", "难过", "不满", "不行", "不好", "糟糕", "垃圾",
            "bad", "hate", "terrible", "awful", "horrible", "worst", "ugly", "stupid", "annoying")

        val lowerText = text.lowercase(Locale.getDefault())
        val words = lowerText.split(Regex("\\s+|[，。！？、；：,\\.!?;:]"))

        var positiveScore = 0
        var negativeScore = 0

        for (word in words) {
            if (word in positiveWords) positiveScore++
            if (word in negativeWords) negativeScore++
        }

        val total = positiveScore + negativeScore
        if (total == 0) return Sentiment(Sentiment.Polarity.NEUTRAL, 0f)

        val score = (positiveScore - negativeScore).toFloat() / total
        val polarity = when {
            score > 0.3f -> Sentiment.Polarity.POSITIVE
            score < -0.3f -> Sentiment.Polarity.NEGATIVE
            else -> Sentiment.Polarity.NEUTRAL
        }

        return Sentiment(polarity, score)
    }

    private fun setupDefaultPatterns() {
        // 设备控制
        addIntentPattern("device.control", listOf(
            "打开(.+)", "关闭(.+)", "开启(.+)", "关掉(.+)",
            "调高(.+)", "调低(.+)", "增大(.+)", "减小(.+)",
            "turn on (.+)", "turn off (.+)", "open (.+)", "close (.+)"
        ))

        // 播放控制
        addIntentPattern("media.play", listOf(
            "播放(.+)", "放(.+)", "听(.+)", "来一[首支段](.+)",
            "play (.+)", "listen to (.+)"
        ))
        addIntentPattern("media.pause", listOf("暂停", "停止播放", "pause", "stop"))
        addIntentPattern("media.next", listOf("下一[首支]", "next"))
        addIntentPattern("media.prev", listOf("上一[首支]", "previous"))

        // 查询
        addIntentPattern("query.weather", listOf(
            "(.+)?天气(.*)", "(.+)?温度(.*)",
            "weather in (.+)", "how (.+) is the weather"
        ))
        addIntentPattern("query.time", listOf(
            "几点", "什么时间", "现在时间",
            "what time", "current time"
        ))
        addIntentPattern("query.date", listOf(
            "几[号日]", "什么日期", "今天(.*)",
            "what date", "today"
        ))

        // 导航
        addIntentPattern("navigation.goto", listOf(
            "导航到(.+)", "去(.+)", "带我去(.+)",
            "navigate to (.+)", "go to (.+)"
        ))

        // 通讯
        addIntentPattern("communication.call", listOf(
            "打[电给](.+?)[电话]*", "呼叫(.+)",
            "call (.+)", "phone (.+)"
        ))
        addIntentPattern("communication.message", listOf(
            "发[消短]信给(.+)", "给(.+)发(.+)",
            "send message to (.+)"
        ))

        // 提醒
        addIntentPattern("reminder.set", listOf(
            "提醒我(.+)", "记[得住](.+)点(.+)",
            "remind me to (.+)"
        ))

        // 帮助
        addIntentPattern("help", listOf(
            "帮助", "你能做什么", "怎么用", "help", "what can you do"
        ))
    }

    private fun setupDefaultExtractors() {
        // 数字
        addEntityExtractor(object : EntityExtractor {
            private val numberPattern = Regex("(\\d+(?:\\.\\d+)?)")
            override fun extract(text: String): List<Entity> {
                return numberPattern.findAll(text).map { match ->
                    Entity(
                        type = "number",
                        value = match.value,
                        startIndex = match.range.first,
                        endIndex = match.range.last + 1,
                        confidence = 0.9f,
                        normalizedValue = match.value
                    )
                }.toList()
            }
        })

        // 时间
        addEntityExtractor(object : EntityExtractor {
            private val timePattern = Regex("(\\d{1,2})[点时:：](\\d{1,2})?[分]?(\\d{1,2})?[秒]?")
            override fun extract(text: String): List<Entity> {
                return timePattern.findAll(text).map { match ->
                    Entity(
                        type = "time",
                        value = match.value,
                        startIndex = match.range.first,
                        endIndex = match.range.last + 1,
                        confidence = 0.85f,
                        normalizedValue = normalizeTime(match)
                    )
                }.toList()
            }

            private fun normalizeTime(match: MatchResult): String {
                val hour = match.groupValues[1].padStart(2, '0')
                val minute = match.groupValues.getOrElse(2) { "00" }.padStart(2, '0')
                val second = match.groupValues.getOrElse(3) { "00" }.padStart(2, '0')
                return "$hour:$minute:$second"
            }
        })

        // 日期
        addEntityExtractor(object : EntityExtractor {
            private val datePattern = Regex("(\\d{4})[年/-](\\d{1,2})[月/-](\\d{1,2})[日号]?|(\\d{1,2})[月/-](\\d{1,2})[日号]?")
            override fun extract(text: String): List<Entity> {
                return datePattern.findAll(text).map { match ->
                    Entity(
                        type = "date",
                        value = match.value,
                        startIndex = match.range.first,
                        endIndex = match.range.last + 1,
                        confidence = 0.8f,
                        normalizedValue = normalizeDate(match)
                    )
                }.toList()
            }

            private fun normalizeDate(match: MatchResult): String {
                return if (match.groupValues[1].isNotEmpty()) {
                    "${match.groupValues[1]}-${match.groupValues[2].padStart(2, '0')}-${match.groupValues[3].padStart(2, '0')}"
                } else {
                    val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
                    "$year-${match.groupValues[4].padStart(2, '0')}-${match.groupValues[5].padStart(2, '0')}"
                }
            }
        })

        // 联系人名称（简单匹配）
        addEntityExtractor(object : EntityExtractor {
            private val contactPattern = Regex("[给打]([\\u4e00-\\u9fa5]{2,4})[电话短信]?")
            override fun extract(text: String): List<Entity> {
                return contactPattern.findAll(text).map { match ->
                    Entity(
                        type = "contact",
                        value = match.groupValues[1],
                        startIndex = match.range.first + 1,
                        endIndex = match.range.last + 1 - 2,
                        confidence = 0.7f
                    )
                }.toList()
            }
        })

        // 位置
        addEntityExtractor(object : EntityExtractor {
            private val locationPattern = Regex("[到去在]([\\u4e00-\\u9fa5]{2,10})")
            override fun extract(text: String): List<Entity> {
                return locationPattern.findAll(text).map { match ->
                    Entity(
                        type = "location",
                        value = match.groupValues[1],
                        startIndex = match.range.first + 1,
                        endIndex = match.range.last + 1,
                        confidence = 0.65f
                    )
                }.toList()
            }
        })
    }

    private fun checkInitialized() {
        if (!isInitialized) throw NluException(
            NluError(NluErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}

/**
 * 实体提取器接口
 */
interface EntityExtractor {
    fun extract(text: String): List<Entity>
}
