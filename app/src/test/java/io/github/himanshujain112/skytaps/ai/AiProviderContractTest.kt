package io.github.himanshujain112.skytaps.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderContractTest {

    @Test
    fun `provider ids cover configured backends and expose base urls`() {
        assertEquals("https://api.openai.com/v1", AiProviderId.OPENAI.defaultBaseUrl)
        assertEquals("https://openrouter.ai/api/v1", AiProviderId.OPENROUTER.defaultBaseUrl)
        assertNull(AiProviderId.OPENCODER.defaultBaseUrl)
        assertTrue(AiProviderId.GEMINI.requiresApiKey)
    }

    @Test
    fun `capabilities reject unsupported request features`() {
        val textOnly = AiCapabilities(streaming = true)
        val blank = AiRequest(instructions = "act", input = "   ")
        assertTrue(blank.usesVision.not())
        assertEquals("Request input must not be blank.",
            (textOnly.supportError(blank) as? AiError.InvalidRequest)?.message)

        val streamingAudio = AiRequest(instructions = "act", input = "hi", audio = true, stream = true)
        assertTrue((textOnly.supportError(streamingAudio) as? AiError.UnsupportedCapability)?.message!!.contains("Audio"))

        val visionTools = AiRequest(instructions = "act", input = "hi", images = listOf("jpeg"), tools = listOf("phone"))
        assertTrue(visionTools.usesVision)
        assertTrue(visionTools.usesTools)
        assertTrue((textOnly.supportError(visionTools) as? AiError.UnsupportedCapability)?.message!!.contains("Images"))

        val full = AiCapabilities(streaming = true, audio = true, vision = true, tools = true)
        assertNull(full.supportError(streamingAudio))
        assertNull(full.supportError(visionTools))
    }

    @Test
    fun `provider config redacts api key in string representation`() {
        val config = AiProviderConfig(
            id = AiProviderId.OPENROUTER,
            apiKey = "sk-antisecret-value",
            model = "openai/gpt-6-luna",
            baseUrl = "https://openrouter.ai/api/v1",
        )
        assertFalse(config.toString().contains("antisecret-value"))
        assertTrue(config.toString().contains("OPENROUTER"))
    }

    @Test
    fun `error retryability distinguishes transient and permanent failures`() {
        assertTrue(AiError.RateLimited("slow down").retryable)
        assertTrue(AiError.Network("timeout").retryable)
        assertFalse(AiError.Authentication("bad key").retryable)
        assertFalse(AiError.UnsupportedCapability("no vision").retryable)
        assertFalse(AiError.Provider(AiProviderId.OPENAI, "bad request", 400).retryable)
    }

    @Test
    fun `result exposes success value or typed failure`() {
        val ok: AiResult<String> = AiResult.Success("done")
        val bad: AiResult<String> = AiResult.Failure(AiError.Authentication("bad key"))
        assertTrue(ok.isSuccess)
        assertEquals("done", ok.getOrNull())
        assertEquals("done", ok.getOrThrow())
        assertFalse(bad.isSuccess)
        assertNull(bad.getOrNull())
        assertEquals("bad key", (bad as AiResult.Failure).error.message)
    }

    @Test
    fun `provider default validation uses declared capabilities`() = runBlocking {
        val provider = object : AiProvider {
            override val id = AiProviderId.OPENCODER
            override val capabilities = AiCapabilities(streaming = true, tools = true)
            override suspend fun configure(config: AiProviderConfig) = AiResult.Success(Unit)
            override suspend fun complete(request: AiRequest) = AiResult.Success(
                AiResponse(text = "ok", provider = id, model = "codex-mini")
            )
            override fun stream(request: AiRequest): Flow<AiStreamEvent> = flowOf(
                AiStreamEvent.TextDelta("ok"),
                AiStreamEvent.Completed(AiResponse("ok", id, "codex-mini")),
            )
        }
        assertNull(provider.validate(AiRequest("act", "hi", tools = listOf("phone"), stream = true)))
        assertTrue(provider.validate(AiRequest("act", "hi", images = listOf("jpeg"))) is AiError.UnsupportedCapability)
        val result = provider.complete(AiRequest("act", "hi"))
        assertEquals("ok", result.getOrThrow().text)
    }

    @Test
    fun `stream events carry terminal failures`() {
        val events = listOf(
            AiStreamEvent.Ready,
            AiStreamEvent.TextDelta("part"),
            AiStreamEvent.AudioChunk(byteArrayOf(1, 2)),
            AiStreamEvent.ToolCall("phone", "{\"action\":\"observe\"}"),
            AiStreamEvent.Completed(AiResponse("part", AiProviderId.OPENAI, "gpt-6-luna")),
            AiStreamEvent.Failed(AiError.Network("dropped")),
        )
        assertEquals(6, events.size)
        assertEquals(2, (events[2] as AiStreamEvent.AudioChunk).pcm.size)
        assertTrue((events[5] as AiStreamEvent.Failed).error.retryable)
    }
}
