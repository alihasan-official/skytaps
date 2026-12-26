package io.github.himanshujain112.skytaps.ai

/** Minimal storage abstraction so credential logic can be unit tested without Android. */
interface AiKeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/** Persists per-provider AI configuration and the selected provider. API keys live only here. */
class AiCredentialStore(private val store: AiKeyValueStore) {

    companion object {
        const val KEY_PREFIX = "ai.provider."
        const val KEY_SELECTED = "ai.selected"

        private fun fieldKey(id: AiProviderId, field: String): String =
            "$KEY_PREFIX${id.name.lowercase()}.$field"
    }

    fun save(config: AiProviderConfig) {
        val id = config.id
        if (config.apiKey.isBlank()) {
            clear(id)
            return
        }
        store.putString(fieldKey(id, "api_key"), config.apiKey)
        store.putString(fieldKey(id, "model"), config.model)
        val baseUrl = config.baseUrl
        if (baseUrl.isNullOrBlank()) store.remove(fieldKey(id, "base_url"))
        else store.putString(fieldKey(id, "base_url"), baseUrl)
    }

    fun load(id: AiProviderId): AiProviderConfig? {
        val apiKey = apiKey(id) ?: return null
        return AiProviderConfig(
            id = id,
            model = store.getString(fieldKey(id, "model")).orEmpty(),
            apiKey = apiKey,
            baseUrl = store.getString(fieldKey(id, "base_url"))?.takeIf { it.isNotBlank() },
        )
    }

    fun apiKey(id: AiProviderId): String? =
        store.getString(fieldKey(id, "api_key"))?.takeIf { it.isNotBlank() }

    fun clear(id: AiProviderId) {
        store.remove(fieldKey(id, "api_key"))
        store.remove(fieldKey(id, "model"))
        store.remove(fieldKey(id, "base_url"))
    }

    fun select(id: AiProviderId) {
        store.putString(KEY_SELECTED, id.name)
    }

    fun selectedProvider(): AiProviderId? =
        store.getString(KEY_SELECTED)?.let { name ->
            AiProviderId.entries.firstOrNull { it.name == name }
        }
}
