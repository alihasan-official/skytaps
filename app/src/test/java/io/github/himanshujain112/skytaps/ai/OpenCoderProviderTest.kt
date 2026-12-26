package io.github.himanshujain112.skytaps.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCoderProviderTest {

    @Test
    fun `configure requires base url api key and model`() = runBlocking {
        val provider = OpenCoderProvider()
        val noUrl = provider.configure(AiProviderConfig(AiProviderId.OPENCODER, "codex-mini", apiKey = "k"))
        assertTrue((noUrl as AiResult.Failure).error is AiError.InvalidRequest)

        val noKey = provider.configure(AiProviderConfig(AiProviderId.OPENCODER, "codex-mini", apiKey = "", baseUrl = "https://coder.example/v1"))
        assertTrue((noKey as AiResult.Failure).error is AiError.Authentication)

        val badScheme = provider.configure(AiProviderConfig(AiProviderId.OPENCODER, "codex-mini", apiKey = "k", baseUrl = "ftp://coder.example/v1"))
        assertTrue((badScheme as AiResult.Failure).error is AiError.InvalidRequest)

        val wrongId = provider.configure(AiProviderConfig(AiProviderId.OPENAI, "codex-mini", apiKey = "k", baseUrl = "https://coder.example/v1"))
        assertTrue((wrongId as AiResult.Failure).error is AiError.InvalidRequest)

        val ok = provider.configure(AiProviderConfig(AiProviderId.OPENCODER, "codex-mini", apiKey = "k", baseUrl = "https://coder.example/v1"))
        assertTrue(ok.isSuccess)
    }

    @Test
    fun `conservative defaults disable vision and audio`() {
        val caps = OpenCoderProvider().capabilities
        assertTrue(caps.streaming)
        assertFalse(caps.vision)
        assertFalse(caps.audio)
        assertTrue(caps.tools)
    }

    @Test
    fun `vision and audio are rejected before any network call`() = runBlocking {
        val mock = MockWebServer().apply { start() }
        try {
            val provider = OpenCoderProvider()
            provider.configure(AiProviderConfig(AiProviderId.OPENCODER, "codex-mini", apiKey = "k", baseUrl = mock.url("/v1").toString()))

            val imageRequest = AiRequest("act", "look", images = listOf("jpeg"), stream = true)
            val complete = provider.complete(imageRequest)
            assertTrue((complete as AiResult.Failure).error is AiError.UnsupportedCapability)

            val streamEvents = provider.stream(imageRequest).toList()
            assertTrue(streamEvents.single() is AiStreamEvent.Failed)
            assertTrue((streamEvents.single() as AiStreamEvent.Failed).error is AiError.UnsupportedCapability)

            val audio = provider.complete(AiRequest("act", "listen", audio = true))
            assertTrue((audio as AiResult.Failure).error is AiError.UnsupportedCapability)
            assertEquals(0, mock.requestCount)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun `complete uses configured base url model and key without openrouter headers`() = runBlocking {
        val mock = MockWebServer().apply { start() }
        try {
            mock.enqueue(MockResponse()
                .setResponseCode(200)
                .setBody("""{"model":"codex-mini","choices":[{"message":{"role":"assistant","content":"patched"}}]}"""))
            val provider = OpenCoderProvider()
            provider.configure(AiProviderConfig(
                id = AiProviderId.OPENCODER,
                model = "codex-mini",
                apiKey = "oc-key",
                baseUrl = mock.url("/custom/v1").toString(),
                extraHeaders = mapOf("X-Custom" to "yes"),
            ))
            val result = provider.complete(AiRequest("act", "hi"))
            assertEquals("patched", result.getOrThrow().text)
            assertEquals(AiProviderId.OPENCODER, result.getOrThrow().provider)
            val recorded = mock.takeRequest()
            assertEquals("/custom/v1/chat/completions", recorded.path)
            assertEquals("Bearer oc-key", recorded.getHeader("Authorization"))
            assertEquals("yes", recorded.getHeader("X-Custom"))
            assertNull(recorded.getHeader("HTTP-Referer"))
            assertTrue(recorded.body.readUtf8().contains("\"model\":\"codex-mini\""))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun `explicit capabilities can opt into vision when supported`() = runBlocking {
        val mock = MockWebServer().apply { start() }
        try {
            mock.enqueue(MockResponse().setResponseCode(200).setBody("""{"model":"m","choices":[{"message":{"role":"assistant","content":"seen"}}]}"""))
            val provider = OpenCoderProvider(capabilities = AiCapabilities(streaming = true, vision = true, tools = true))
            provider.configure(AiProviderConfig(AiProviderId.OPENCODER, "m", apiKey = "k", baseUrl = mock.url("/v1").toString()))
            val result = provider.complete(AiRequest("act", "look", images = listOf("jpeg")))
            assertEquals("seen", result.getOrThrow().text)
        } finally {
            mock.shutdown()
        }
    }
}
