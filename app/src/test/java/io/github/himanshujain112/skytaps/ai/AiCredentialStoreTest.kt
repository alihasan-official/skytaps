package io.github.himanshujain112.skytaps.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiCredentialStoreTest {

    private class MemoryStore : AiKeyValueStore {
        val data = mutableMapOf<String, String>()
        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
    }

    @Test
    fun `saving and loading config round trips key model and base url`() {
        val store = MemoryStore()
        val credentials = AiCredentialStore(store)
        credentials.save(AiProviderConfig(
            id = AiProviderId.OPENROUTER,
            model = "org/model-a",
            apiKey = "secret-key",
            baseUrl = "https://openrouter.ai/api/v1",
        ))
        val loaded = credentials.load(AiProviderId.OPENROUTER)
        assertEquals("secret-key", loaded?.apiKey)
        assertEquals("org/model-a", loaded?.model)
        assertEquals("https://openrouter.ai/api/v1", loaded?.baseUrl)
        assertEquals(AiProviderId.OPENROUTER, loaded?.id)
    }

    @Test
    fun `load returns null for missing config and clear removes all fields`() {
        val store = MemoryStore()
        val credentials = AiCredentialStore(store)
        assertNull(credentials.load(AiProviderId.OPENAI))
        credentials.save(AiProviderConfig(AiProviderId.OPENCODER, "codex-mini", apiKey = "k", baseUrl = "https://coder.example/v1"))
        credentials.clear(AiProviderId.OPENCODER)
        assertNull(credentials.load(AiProviderId.OPENCODER))
        assertNull(credentials.apiKey(AiProviderId.OPENCODER))
        assertEquals(0, store.data.size)
    }

    @Test
    fun `selected provider persists independently from credentials`() {
        val store = MemoryStore()
        val credentials = AiCredentialStore(store)
        assertNull(credentials.selectedProvider())
        credentials.select(AiProviderId.OPENROUTER)
        assertEquals(AiProviderId.OPENROUTER, credentials.selectedProvider())
        credentials.select(AiProviderId.OPENCODER)
        assertEquals(AiProviderId.OPENCODER, credentials.selectedProvider())
    }

    @Test
    fun `blank api key is not persisted and provider is unconfigured`() {
        val store = MemoryStore()
        val credentials = AiCredentialStore(store)
        credentials.save(AiProviderConfig(AiProviderId.OPENAI, "gpt-6-luna", apiKey = "   "))
        assertNull(credentials.load(AiProviderId.OPENAI))
        assertNull(credentials.apiKey(AiProviderId.OPENAI))
    }
}
