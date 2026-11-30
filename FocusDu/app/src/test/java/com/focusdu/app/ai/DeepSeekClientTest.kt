package com.focusdu.app.ai

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference

class DeepSeekClientTest {

    @Test
    fun `sends an OpenAI compatible request over HTTP and reads content`() = runBlocking {
        val captured = AtomicReference<CapturedRequest>()
        val response = """{"choices":[{"message":{"content":"Hello from the model"}}]}"""

        OneShotHttpServer(200, response) { request -> captured.set(request) }.use { server ->
            val result = DeepSeekClient(
                endpoint = server.endpoint,
                connectTimeoutMs = 2_000,
                readTimeoutMs = 2_000,
            ).complete(
                apiKey = "test-key",
                model = "deepseek-chat",
                messages = listOf(ChatMessage("user", "hello")),
                maxTokens = 123,
            )

            assertEquals("Hello from the model", result)
            val request = captured.get()
            assertNotNull(request)
            assertEquals("Bearer test-key", request.headers["authorization"])
            val body = JSONObject(request.body)
            assertEquals("deepseek-chat", body.getString("model"))
            assertEquals(false, body.getBoolean("stream"))
            assertEquals(123, body.getInt("max_tokens"))
            assertEquals("user", body.getJSONArray("messages").getJSONObject(0).getString("role"))
            assertEquals("hello", body.getJSONArray("messages").getJSONObject(0).getString("content"))
        }
    }

    @Test
    fun `maps an authentication failure without parsing a sensitive response body`() = runBlocking {
        val error = OneShotHttpServer(401, """{"error":{"message":"bad key"}}""") .use { server ->
            expectAiError(server.endpoint)
        }

        assertEquals(AiErrorKind.AUTH, error.kind)
    }

    @Test
    fun `maps rate limiting to a friendly error`() = runBlocking {
        val error = OneShotHttpServer(429, """{"error":{"message":"rate limited"}}""").use { server ->
            expectAiError(server.endpoint)
        }

        assertEquals(AiErrorKind.RATE_LIMITED, error.kind)
    }

    private suspend fun expectAiError(endpoint: String): AiServiceException {
        try {
            DeepSeekClient(endpoint = endpoint, connectTimeoutMs = 2_000, readTimeoutMs = 2_000).complete(
                apiKey = "test-key",
                model = "deepseek-chat",
                messages = listOf(ChatMessage("user", "hello")),
            )
        } catch (error: AiServiceException) {
            return error
        }
        throw AssertionError("Expected AiServiceException")
    }

    private data class CapturedRequest(
        val headers: Map<String, String>,
        val body: String,
    )

    private class OneShotHttpServer(
        private val status: Int,
        private val response: String,
        private val onRequest: (CapturedRequest) -> Unit = {},
    ) : Closeable {
        private val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val endpoint = "http://127.0.0.1:${socket.localPort}/chat/completions"
        private val worker = Thread(::serve, "deepseek-http-test").apply {
            isDaemon = true
            start()
        }

        override fun close() {
            socket.close()
            worker.join(2_000)
        }

        private fun serve() {
            try {
                socket.accept().use { client ->
                    val input = BufferedInputStream(client.getInputStream())
                    val requestLine = readAsciiLine(input)
                    require(requestLine.startsWith("POST /chat/completions "))
                    val headers = buildMap {
                        while (true) {
                            val line = readAsciiLine(input)
                            if (line.isEmpty()) break
                            val separator = line.indexOf(':')
                            if (separator > 0) {
                                put(line.substring(0, separator).lowercase(), line.substring(separator + 1).trim())
                            }
                        }
                    }
                    val body = readBody(input, headers).toString(StandardCharsets.UTF_8)
                    onRequest(CapturedRequest(headers, body))
                    writeResponse(client.getOutputStream())
                }
            } catch (error: Throwable) {
                if (socket.isClosed.not()) throw error
            }
        }

        private fun writeResponse(output: java.io.OutputStream) {
            val payload = response.toByteArray(StandardCharsets.UTF_8)
            val reason = when (status) {
                200 -> "OK"
                401 -> "Unauthorized"
                429 -> "Too Many Requests"
                else -> "Error"
            }
            val headers = "HTTP/1.1 $status $reason\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${payload.size}\r\n" +
                "Connection: close\r\n\r\n"
            output.write(headers.toByteArray(StandardCharsets.US_ASCII))
            output.write(payload)
            output.flush()
        }

        private fun readBody(input: InputStream, headers: Map<String, String>): ByteArray {
            headers["content-length"]?.toIntOrNull()?.let { length ->
                return input.readNBytes(length)
            }
            if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
                val body = ByteArrayOutputStream()
                while (true) {
                    val size = readAsciiLine(input).substringBefore(';').trim().toInt(16)
                    if (size == 0) {
                        readAsciiLine(input)
                        break
                    }
                    body.write(input.readNBytes(size))
                    readAsciiLine(input)
                }
                return body.toByteArray()
            }
            return ByteArray(0)
        }

        private fun readAsciiLine(input: InputStream): String {
            val line = ByteArrayOutputStream()
            while (true) {
                val value = input.read()
                if (value < 0 || value == '\n'.code) break
                if (value != '\r'.code) line.write(value)
            }
            return line.toString(StandardCharsets.US_ASCII.name())
        }
    }
}
