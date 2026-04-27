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
import org.json.JSONObject
import java.security.MessageDigest
import java.util.*
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 科大讯飞 NLU Provider
 *
 * 基于讯飞自然语言理解服务
 * 支持意图识别、实体提取、情感分析
 * 需要 AppId + ApiKey + ApiSecret
 *
 * @see <a href="https://www.xfyun.cn/doc/nlp/xfnlp/API.html">讯飞NLU</a>
 */
class IflytekNluProvider : NluEngine {

    override val name: String = "iFlytek"

    private var config: NluConfig = NluConfig()
    private var appId: String = ""
    private var apiKey: String = ""
    private var apiSecret: String = ""
    private var client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    override var isInitialized: Boolean = false
        private set

    override suspend fun initialize(context: Context, config: NluConfig) {
        this.config = config
        this.appId = config.extras["appId"] as? String
            ?: throw NluException(NluError(NluErrorType.CONFIG_ERROR, message = "iFlytek NLU requires 'appId'"))
        this.apiKey = config.extras["apiKey"] as? String
            ?: throw NluException(NluError(NluErrorType.CONFIG_ERROR, message = "iFlytek NLU requires 'apiKey'"))
        this.apiSecret = config.extras["apiSecret"] as? String
            ?: throw NluException(NluError(NluErrorType.CONFIG_ERROR, message = "iFlytek NLU requires 'apiSecret'"))

        isInitialized = true
    }

    override suspend fun understand(text: String): NluResult {
        checkInitialized()
        return withContext(Dispatchers.IO) {
            val url = buildUrl()
            val curTime = (System.currentTimeMillis() / 1000).toString()

            val param = JSONObject().apply {
                put("header", JSONObject().apply {
                    put("app_id", appId)
                    put("status", 3)
                    put("res_id", "iflytek_nlp")
                })
                put("parameter", JSONObject().apply {
                    put("nlp", JSONObject().apply {
                        put("result_length", config.maxIntents)
                    })
                })
                put("payload", JSONObject().apply {
                    put("text", Base64.getEncoder().encodeToString(text.toByteArray()))
                })
            }

            val checkSum = md5(apiKey + curTime + param.toString())

            val request = Request.Builder()
                .url(url)
                .addHeader("Content-Type", "application/json")
                .addHeader("X-Appid", appId)
                .addHeader("X-CurTime", curTime)
                .addHeader("X-Param", Base64.getEncoder().encodeToString(param.toString().toByteArray()))
                .addHeader("X-CheckSum", checkSum)
                .post(param.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: throw NluException(
                NluError(NluErrorType.NETWORK_ERROR, message = "Empty response from iFlytek NLU")
            )

            if (!response.isSuccessful) {
                throw NluException(
                    NluError(NluErrorType.NETWORK_ERROR, message = "iFlytek NLU error ${response.code}: $body")
                )
            }

            parseIflytekResponse(text, body)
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
        // iFlytek NLU context managed via session
    }

    override suspend fun clearContext() {}

    override suspend fun release() {
        client.dispatcher.executorService.shutdown()
        isInitialized = false
    }

    private fun parseIflytekResponse(input: String, body: String): NluResult {
        val json = JSONObject(body)
        val header = json.optJSONObject("header")
        val code = header?.optInt("code", -1) ?: -1

        if (code != 0) {
            throw NluException(
                NluError(NluErrorType.NETWORK_ERROR, message = "iFlytek NLU error code: $code")
            )
        }

        val payload = json.optJSONObject("payload") ?: return NluResult(
            input = input, intents = emptyList(), entities = emptyList()
        )

        val nlpResult = payload.optJSONObject("nlp_result")
        val textResult = nlpResult?.optString("text", "") ?: ""

        // Parse intent and entities from iFlytek's response format
        val intents = mutableListOf<Intent>()
        val entities = mutableListOf<Entity>()

        // iFlytek returns structured NLU results
        nlpResult?.optJSONObject("intent")?.let { intentObj ->
            intentObj.keys().forEach { key ->
                val confidence = intentObj.optDouble(key, 0.0).toFloat()
                if (confidence >= config.confidenceThreshold) {
                    intents.add(Intent(name = key, confidence = confidence))
                }
            }
        }

        // Parse entities
        nlpResult?.optJSONArray("entities")?.let { entitiesArr ->
            for (i in 0 until entitiesArr.length()) {
                val e = entitiesArr.getJSONObject(i)
                entities.add(Entity(
                    type = e.optString("type", "unknown"),
                    value = e.optString("value", ""),
                    confidence = e.optDouble("confidence", 0.0).toFloat()
                ))
            }
        }

        return NluResult(
            input = input,
            intents = intents.sortedByDescending { it.confidence },
            entities = entities,
            confidence = intents.firstOrNull()?.confidence ?: 0f,
            detectedLanguage = config.language
        )
    }

    private fun buildUrl(): String {
        return "https://api.xf-yun.com/v1/private/ise"
    }

    private fun md5(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun checkInitialized() {
        if (!isInitialized) throw NluException(
            NluError(NluErrorType.CONFIG_ERROR, message = "Engine not initialized")
        )
    }
}
