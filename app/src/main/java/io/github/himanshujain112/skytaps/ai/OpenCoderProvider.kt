package io.github.himanshujain112.skytaps.ai

import okhttp3.OkHttpClient

/**
 * Configurable OpenCoder endpoint adapter.
 *
 * There is no implicit default base URL: users must provide their endpoint. Vision and audio are
 * disabled by default because capability varies across OpenCoder deployments.
 */
class OpenCoderProvider(
    http: OkHttpClient = OpenAiCompatibleClient.DEFAULT_HTTP,
    capabilities: AiCapabilities = AiCapabilities(streaming = true, vision = false, audio = false, tools = true),
) : OpenAiCompatibleProvider(
    id = AiProviderId.OPENCODER,
    capabilities = capabilities,
    http = http,
) {
    override fun validateConfig(config: AiProviderConfig): AiError? {
        if (config.apiKey.isBlank()) return AiError.Authentication("OpenCoder API key is required.")
        if (config.model.isBlank()) return AiError.InvalidRequest("OpenCoder model ID is required.")
        val baseUrl = config.baseUrl
        if (baseUrl.isNullOrBlank()) {
            return AiError.InvalidRequest("OpenCoder base URL must be configured.")
        }
        if (!isValidHttpUrl(baseUrl)) {
            return AiError.InvalidRequest("OpenCoder base URL must be a valid http(s) URL.")
        }
        return null
    }
}
