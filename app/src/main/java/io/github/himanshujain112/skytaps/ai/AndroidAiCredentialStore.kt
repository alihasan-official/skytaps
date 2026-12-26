package io.github.himanshujain112.skytaps.ai

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Adapts [SharedPreferences] to [AiKeyValueStore]. */
class SharedPreferencesAiKeyValueStore(
    private val prefs: SharedPreferences,
) : AiKeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}

/**
 * Creates the Android credential store backed by Keystore-encrypted preferences.
 *
 * Uses a dedicated file (`skytaps_ai_credentials`) so existing account files and their Keystore
 * aliases remain untouched.
 */
object AndroidAiCredentialStore {
    const val FILE_NAME: String = "skytaps_ai_credentials"

    fun open(context: Context): AiCredentialStore {
        val appContext = context.applicationContext
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val prefs = EncryptedSharedPreferences.create(
            appContext,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        return AiCredentialStore(SharedPreferencesAiKeyValueStore(prefs))
    }
}
