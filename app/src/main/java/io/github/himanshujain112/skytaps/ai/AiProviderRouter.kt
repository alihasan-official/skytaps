package io.github.himanshujain112.skytaps.ai

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Routes AI requests across registered providers with capability gating, bounded retries with
 * exponential backoff for transient failures (429/5xx/network), and provider fallback.
 */
class AiProviderRouter(
    private val providers: List<AiProvider>,
    private val maxAttempts: Int = 3,
    private val baseDelayMs: Long = 250L,
    private val maxDelayMs: Long = 10_000L,
    private val sleep: suspend (Long) -> Unit = { if (it > 0) delay(it) },
) {
    private val byId: Map<AiProviderId, AiProvider> = providers.associateBy { it.id }

    fun providerIds(): List<AiProviderId> = providers.map { it.id }

    fun provider(id: AiProviderId): AiProvider? = byId[id]

    suspend fun configure(configs: List<AiProviderConfig>): Map<AiProviderId, AiResult<Unit>> =
        configs.associate { config ->
            val provider = byId[config.id]
            config.id to (provider?.configure(config)
                ?: AiResult.Failure(AiError.InvalidRequest("No provider registered for ${config.id}.")))
        }

    suspend fun complete(
        request: AiRequest,
        preferred: List<AiProviderId>? = null,
    ): AiResult<AiResponse> {
        var lastError: AiError? = null
        var lastCapabilityError: AiError? = null
        for (provider in ordered(preferred)) {
            val validation = provider.validate(request)
            if (validation != null) {
                if (validation is AiError.UnsupportedCapability) {
                    lastCapabilityError = validation
                    continue
                }
                return AiResult.Failure(validation)
            }
            var attempt = 0
            while (true) {
                val result = provider.complete(request)
                if (result is AiResult.Success) return result
                val error = (result as AiResult.Failure).error
                if (error.retryable && attempt + 1 < maxAttempts) {
                    sleep(delayFor(error, attempt))
                    attempt++
                    continue
                }
                if (error.retryable || error is AiError.Authentication) {
                    lastError = error
                    break
                }
                return result
            }
        }
        return AiResult.Failure(
            lastError ?: lastCapabilityError
            ?: AiError.UnsupportedCapability("No provider supports this request."),
        )
    }

    fun stream(
        request: AiRequest,
        preferred: List<AiProviderId>? = null,
    ): Flow<AiStreamEvent> = flow {
        var lastError: AiError? = null
        var lastCapabilityError: AiError? = null
        var readyEmitted = false
        for (provider in ordered(preferred)) {
            val validation = provider.validate(request)
            if (validation != null) {
                if (validation is AiError.UnsupportedCapability) {
                    lastCapabilityError = validation
                    continue
                }
                emit(AiStreamEvent.Failed(validation))
                return@flow
            }
            var attempt = 0
            while (true) {
                var emittedContent = false
                var terminal: AiStreamEvent? = null
                provider.stream(request).collect { event ->
                    when (event) {
                        AiStreamEvent.Ready -> if (!readyEmitted) {
                            readyEmitted = true
                            emit(AiStreamEvent.Ready)
                        }
                        is AiStreamEvent.TextDelta, is AiStreamEvent.AudioChunk, is AiStreamEvent.ToolCall -> {
                            emittedContent = true
                            emit(event)
                        }
                        is AiStreamEvent.Completed -> {
                            terminal = event
                            emit(event)
                        }
                        is AiStreamEvent.Failed -> terminal = event
                    }
                }
                when (val end = terminal) {
                    is AiStreamEvent.Completed -> return@flow
                    is AiStreamEvent.Failed -> {
                        val error = end.error
                        if (emittedContent) {
                            emit(end)
                            return@flow
                        }
                        if (error.retryable && attempt + 1 < maxAttempts) {
                            sleep(delayFor(error, attempt))
                            attempt++
                            continue
                        }
                        if (error.retryable || error is AiError.Authentication) {
                            lastError = error
                            break
                        }
                        emit(end)
                        return@flow
                    }
                    else -> {
                        val error = AiError.Network("Stream ended without a terminal event.")
                        if (attempt + 1 < maxAttempts) {
                            sleep(delayFor(error, attempt))
                            attempt++
                            continue
                        }
                        lastError = error
                        break
                    }
                }
            }
        }
        emit(AiStreamEvent.Failed(lastError ?: lastCapabilityError
            ?: AiError.UnsupportedCapability("No provider supports this request.")))
    }

    private fun ordered(preferred: List<AiProviderId>?): List<AiProvider> {
        if (preferred.isNullOrEmpty()) return providers
        val first = preferred.mapNotNull { byId[it] }.distinctBy { it.id }
        return first + providers.filter { provider -> first.none { it.id == provider.id } }
    }

    private fun delayFor(error: AiError, attempt: Int): Long {
        val retryAfterMs = error.retryAfterSeconds?.let { (it * 1_000L).coerceAtLeast(0L) }
        val backoff = baseDelayMs * (1L shl attempt.coerceIn(0, 20))
        return (retryAfterMs ?: backoff).coerceIn(0L, maxDelayMs)
    }
}
