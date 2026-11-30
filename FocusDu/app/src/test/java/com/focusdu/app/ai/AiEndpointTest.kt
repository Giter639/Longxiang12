package com.focusdu.app.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class AiEndpointTest {

    @Test
    fun `blank endpoint uses the official chat completions url`() {
        assertEquals(AiEndpoint.DEFAULT, AiEndpoint.normalize(""))
    }

    @Test
    fun `base url is normalized to chat completions`() {
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            AiEndpoint.normalize("https://api.deepseek.com"),
        )
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            AiEndpoint.normalize("https://api.deepseek.com/v1"),
        )
    }

    @Test
    fun `localhost endpoint is allowed for development`() {
        assertEquals(
            "http://127.0.0.1:8080/chat/completions",
            AiEndpoint.normalize("http://127.0.0.1:8080"),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non local http endpoint is rejected`() {
        AiEndpoint.normalize("http://example.com/chat/completions")
    }
}
