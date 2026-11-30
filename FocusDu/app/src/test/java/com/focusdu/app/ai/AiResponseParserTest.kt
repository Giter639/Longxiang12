package com.focusdu.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiResponseParserTest {

    @Test
    fun `parses fenced json and limits suggestions to three`() {
        val insight = AiResponseParser.parseInsight(
            raw = """
                ```json
                {"summary":"The round is stable.","suggestions":["one","one","two","three","four"]}
                ```
            """.trimIndent(),
            sessionId = 7L,
            model = "deepseek-chat",
            generatedAtWall = 123L,
        )

        assertEquals("The round is stable.", insight.summary)
        assertEquals(listOf("one", "two", "three"), insight.suggestions)
        assertEquals(CoachInsightSource.DEEPSEEK, insight.source)
        assertEquals(123L, insight.generatedAtWall)
    }

    @Test
    fun `rejects response without a usable summary`() {
        val error = expectInvalidResponse("""{"summary":"  ","suggestions":["one"]}""")
        assertEquals(AiErrorKind.INVALID_RESPONSE, error.kind)
    }

    @Test
    fun `rejects malformed response`() {
        val error = expectInvalidResponse("not json")
        assertEquals(AiErrorKind.INVALID_RESPONSE, error.kind)
    }

    private fun expectInvalidResponse(raw: String): AiServiceException {
        try {
            AiResponseParser.parseInsight(raw, sessionId = 1L, model = "deepseek-chat")
        } catch (error: AiServiceException) {
            assertTrue(error.kind == AiErrorKind.INVALID_RESPONSE)
            return error
        }
        throw AssertionError("Expected AiServiceException")
    }
}
