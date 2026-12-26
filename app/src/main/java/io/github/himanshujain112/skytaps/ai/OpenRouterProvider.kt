package io.github.himanshujain112.skytaps.ai

import okhttp3.OkHttpClient

/** OpenRouter adapter using the OpenAI-compatible API with SkyTaps attribution headers. */
class OpenRouterProvider(
    http: OkHttpClient = OpenAiCompatibleClient.DEFAULT_HTTP,
    capabilities: AiCapabilities = AiCapabilities(streaming = true, vision = true, tools = true),
) : OpenAiCompatibleProvider(
    id = AiProviderId.OPENROUTER,
    capabilities = capabilities,
    http = http,
) {
    companion object {
        const val BASE_URL: String = "https://openrouter.ai/api/v1"
        const val ATTRIBUTION_REFERER: String = "https://github.com/himanshujain112/skytaps"
        const val ATTRIBUTION_TITLE: String = "SkyTaps"

        /** OpenRouter requires an org-prefixed slug such as `vendor/model` or `vendor/model:variant`. */
        fun isValidModelSlug(slug: String): Boolean {
            if (slug.isBlank() || slug.any { it.isWhitespace() }) return false
            val parts = slug.split('/')
            if (parts.size != 2) return false
            return parts[0].isNotBlank() && parts[1].isNotBlank()
        }
    }

    override fun validateConfig(config: AiProviderConfig): AiError? {
        if (config.apiKey.isBlank()) return AiError.Authentication("OpenRouter API key is required.")
        if (!isValidModelSlug(config.model)) {
            return AiError.InvalidRequest("OpenRouter model must be an org-prefixed slug such as 'vendor/model'.")
        }
        val baseUrl = config.effectiveBaseUrl.orEmpty()
        if (!isValidHttpUrl(baseUrl)) {
            return AiError.InvalidRequest("OpenRouter base URL must be a valid http(s) URL.")
        }
        return null
    }

    override fun validateRequestModel(model: String?): AiError? =
        if (model != null && !isValidModelSlug(model)) {
            AiError.InvalidRequest("OpenRouter model must be an org-prefixed slug such as 'vendor/model'.")
        } else {
            null
        }

    override fun headersFor(config: AiProviderConfig): Map<String, String> =
        config.extraHeaders + mapOf(
            "HTTP-Referer" to ATTRIBUTION_REFERER,
            "X-Title" to ATTRIBUTION_TITLE,
        )
}
