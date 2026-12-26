package io.github.himanshujain112.skytaps.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AiProviderRouterTest {

    private class ScriptedProvider(
        override val id: AiProviderId,
        override val capabilities: AiCapabilities = AiCapabilities(streaming = true, vision = true, tools = true),
        private val streamHandler: ((Int, AiRequest) -> Flow<AiStreamEvent>)? = null,
        private val handler: suspend (Int, AiRequest) -> AiResult<AiResponse>,
    ) : AiProvider {
        val calls = AtomicInteger(0)
        override suspend fun configure(config: AiProviderConfig) = AiResult.Success(Unit)
        override suspend fun complete(request: AiRequest): AiResult<AiResponse> {
            val attempt = calls.incrementAndGet()
            validate(request)?.let { return AiResult.Failure(it) }
            return handler(attempt, request)
        }
        override fun stream(request: AiRequest): Flow<AiStreamEvent> {
            val attempt = calls.incrementAndGet()
            validate(request)?.let { return flow { emit(AiStreamEvent.Failed(it)) } }
            val custom = streamHandler
            if (custom != null) return custom(attempt, request)
            return flow {
                val result = handler(attempt, request)
                when (result) {
                    is AiResult.Success -> {
                        emit(AiStreamEvent.TextDelta(result.value.text))
                        emit(AiStreamEvent.Completed(result.value))
                    }
                    is AiResult.Failure -> emit(AiStreamEvent.Failed(result.error))
                }
            }
        }
    }

    private fun ok(id: AiProviderId, text: String = "ok") =
        AiResult.Success(AiResponse(text = text, provider = id, model = "m"))

    @Test
    fun `vision request falls back from opencoder to openrouter without hitting opencoder`() = runBlocking {
        val coderServer = MockWebServer().apply { start() }
        val routerServer = MockWebServer().apply { start() }
        try {
            routerServer.enqueue(MockResponse()
                .setResponseCode(200)
                .setBody("""{"model":"org/vision-model","choices":[{"message":{"role":"assistant","content":"described"}}]}"""))
            val coder = OpenCoderProvider()
            coder.configure(AiProviderConfig(AiProviderId.OPENCODER, "codex-mini", apiKey = "k", baseUrl = coderServer.url("/v1").toString()))
            val router = OpenRouterProvider()
            router.configure(AiProviderConfig(AiProviderId.OPENROUTER, "org/vision-model", apiKey = "or", baseUrl = routerServer.url("/api/v1").toString()))
            val client = AiProviderRouter(providers = listOf(coder, router), sleep = {})
            val result = client.complete(
                AiRequest("describe", "what is this", images = listOf("jpeg")),
                preferred = listOf(AiProviderId.OPENCODER, AiProviderId.OPENROUTER),
            )
            assertEquals("described", result.getOrThrow().text)
            assertEquals(AiProviderId.OPENROUTER, result.getOrThrow().provider)
            assertEquals(0, coderServer.requestCount)
            val recorded = routerServer.takeRequest()
            assertEquals("/api/v1/chat/completions", recorded.path)
            assertEquals(OpenRouterProvider.ATTRIBUTION_TITLE, recorded.getHeader("X-Title"))
        } finally {
            coderServer.shutdown()
            routerServer.shutdown()
        }
    }

    @Test
    fun `rate limit retries with retry after delay then succeeds`() = runBlocking {
        val delays = mutableListOf<Long>()
        val provider = ScriptedProvider(AiProviderId.OPENCODER) { attempt, _ ->
            if (attempt == 1) AiResult.Failure(AiError.RateLimited("slow down", retryAfterSeconds = 2))
            else ok(AiProviderId.OPENCODER, "after-retry")
        }
        val router = AiProviderRouter(
            providers = listOf(provider),
            maxAttempts = 2,
            baseDelayMs = 100,
            maxDelayMs = 300,
            sleep = { delays.add(it) },
        )
        val result = router.complete(AiRequest("act", "hi"))
        assertEquals("after-retry", result.getOrThrow().text)
        assertEquals(2, provider.calls.get())
        assertEquals(listOf(300L), delays)
    }

    @Test
    fun `server errors retry exponentially and then fall back`() = runBlocking {
        val delays = mutableListOf<Long>()
        val primary = ScriptedProvider(AiProviderId.OPENAI) { _, _ ->
            AiResult.Failure(AiError.Provider(AiProviderId.OPENAI, "unavailable", 503))
        }
        val secondary = ScriptedProvider(AiProviderId.OPENROUTER) { _, _ -> ok(AiProviderId.OPENROUTER, "fallback") }
        val router = AiProviderRouter(
            providers = listOf(primary, secondary),
            maxAttempts = 3,
            baseDelayMs = 100,
            maxDelayMs = 1_000,
            sleep = { delays.add(it) },
        )
        val result = router.complete(AiRequest("act", "hi"))
        assertEquals("fallback", result.getOrThrow().text)
        assertEquals(AiProviderId.OPENROUTER, result.getOrThrow().provider)
        assertEquals(3, primary.calls.get())
        assertEquals(1, secondary.calls.get())
        assertEquals(listOf(100L, 200L), delays)
    }

    @Test
    fun `authentication failures do not retry the same provider but fall back once`() = runBlocking {
        val delays = mutableListOf<Long>()
        val primary = ScriptedProvider(AiProviderId.OPENAI) { _, _ ->
            AiResult.Failure(AiError.Authentication("bad key"))
        }
        val secondary = ScriptedProvider(AiProviderId.OPENCODER) { _, _ -> ok(AiProviderId.OPENCODER, "next") }
        val router = AiProviderRouter(providers = listOf(primary, secondary), maxAttempts = 3, sleep = { delays.add(it) })
        val result = router.complete(AiRequest("act", "hi"))
        assertEquals("next", result.getOrThrow().text)
        assertEquals(1, primary.calls.get())
        assertEquals(1, secondary.calls.get())
        assertTrue(delays.isEmpty())
    }

    @Test
    fun `invalid request is returned immediately without trying other providers`() = runBlocking {
        val primary = ScriptedProvider(AiProviderId.OPENAI) { _, _ ->
            AiResult.Failure(AiError.InvalidRequest("bad payload"))
        }
        val secondary = ScriptedProvider(AiProviderId.OPENROUTER) { _, _ -> ok(AiProviderId.OPENROUTER, "should-not-run") }
        val router = AiProviderRouter(providers = listOf(primary, secondary), sleep = {})
        val result = router.complete(AiRequest("act", "hi"))
        assertTrue((result as AiResult.Failure).error is AiError.InvalidRequest)
        assertEquals(1, primary.calls.get())
        assertEquals(0, secondary.calls.get())
    }

    @Test
    fun `blank input fails validation before any provider is called`() = runBlocking {
        val primary = ScriptedProvider(AiProviderId.OPENAI) { _, _ -> ok(AiProviderId.OPENAI) }
        val router = AiProviderRouter(providers = listOf(primary), sleep = {})
        val result = router.complete(AiRequest("act", "   "))
        assertTrue((result as AiResult.Failure).error is AiError.InvalidRequest)
        assertEquals(0, primary.calls.get())
    }

    @Test
    fun `no capable provider returns unsupported capability`() = runBlocking {
        val textOnly = ScriptedProvider(
            id = AiProviderId.OPENCODER,
            capabilities = AiCapabilities(streaming = true),
        ) { _, _ -> ok(AiProviderId.OPENCODER) }
        val router = AiProviderRouter(providers = listOf(textOnly), sleep = {})
        val result = router.complete(AiRequest("act", "look", images = listOf("jpeg")))
        assertTrue((result as AiResult.Failure).error is AiError.UnsupportedCapability)
        assertEquals(0, textOnly.calls.get())
    }

    @Test
    fun `stream skips incapable provider and completes on fallback`() = runBlocking {
        val coder = ScriptedProvider(
            id = AiProviderId.OPENCODER,
            capabilities = AiCapabilities(streaming = true, vision = false, tools = true),
        ) { _, _ -> ok(AiProviderId.OPENCODER) }
        val openRouter = ScriptedProvider(AiProviderId.OPENROUTER) { _, _ -> ok(AiProviderId.OPENROUTER, "streamed") }
        val router = AiProviderRouter(providers = listOf(coder, openRouter), sleep = {})
        val events = router.stream(
            AiRequest("act", "look", images = listOf("jpeg"), stream = true),
            preferred = listOf(AiProviderId.OPENCODER, AiProviderId.OPENROUTER),
        ).toList()
        assertEquals(listOf("streamed"), events.filterIsInstance<AiStreamEvent.TextDelta>().map { it.text })
        assertEquals(AiProviderId.OPENROUTER, events.filterIsInstance<AiStreamEvent.Completed>().single().response.provider)
        assertEquals(0, coder.calls.get())
    }

    @Test
    fun `stream retries before any content but does not duplicate partial deltas`() = runBlocking {
        val delays = mutableListOf<Long>()
        val flaky = ScriptedProvider(
            id = AiProviderId.OPENAI,
            handler = { _, _ -> ok(AiProviderId.OPENAI) },
            streamHandler = { attempt, _ ->
                flow {
                    if (attempt == 1) {
                        emit(AiStreamEvent.Failed(AiError.Network("dropped")))
                    } else {
                        emit(AiStreamEvent.TextDelta("clean"))
                        emit(AiStreamEvent.Completed(AiResponse("clean", AiProviderId.OPENAI, "m")))
                    }
                }
            },
        )
        val router = AiProviderRouter(providers = listOf(flaky), maxAttempts = 2, baseDelayMs = 50, sleep = { delays.add(it) })
        val events = router.stream(AiRequest("act", "hi", stream = true)).toList()
        assertEquals(listOf("clean"), events.filterIsInstance<AiStreamEvent.TextDelta>().map { it.text })
        assertEquals(2, flaky.calls.get())
        assertEquals(listOf(50L), delays)

        val partial = ScriptedProvider(
            id = AiProviderId.OPENROUTER,
            handler = { _, _ -> ok(AiProviderId.OPENROUTER) },
            streamHandler = { _, _ ->
                flow {
                    emit(AiStreamEvent.TextDelta("half"))
                    emit(AiStreamEvent.Failed(AiError.Network("cut")))
                }
            },
        )
        val backup = ScriptedProvider(AiProviderId.OPENAI) { _, _ -> ok(AiProviderId.OPENAI, "no") }
        val router2 = AiProviderRouter(providers = listOf(partial, backup), maxAttempts = 3, sleep = { delays.add(it) })
        val events2 = router2.stream(AiRequest("act", "hi", stream = true)).toList()
        assertEquals(listOf("half"), events2.filterIsInstance<AiStreamEvent.TextDelta>().map { it.text })
        assertTrue(events2.last() is AiStreamEvent.Failed)
        assertEquals(0, backup.calls.get())
    }
}
