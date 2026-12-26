package io.github.himanshujain112.skytaps.ai

import kotlinx.coroutines.flow.Flow

/** Identifiers for the AI backends supported by the new provider layer. */
enum class AiProviderId(
    val displayName: String,
    val defaultBaseUrl: String?,
    val requiresApiKey: Boolean = true,
) {
    OPENAI("OpenAI", "https://api.openai.com/v1"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1"),
    OPENCODER("OpenCoder", null),
    GEMINI("Gemini", "https://generativelanguage.googleapis.com/v1beta"),
}

/** Declares which request features a provider instance can satisfy. */
data class AiCapabilities(
    val streaming: Boolean = false,
    val audio: Boolean = false,
    val vision: Boolean = false,
    val tools: Boolean = false,
) {
    /** Returns the first unmet requirement, or null when [request] is supported. */
    fun supportError(request: AiRequest): AiError? {
        if (request.input.isBlank()) return AiError.InvalidRequest("Request input must not be blank.")
        if (request.instructions.isBlank()) return AiError.InvalidRequest("Request instructions must not be blank.")
        if (request.audio && !audio) return AiError.UnsupportedCapability("Audio is not supported by this provider.")
        if (request.usesVision && !vision) return AiError.UnsupportedCapability("Images are not supported by this provider.")
        if (request.usesTools && !tools) return AiError.UnsupportedCapability("Tools are not supported by this provider.")
        if (request.stream && !streaming) return AiError.UnsupportedCapability("Streaming is not supported by this provider.")
        return null
    }
}

/** Runtime configuration for a provider. [apiKey] is never included in [toString]. */
data class AiProviderConfig(
    val id: AiProviderId,
    val model: String,
    val apiKey: String = "",
    val baseUrl: String? = null,
    val extraHeaders: Map<String, String> = emptyMap(),
) {
    val effectiveBaseUrl: String? get() = baseUrl ?: id.defaultBaseUrl

    override fun toString(): String =
        "AiProviderConfig(id=$id, model='$model', baseUrl=$effectiveBaseUrl, apiKey=***, headerNames=${extraHeaders.keys})"
}

/** Backend-agnostic request. Images are base64 JPEG payloads; audio is PCM16 mono. */
data class AiRequest(
    val instructions: String,
    val input: String,
    val model: String? = null,
    val images: List<String> = emptyList(),
    val audio: Boolean = false,
    val tools: List<String> = emptyList(),
    val stream: Boolean = false,
    val metadata: Map<String, String> = emptyMap(),
) {
    val usesVision: Boolean get() = images.isNotEmpty()
    val usesTools: Boolean get() = tools.isNotEmpty()
}

/** Normalized response returned by an [AiProvider]. */
data class AiResponse(
    val text: String,
    val provider: AiProviderId,
    val model: String,
    val finishReason: String? = null,
)

/** Incremental events emitted while streaming a completion. */
sealed interface AiStreamEvent {
    data object Ready : AiStreamEvent
    data class TextDelta(val text: String) : AiStreamEvent
    data class AudioChunk(val pcm: ByteArray) : AiStreamEvent
    data class ToolCall(val name: String, val arguments: String) : AiStreamEvent
    data class Completed(val response: AiResponse) : AiStreamEvent
    data class Failed(val error: AiError) : AiStreamEvent
}

/** Typed failures shared by providers, the client, and the router. */
sealed interface AiError {
    val message: String
    val retryable: Boolean
    val retryAfterSeconds: Long? get() = null

    data class InvalidRequest(override val message: String) : AiError {
        override val retryable: Boolean = false
    }

    data class Authentication(override val message: String) : AiError {
        override val retryable: Boolean = false
    }

    data class UnsupportedCapability(override val message: String) : AiError {
        override val retryable: Boolean = false
    }

    data class RateLimited(
        override val message: String,
        override val retryAfterSeconds: Long? = null,
    ) : AiError {
        override val retryable: Boolean = true
    }

    data class Network(override val message: String) : AiError {
        override val retryable: Boolean = true
    }

    data class Provider(
        val provider: AiProviderId,
        override val message: String,
        val statusCode: Int? = null,
    ) : AiError {
        override val retryable: Boolean
            get() = statusCode == 429 || (statusCode != null && statusCode in 500..599)
    }
}

/** Explicit success or typed failure instead of thrown network exceptions. */
sealed interface AiResult<out T> {
    val isSuccess: Boolean
    fun getOrNull(): T?
    fun getOrThrow(): T

    data class Success<out T>(val value: T) : AiResult<T> {
        override val isSuccess: Boolean = true
        override fun getOrNull(): T = value
        override fun getOrThrow(): T = value
    }

    data class Failure(val error: AiError) : AiResult<Nothing> {
        override val isSuccess: Boolean = false
        override fun getOrNull(): Nothing? = null
        override fun getOrThrow(): Nothing = throw IllegalStateException("AI request failed: ${error.message}")
    }
}

/** Contract implemented by each concrete AI backend adapter. */
interface AiProvider {
    val id: AiProviderId
    val capabilities: AiCapabilities

    suspend fun configure(config: AiProviderConfig): AiResult<Unit>
    suspend fun complete(request: AiRequest): AiResult<AiResponse>
    fun stream(request: AiRequest): Flow<AiStreamEvent>

    suspend fun models(): AiResult<List<String>> =
        AiResult.Failure(AiError.UnsupportedCapability("Model listing is not supported."))

    suspend fun testConnection(): AiResult<AiResponse> =
        complete(AiRequest("Reply with OK.", "Connection test."))

    fun validate(request: AiRequest): AiError? = capabilities.supportError(request)
}
