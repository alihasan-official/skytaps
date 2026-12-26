package io.github.himanshujain112.skytaps.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** Shared lifecycle and capability guardrails for OpenAI-compatible HTTP providers. */
abstract class OpenAiCompatibleProvider(
    override val id: AiProviderId,
    override val capabilities: AiCapabilities,
    private val http: OkHttpClient = OpenAiCompatibleClient.DEFAULT_HTTP,
) : AiProvider {

    @Volatile
    private var client: OpenAiCompatibleClient? = null

    @Volatile
    protected var configuration: AiProviderConfig? = null
        private set

    /** Provider-specific config validation; runs after the provider id check. */
    protected abstract fun validateConfig(config: AiProviderConfig): AiError?

    /** Headers sent with every request; defaults to the configured extra headers. */
    protected open fun headersFor(config: AiProviderConfig): Map<String, String> = config.extraHeaders

    /** Optional validation of a per-request model override. */
    protected open fun validateRequestModel(model: String?): AiError? = null

    override fun validate(request: AiRequest): AiError? =
        capabilities.supportError(request) ?: validateRequestModel(request.model)

    override suspend fun configure(config: AiProviderConfig): AiResult<Unit> {
        if (config.id != id) {
            return AiResult.Failure(AiError.InvalidRequest("${config.id} cannot configure the $id provider."))
        }
        validateConfig(config)?.let { return AiResult.Failure(it) }
        val baseUrl = config.effectiveBaseUrl
            ?: return AiResult.Failure(AiError.InvalidRequest("A base URL is required for $id."))
        val configured = OpenAiCompatibleClient(
            baseUrl = baseUrl,
            apiKey = config.apiKey,
            headers = headersFor(config),
            providerId = id,
            model = config.model,
            http = http,
        )
        configuration = config
        client = configured
        return AiResult.Success(Unit)
    }

    override suspend fun complete(request: AiRequest): AiResult<AiResponse> {
        validate(request)?.let { return AiResult.Failure(it) }
        val configured = client ?: return AiResult.Failure(unconfiguredError())
        return configured.complete(request)
    }

    override fun stream(request: AiRequest): Flow<AiStreamEvent> {
        validate(request)?.let { return flowOf(AiStreamEvent.Failed(it)) }
        val configured = client ?: return flowOf(AiStreamEvent.Failed(unconfiguredError()))
        return configured.stream(request)
    }

    override suspend fun models(): AiResult<List<String>> {
        val configured = client ?: return AiResult.Failure(unconfiguredError())
        return configured.models()
    }

    private fun unconfiguredError(): AiError =
        AiError.Authentication("$id is not configured. Add an API key and model in settings.")
}

internal fun isValidHttpUrl(value: String): Boolean {
    val url = value.trim().toHttpUrlOrNull() ?: return false
    return url.scheme == "http" || url.scheme == "https"
}
