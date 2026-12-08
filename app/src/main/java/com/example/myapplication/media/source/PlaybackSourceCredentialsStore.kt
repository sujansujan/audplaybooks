package com.example.myapplication.media.source

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

interface PlaybackSourceConfigStore {
    fun account(kind: UserAccountKind): UserAccountConfig? = null
    fun saveAccount(kind: UserAccountKind, config: UserAccountConfig) = Unit
    fun clearAccount(kind: UserAccountKind) = Unit
}

class PlaybackSourceCredentialsStore(context: Context) : PlaybackSourceConfigStore {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        PREF_FILE,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    override fun account(kind: UserAccountKind): UserAccountConfig? {
        val prefix = kind.credentialPrefix
        val username = prefs.getString("${prefix}_username", null) ?: return null
        return UserAccountConfig(
            username = username,
            password = prefs.getString("${prefix}_password", "").orEmpty(),
            baseUrl = prefs.getString("${prefix}_base_url", "").orEmpty(),
            allowInsecureHttp = prefs.getBoolean("${prefix}_allow_insecure_http", false),
            apiKey = prefs.getString("${prefix}_api_key", "").orEmpty(),
        ).takeIf { it.isValidFor(kind) }
    }

    override fun saveAccount(kind: UserAccountKind, config: UserAccountConfig) {
        require(config.isValidFor(kind)) { "Invalid ${kind.displayName} account" }
        val prefix = kind.credentialPrefix
        prefs.edit()
            .putString("${prefix}_username", config.username.trim())
            .putString("${prefix}_password", config.password)
            .putString("${prefix}_base_url", config.baseUrl.trim())
            .putBoolean("${prefix}_allow_insecure_http", config.allowInsecureHttp)
            .putString("${prefix}_api_key", config.apiKey.trim())
            .apply()
    }

    override fun clearAccount(kind: UserAccountKind) {
        val prefix = kind.credentialPrefix
        prefs.edit().apply {
            listOf("_username", "_password", "_base_url", "_allow_insecure_http", "_api_key")
                .forEach { remove(prefix + it) }
        }.apply()
    }

    private companion object {
        const val PREF_FILE = "secure_playback_sources"
    }
}
