package com.focusdu.app.ai

import org.json.JSONException
import org.json.JSONObject

object AiResponseParser {

    fun parseInsight(
        raw: String,
        sessionId: Long,
        model: String,
        generatedAtWall: Long = System.currentTimeMillis(),
    ): AiReportInsight {
        try {
            val json = JSONObject(extractJsonObject(raw))
            val summary = json.optString("summary").trim()
            if (summary.isBlank()) throw AiServiceException(AiErrorKind.INVALID_RESPONSE)
            val suggestions = json.optJSONArray("suggestions")
                ?.let { array ->
                    (0 until array.length()).mapNotNull { index ->
                        array.optString(index).trim().takeIf { it.isNotBlank() }
                    }
                }
                ?.distinct()
                ?.take(MAX_SUGGESTIONS)
                .orEmpty()
            if (suggestions.isEmpty()) throw AiServiceException(AiErrorKind.INVALID_RESPONSE)
            return AiReportInsight(
                sessionId = sessionId,
                summary = summary,
                suggestions = suggestions,
                model = model,
                generatedAtWall = generatedAtWall,
                source = CoachInsightSource.DEEPSEEK,
            )
        } catch (error: AiServiceException) {
            throw error
        } catch (error: JSONException) {
            throw AiServiceException(AiErrorKind.INVALID_RESPONSE, error)
        } catch (error: IllegalArgumentException) {
            throw AiServiceException(AiErrorKind.INVALID_RESPONSE, error)
        }
    }

    fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start < 0 || end <= start) throw AiServiceException(AiErrorKind.INVALID_RESPONSE)
        return trimmed.substring(start, end + 1)
    }

    private const val MAX_SUGGESTIONS = 3
}
