package com.speech.nlu.provider

import android.content.Context
import com.speech.nlu.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Rasa NLU Provider
 *
 * 基于 Rasa 开源 NLU 引擎
 * 需要自建 Rasa 服务器
 *
 * @see <a href="https://rasa.com/docs/rasa/">Rasa</a>
 */
class RasaNluProvider : NluEngine {

    override val name: String = "Rasa"

    private var config: NluConfig = NluConfig()
    private var serverUrl: String = ""
    private var client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private var tracker: JSONObject = JSONObject()

    override var isInitialized: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: NluConfig) {
        this.config = config
        this.serverUrl = config.extras["serverUrl"] as? String
            ?: throw NluException(NluError(NluErrorType.CONFIG_ERROR, message = "Rasa requires 'serverUrl' in extras"))

        // Validate server URL
        if (!serverUrl.startsWith("http://") && !serverUrl.startsWith("https://")) {
            throw NluException(NluError(NluErrorType.CONFIG_ERROR, message = "Invalid Rasa server URL"))
        }

        isInitialized = true
    }

    override suspend fun understand(text: String): NluResult {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val url = "${serverUrl.trimEnd('/')}/model/parse"

            val requestBody = JSONObject().apply {
                put("text", text)
                if (config.sessionId.isNotBlank()) {
                    put("message_id", config.sessionId)
                }
            }

            val request = Request.Builder()
                .url(url)
                .addHeader("Content-Type", "application/json")
                .post(requestBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: throw NluException(
                NluError(NluErrorType.NETWORK_ERROR, message = "Empty response from Rasa")
            )

            if (!response.isSuccessful) {
                throw NluException(
                    NluError(NluErrorType.NETWORK_ERROR, message = "Rasa error ${response.code}: $body")
                )
            }

            parseRasaResponse(text, body)
        }
    }

    /**
     * 通过 Rasa REST API 发送消息（带对话追踪）
     */
    suspend fun sendMessage(text: String, senderId: String = "default"): NluResult {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val url = "${serverUrl.trimEnd('/')}/webhooks/rest/webhook"

            val requestBody = JSONObject().apply {
                put("sender", senderId)
                put("message", text)
            }

            val request = Request.Builder()
                .url(url)
                .addHeader("Content-Type", "application/json")
                .post(requestBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: "[]"

            // Parse Rasa response (array of bot messages)
            val messages = JSONArray(body)
            val botTexts = mutableListOf<String>()
            for (i in 0 until messages.length()) {
                val msg = messages.getJSONObject(i)
                msg.optString("text", null)?.let { botTexts.add(it) }
            }

            // Also run NLU parse for intent/entity extraction
            understand(text)
        }
    }

    override fun understandAsync(text: String, listener: NluListener) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val result = understand(text)
                listener.onResult(result)
            } catch (e: NluException) {
                listener.onError(e.error)
            } catch (e: Exception) {
                listener.onError(NluError(NluErrorType.UNKNOWN, message = e.message ?: "Unknown error", cause = e))
            }
        }
    }

    override suspend fun understandBatch(texts: List<String>): List<NluResult> {
        return texts.map { understand(it) }
    }

    override suspend fun setContext(context: Map<String, Any>) {
        context.forEach { (key, value) -> tracker.put(key, value) }
    }

    override suspend fun clearContext() {
        tracker = JSONObject()
    }

    override suspend fun release() {
        client.dispatcher.executorService.shutdown()
        isInitialized = false
    }

    private fun parseRasaResponse(input: String, body: String): NluResult {
        val json = JSONObject(body)

        // Parse intent
        val intentJson = json.optJSONObject("intent")
        val intents = if (intentJson != null) {
            listOf(Intent(
                name = intentJson.getString("name"),
                confidence = intentJson.getDouble("confidence").toFloat()
            ))
        } else emptyList()

        // Parse entities
        val entitiesJson = json.optJSONArray("entities") ?: JSONArray()
        val entities = mutableListOf<Entity>()
        for (i in 0 until entitiesJson.length()) {
            val e = entitiesJson.getJSONObject(i)
            entities.add(Entity(
                type = e.optString("entity", "unknown"),
                value = e.optString("value", ""),
                startIndex = e.optInt("start", 0),
                endIndex = e.optInt("end", 0),
                confidence = e.optDouble("confidence", 0.0).toFloat(),
                normalizedValue = e.optString("value", "")
            ))
        }

        // Parse text
        val text = json.optString("text", input)

        return NluResult(
            input = text,
            intents = intents,
            entities = entities,
            confidence = intents.firstOrNull()?.confidence ?: 0f,
            detectedLanguage = config.language,
            sentiment = null
        )
    }

    private fun checkInitialized() {
        if (!isInitialized) throw NluException(
            NluError(NluErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}
