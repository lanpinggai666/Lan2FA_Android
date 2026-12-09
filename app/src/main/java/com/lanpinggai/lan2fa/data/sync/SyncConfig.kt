package com.lanpinggai.lan2fa.data.sync

/**
 * Official Lan2FA Cloud Sync configuration & REST/OAuth endpoints.
 * 1:1 aligned with PHP + MySQL server (https://2fa.lanpinggai.top) and Lan2FA Windows.
 */
object SyncConfig {
    const val OFFICIAL_SERVER_BASE_URL = "https://2fa.lanpinggai.top"
    const val OFFICIAL_OAUTH_CLIENT_ID = "lan2fa-android"
    const val DEFAULT_SELF_HOSTED_CLIENT_ID = "lan2fa-android"
    const val OAUTH_REDIRECT_URI = "lan2fa://oauth/callback"
    const val OAUTH_SCOPE = "vault:sync"
    const val DEVICE_NAME = "Lan2FA-Android"

    const val API_HEALTH_PATH = "/api/v1/health"
    const val OAUTH_AUTHORIZE_PATH = "/oauth/authorize"
    const val OAUTH_TOKEN_PATH = "/api/v1/oauth/token"
    const val AUTH_VERIFY_PATH = "/api/v1/auth/verify"
    const val AUTH_REVOKE_PATH = "/api/v1/auth/revoke"
    const val VAULT_PATH = "/api/v1/vault"
    const val FORGET_PATH = "/forget"

    fun isOfficialConfigured(): Boolean = OFFICIAL_SERVER_BASE_URL.isNotBlank()
}
