package com.example.myapplication.media.source

enum class UserAccountKind(
    val displayName: String,
    val credentialPrefix: String,
    val needsServer: Boolean,
    val needsApiKey: Boolean = false,
) {
    SUBSONIC("Subsonic", "account_subsonic", needsServer = true),
    AUDIOBOOKSHELF("Audiobookshelf", "account_audiobookshelf", needsServer = true),
}

data class UserAccountConfig(
    val username: String,
    val password: String,
    val baseUrl: String = "",
    val allowInsecureHttp: Boolean = false,
    val apiKey: String = "",
) {
    fun isValidFor(kind: UserAccountKind): Boolean {
        if (username.isBlank() || password.isEmpty()) return false
        if (kind.needsApiKey && apiKey.isBlank()) return false
        if (!kind.needsServer) return true
        val url = baseUrl.trim()
        return url.startsWith("https://") || (allowInsecureHttp && url.startsWith("http://"))
    }
}
