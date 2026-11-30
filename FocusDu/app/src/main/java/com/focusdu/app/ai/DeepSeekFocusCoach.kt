package com.focusdu.app.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class DeepSeekFocusCoach(
    context: Context,
    private val settings: AiSettings,
    private val client: DeepSeekClient = DeepSeekClient(),
) {
    private val cache = context.applicationContext
        .getSharedPreferences(CACHE_NAME, Context.MODE_PRIVATE)

    suspend fun generateInsight(
        context: CoachReportContext,
        force: Boolean = false,
    ): AiReportInsight {
        if (!force) cachedInsight(context.sessionId)?.let { return it }
        val apiKey = settings.apiKey() ?: throw AiServiceException(AiErrorKind.NOT_CONFIGURED)
        val config = settings.snapshot()
        val model = config.model
        val raw = client.complete(
            apiKey = apiKey,
            model = model,
            messages = listOf(
                ChatMessage("system", INSIGHT_SYSTEM_PROMPT),
                ChatMessage(
                    "user",
                    "Use only this local report context:\n${context.toPromptText()}\n" +
                        "Return the required JSON object now.",
                ),
            ),
            maxTokens = 900,
            endpointOverride = config.endpoint,
        )
        return AiResponseParser.parseInsight(raw, context.sessionId, model).also(::cacheInsight)
    }

    suspend fun answer(
        context: CoachReportContext,
        question: String,
    ): String {
        val normalized = question.trim()
        if (normalized.isBlank()) throw AiServiceException(AiErrorKind.BAD_REQUEST)
        if (normalized.length > MAX_QUESTION_CHARS) throw AiServiceException(AiErrorKind.BAD_REQUEST)
        val apiKey = settings.apiKey() ?: throw AiServiceException(AiErrorKind.NOT_CONFIGURED)
        val config = settings.snapshot()
        return client.complete(
            apiKey = apiKey,
            model = config.model,
            messages = listOf(
                ChatMessage("system", QA_SYSTEM_PROMPT),
                ChatMessage(
                    "user",
                    "Report context:\n${context.toPromptText()}\n\nUser question:\n$normalized",
                ),
            ),
            maxTokens = 600,
            endpointOverride = config.endpoint,
        ).trim().ifBlank { throw AiServiceException(AiErrorKind.INVALID_RESPONSE) }
    }

    fun cachedInsight(sessionId: Long): AiReportInsight? {
        val raw = cache.getString(cacheKey(sessionId), null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            AiReportInsight(
                sessionId = sessionId,
                summary = json.getString("summary"),
                suggestions = json.getJSONArray("suggestions").toStringList().take(3),
                model = json.optString("model", settings.snapshot().model),
                generatedAtWall = json.optLong("generatedAtWall", 0L),
                source = CoachInsightSource.CACHED,
            )
        }.getOrNull()
    }

    private fun cacheInsight(insight: AiReportInsight) {
        val json = JSONObject()
            .put("summary", insight.summary)
            .put(
                "suggestions",
                JSONArray().apply { insight.suggestions.take(MAX_SUGGESTIONS).forEach(::put) },
            )
            .put("model", insight.model)
            .put("generatedAtWall", insight.generatedAtWall)
        cache.edit().putString(cacheKey(insight.sessionId), json.toString()).apply()
    }

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { index -> optString(index).takeIf { it.isNotBlank() } }

    private fun cacheKey(sessionId: Long): String = "insight_$sessionId"

    companion object {
        private const val CACHE_NAME = "focusdu_ai_insights"
        private const val MAX_SUGGESTIONS = 3
        private const val MAX_QUESTION_CHARS = 500
        private const val INSIGHT_SYSTEM_PROMPT =
            "You are an evidence-based focus coach. Return JSON only in the form " +
                "{\"summary\":\"...\",\"suggestions\":[\"...\"]}. Always use Simplified Chinese. " +
                "The summary must be 2-4 concise sentences and cite only supplied metrics. " +
                "Give 1-3 concrete actions with amounts or durations when the data supports them. " +
                "Do not diagnose disease, invent causes, mention hidden chain-of-thought, or discuss data not present."
        private const val QA_SYSTEM_PROMPT =
            "You are an evidence-based focus coach. Answer only from the supplied report context and the user's question. " +
                "Always use Simplified Chinese, stay concise, and explain which local metrics support the answer. " +
                "If the data cannot answer the question, say so. Do not diagnose disease, invent facts, or expose hidden reasoning."
    }
}
