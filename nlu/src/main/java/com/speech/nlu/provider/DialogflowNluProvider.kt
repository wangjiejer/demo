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
import java.util.*
import java.util.concurrent.TimeUnit

/**
 * Google Dialogflow CX NLU Provider
 *
 * 基于 Google Dialogflow CX 的自然语言理解
 * 需要 GCP Service Account 或 API Key
 *
 * @see <a href="https://cloud.google.com/dialogflow/cx/docs">Dialogflow CX</a>
 */
class DialogflowNluProvider : NluEngine {

    override val name: String = "Dialogflow"

    private var config: NluConfig = NluConfig()
    private var projectId: String = ""
    private var agentId: String = ""
    private var location: String = "global"
    private var accessToken: String = ""
    private var client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private var sessionPath: String = ""
    private var sessionId: String = UUID.randomUUID().toString()

    override var isInitialized: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: NluConfig) {
        this.config = config
        this.projectId = config.extras["projectId"] as? String
            ?: throw NluException(NluError(NluErrorType.CONFIG_ERROR, message = "Dialogflow requires 'projectId'"))
        this.agentId = config.extras["agentId"] as? String
            ?: throw NluException(NluError(NluErrorType.CONFIG_ERROR, message = "Dialogflow requires 'agentId'"))
        this.location = config.extras["location"] as? String ?: "global"
        this.accessToken = config.extras["accessToken"] as? String
            ?: throw NluException(NluError(NluErrorType.CONFIG_ERROR, message = "Dialogflow requires 'accessToken'"))
        this.sessionId = config.sessionId.ifBlank { UUID.randomUUID().toString() }

        sessionPath = "projects/$projectId/locations/$location/agents/$agentId/sessions/$sessionId"
        isInitialized = true
    }

    override suspend fun understand(text: String): NluResult {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val url = "https://${location}-dialogflow.googleapis.com/v3/$sessionPath:detectIntent"

            val requestBody = JSONObject().apply {
                put("queryInput", JSONObject().apply {
                    put("text", JSONObject().apply {
                        put("text", text)
                        put("languageCode", config.language)
                    })
                })
                put("queryParams", JSONObject().apply {
                    put("timeToLive", "300s")
                })
            }

            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $accessToken")
                .addHeader("Content-Type", "application/json")
                .post(requestBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: throw NluException(
                NluError(NluErrorType.NETWORK_ERROR, message = "Empty response from Dialogflow")
            )

            if (!response.isSuccessful) {
                throw NluException(
                    NluError(NluErrorType.NETWORK_ERROR, message = "Dialogflow error ${response.code}: $body")
                )
            }

            parseDialogflowResponse(text, body)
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
        // Dialogflow handles context through session parameters
    }

    override suspend fun clearContext() {
        sessionId = UUID.randomUUID().toString()
        sessionPath = "projects/$projectId/locations/$location/agents/$agentId/sessions/$sessionId"
    }

    override suspend fun release() {
        client.dispatcher.executorService.shutdown()
        isInitialized = false
    }

    private fun parseDialogflowResponse(input: String, body: String): NluResult {
        val json = JSONObject(body)
        val queryResult = json.optJSONObject("queryResult") ?: return NluResult(
            input = input, intents = emptyList(), entities = emptyList()
        )

        // Parse intent
        val intentName = queryResult.optString("intent", "")
        val intentConfidence = queryResult.optDouble("confidence", 0.0).toFloat()
        val intents = if (intentName.isNotBlank()) {
            listOf(Intent(name = intentName, confidence = intentConfidence))
        } else emptyList()

        // Parse entities
        val entitiesJson = queryResult.optJSONArray("parameters") ?: JSONArray()
        val entities = mutableListOf<Entity>()
        // Dialogflow CX returns entities differently; simplified parsing
        queryResult.optJSONObject("match")?.let { match ->
            match.optJSONObject("parameters")?.let { params ->
                params.keys().forEach { key ->
                    val value = params.get(key)
                    if (value is String && value.isNotBlank()) {
                        entities.add(Entity(type = key, value = value, confidence = intentConfidence))
                    }
                }
            }
        }

        // Sentiment
        val sentimentAnalysis = queryResult.optJSONObject("sentimentAnalysisResult")
        val sentiment = sentimentAnalysis?.let {
            val score = it.optDouble("score", 0.0).toFloat()
            val polarity = when {
                score > 0.25f -> Sentiment.Polarity.POSITIVE
                score < -0.25f -> Sentiment.Polarity.NEGATIVE
                else -> Sentiment.Polarity.NEUTRAL
            }
            Sentiment(polarity, score)
        }

        return NluResult(
            input = input,
            intents = intents,
            entities = entities,
            confidence = intentConfidence,
            detectedLanguage = config.language,
            sentiment = sentiment
        )
    }

    private fun checkInitialized() {
        if (!isInitialized) throw NluException(
            NluError(NluErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}
