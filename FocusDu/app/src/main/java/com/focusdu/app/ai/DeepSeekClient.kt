package com.focusdu.app.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class ChatMessage(
    val role: String,
    val content: String,
)

/**
 * Small OpenAI-compatible client for DeepSeek chat completions.
 * Requests are non-streaming on purpose: report generation is a discrete user action.
 */
class DeepSeekClient(
    private val endpoint: String = ENDPOINT,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 45_000,
) {
    suspend fun complete(
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        maxTokens: Int = 900,
        endpointOverride: String? = null,
    ): String = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw AiServiceException(AiErrorKind.NOT_CONFIGURED)
        val connection = (URL(endpointOverride ?: endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val body = JSONObject()
                .put("model", model)
                .put("stream", false)
                .put("temperature", 0.2)
                .put("max_tokens", maxTokens)
                .put(
                    "messages",
                    JSONArray().apply {
                        messages.forEach { message ->
                            put(
                                JSONObject()
                                    .put("role", message.role)
                                    .put("content", message.content)
                            )
                        }
                    },
                )
            connection.outputStream.use { output ->
                output.write(body.toString().toByteArray(Charsets.UTF_8))
            }

            val status = connection.responseCode
            if (status !in 200..299) throw AiServiceException(status.toErrorKind())
            val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseCompletionContent(response)
        } catch (error: AiServiceException) {
            throw error
        } catch (error: SocketTimeoutException) {
            throw AiServiceException(AiErrorKind.TIMEOUT, error)
        } catch (error: IOException) {
            throw AiServiceException(AiErrorKind.NETWORK, error)
        } finally {
            connection.disconnect()
        }
    }

    private fun parseCompletionContent(response: String): String {
        try {
            val content = JSONObject(response)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content")
                .trim()
            if (content.isBlank()) throw AiServiceException(AiErrorKind.INVALID_RESPONSE)
            return content
        } catch (error: AiServiceException) {
            throw error
        } catch (error: JSONException) {
            throw AiServiceException(AiErrorKind.INVALID_RESPONSE, error)
        }
    }

    private fun Int.toErrorKind(): AiErrorKind = when (this) {
        400 -> AiErrorKind.BAD_REQUEST
        401, 403 -> AiErrorKind.AUTH
        404 -> AiErrorKind.NOT_FOUND
        408 -> AiErrorKind.TIMEOUT
        429 -> AiErrorKind.RATE_LIMITED
        502, 503, 504 -> AiErrorKind.SERVICE_UNAVAILABLE
        else -> AiErrorKind.NETWORK
    }

    companion object {
        const val ENDPOINT = "https://api.deepseek.com/chat/completions"
    }
}
