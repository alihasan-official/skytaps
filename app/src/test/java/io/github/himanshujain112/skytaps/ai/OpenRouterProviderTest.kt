package io.github.himanshujain112.skytaps.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterProviderTest {

    @Test
    fun `slug validation requires an org prefix and no whitespace`() {
        assertTrue(OpenRouterProvider.isValidModelSlug("openai/gpt-6-luna"))
        assertTrue(OpenRouterProvider.isValidModelSlug("google/gemini-3.8-flash:free"))
        assertFalse(OpenRouterProvider.isValidModelSlug("gpt-6-luna"))
        assertFalse(OpenRouterProvider.isValidModelSlug("/gpt-6-luna"))
        assertFalse(OpenRouterProvider.isValidModelSlug("openai/"))
        assertFalse(OpenRouterProvider.isValidModelSlug("openai /gpt-6-luna"))
        assertFalse(OpenRouterProvider.isValidModelSlug("openai/gpt/extra"))
        assertFalse(OpenRouterProvider.isValidModelSlug(""))
    }

    @Test
    fun `configure validates key id and slug`() = runBlocking {
        val provider = OpenRouterProvider()
        val wrongId = provider.configure(AiProviderConfig(AiProviderId.OPENAI, "org/model", apiKey = "k"))
        assertTrue((wrongId as AiResult.Failure).error is AiError.InvalidRequest)

        val noKey = provider.configure(AiProviderConfig(AiProviderId.OPENROUTER, "org/model", apiKey = " "))
        assertTrue((noKey as AiResult.Failure).error is AiError.Authentication)

        val badSlug = provider.configure(AiProviderConfig(AiProviderId.OPENROUTER, "model", apiKey = "k"))
        assertTrue((badSlug as AiResult.Failure).error is AiError.InvalidRequest)

        val ok = provider.configure(AiProviderConfig(AiProviderId.OPENROUTER, "org/model", apiKey = "k"))
        assertTrue(ok.isSuccess)
    }

    @Test
    fun `complete sends attribution headers and org model`() = runBlocking {
        val mock = MockWebServer().apply { start() }
        try {
            mock.enqueue(MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"model":"org/model-a","choices":[{"message":{"role":"assistant","content":"ok"}}]}"""))
            val provider = OpenRouterProvider()
            assertTrue(provider.configure(AiProviderConfig(
                id = AiProviderId.OPENROUTER,
                model = "org/model-a",
                apiKey = "or-key",
                baseUrl = mock.url("/api/v1").toString(),
            )).isSuccess)
            val result = provider.complete(AiRequest("act", "hi"))
            assertEquals("ok", result.getOrThrow().text)
            assertEquals(AiProviderId.OPENROUTER, result.getOrThrow().provider)
            val recorded = mock.takeRequest()
            assertEquals("/api/v1/chat/completions", recorded.path)
            assertEquals("Bearer or-key", recorded.getHeader("Authorization"))
            assertEquals(OpenRouterProvider.ATTRIBUTION_REFERER, recorded.getHeader("HTTP-Referer"))
            assertEquals(OpenRouterProvider.ATTRIBUTION_TITLE, recorded.getHeader("X-Title"))
            assertTrue(recorded.body.readUtf8().contains("\"model\":\"org/model-a\""))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun `capabilities expose vision tools and streaming and guard requests`() = runBlocking {
        val provider = OpenRouterProvider()
        val caps = provider.capabilities
        assertTrue(caps.streaming)
        assertTrue(caps.vision)
        assertTrue(caps.tools)
        assertFalse(caps.audio)
        val vision = AiRequest("act", "look", images = listOf("jpeg"), tools = listOf("phone"), stream = true)
        assertEquals(null, provider.validate(vision))
        assertTrue(provider.complete(vision) is AiResult.Failure)
        val events = provider.stream(vision).toList()
        assertTrue(events.single() is AiStreamEvent.Failed)
    }

    @Test
    fun `models lists provider models through the configured endpoint`() = runBlocking {
        val mock = MockWebServer().apply { start() }
        try {
            mock.enqueue(MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"org/model-a"},{"id":"org/model-b"}]}"""))
            val provider = OpenRouterProvider()
            provider.configure(AiProviderConfig(AiProviderId.OPENROUTER, "org/model-a", apiKey = "or-key", baseUrl = mock.url("/api/v1").toString()))
            assertEquals(listOf("org/model-a", "org/model-b"), provider.models().getOrThrow())
        } finally {
            mock.shutdown()
        }
    }
}
