package io.github.himanshujain112.skytaps.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiCompatibleClientTest {

    private fun server() = MockWebServer().apply { start() }

    @Test
    fun `models sends bearer and custom headers and parses ids`() = runBlocking {
        val mock = server()
        try {
            mock.enqueue(MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"id":"org/model-a"},{"id":"org/model-b"}]}"""))
            val client = OpenAiCompatibleClient(
                baseUrl = mock.url("/api/v1").toString(),
                apiKey = "test-key",
                headers = mapOf("HTTP-Referer" to "https://github.com/himanshujain112/skytaps"),
                providerId = AiProviderId.OPENROUTER,
            )
            val result = client.models()
            val recorded = mock.takeRequest()
            assertEquals("Bearer test-key", recorded.getHeader("Authorization"))
            assertEquals("https://github.com/himanshujain112/skytaps", recorded.getHeader("HTTP-Referer"))
            assertEquals("/api/v1/models", recorded.path)
            assertEquals(listOf("org/model-a", "org/model-b"), result.getOrThrow())
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun `http errors map to typed ai errors`() = runBlocking {
        val mock = server()
        try {
            mock.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"bad key"}"""))
            val client = OpenAiCompatibleClient(mock.url("/v1").toString(), "bad", model = "org/model-a")
            val unauthorized = client.complete(AiRequest("act", "hi"))
            assertTrue("Expected Authentication but was $unauthorized", (unauthorized as AiResult.Failure).error is AiError.Authentication)

            mock.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "7").setBody("rate limit"))
            val limited = client.complete(AiRequest("act", "hi"))
            val rate = (limited as AiResult.Failure).error as AiError.RateLimited
            assertTrue(rate.retryable)
            assertEquals(7L, rate.retryAfterSeconds)

            mock.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))
            val unavailable = client.complete(AiRequest("act", "hi"))
            assertTrue((unavailable as AiResult.Failure).error.retryable)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun `sse deltas stream into a completed response`() = runBlocking {
        val mock = server()
        try {
            val body = listOf(
                "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}",
                "data: {\"choices\":[{\"delta\":{\"content\":\"lo\"}}]}",
                "data: [DONE]",
                "",
            ).joinToString("\n")
            mock.enqueue(MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(body))
            val client = OpenAiCompatibleClient(mock.url("/v1").toString(), "test-key", providerId = AiProviderId.OPENAI, model = "org/model-a")
            val events = client.stream(AiRequest("Be concise", "hi", stream = true)).toList()
            assertEquals("Events: $events", listOf("Hel", "lo"), events.filterIsInstance<AiStreamEvent.TextDelta>().map { it.text })
            val completed = events.filterIsInstance<AiStreamEvent.Completed>().single().response
            assertEquals("Hello", completed.text)
            assertEquals(AiProviderId.OPENAI, completed.provider)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun `complete parses chat completion content and sends request payload`() = runBlocking {
        val mock = server()
        try {
            mock.enqueue(MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"model":"org/model-a","choices":[{"message":{"role":"assistant","content":"done"}}]}"""))
            val client = OpenAiCompatibleClient(mock.url("/v1").toString(), "test-key", providerId = AiProviderId.OPENCODER)
            val response = client.complete(AiRequest("act", "hi", model = "org/model-a")).getOrThrow()
            assertEquals("done", response.text)
            val recorded = mock.takeRequest()
            assertEquals("/v1/chat/completions", recorded.path)
            val sent = recorded.body.readUtf8()
            assertTrue("Request body was: $sent", sent.contains("\"stream\":false"))
        } finally {
            mock.shutdown()
        }
    }
}
