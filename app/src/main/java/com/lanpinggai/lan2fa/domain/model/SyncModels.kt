package com.lanpinggai.lan2fa.domain.model

import kotlinx.serialization.Serializable

/**
 * Three-state Cloud Sync Lock Mode hierarchy: NONE (0) < APP_PASSWORD (1) < SYNC_PASSWORD (2).
 * 100% aligned with Windows SyncLockMode and PHP VaultService lock_mode.
 */
enum class SyncLockMode(val rank: Int, val wireValue: String) {
    NONE(0, "none"),
    APP_PASSWORD(1, "password"),
    SYNC_PASSWORD(2, "sync_password");

    companion object {
        fun max(a: SyncLockMode, b: SyncLockMode): SyncLockMode =
            if (a.rank >= b.rank) a else b

        fun fromRank(rank: Int, fallbackLockRequired: Boolean = false): SyncLockMode = when (rank) {
            0 -> NONE
            1 -> APP_PASSWORD
            2 -> SYNC_PASSWORD
            else -> if (fallbackLockRequired) SYNC_PASSWORD else NONE
        }

        fun fromWire(value: String?, fallbackLockRequired: Boolean = false): SyncLockMode {
            val clean = value.orEmpty().trim().lowercase()
            return when (clean) {
                "none" -> NONE
                "password", "app_password" -> APP_PASSWORD
                "sync_password", "windows_hello", "biometric" -> SYNC_PASSWORD
                else -> if (fallbackLockRequired) SYNC_PASSWORD else NONE
            }
        }
    }
}

enum class SyncProviderMode(val value: Int) {
    OFFICIAL(0),
    SELF_HOSTED(1);

    companion object {
        fun fromValue(v: Int): SyncProviderMode = if (v == 1) SELF_HOSTED else OFFICIAL
    }
}

enum class SyncAuthMode(val value: Int) {
    WEB_OAUTH(0),
    API_KEY(1);

    companion object {
        fun fromValue(v: Int): SyncAuthMode = if (v == 1) API_KEY else WEB_OAUTH
    }
}

/**
 * Sensitive sync credentials. Persisted ONLY inside Android Keystore AES-256-GCM encrypted
 * sync_cred.enc — never stored in plaintext SharedPreferences or settings.json.
 * Held as mutable CharArray fields in memory so lock / sign-out can zero-overwrite immediately.
 */
class SyncCredentials(
    accessToken: CharArray = CharArray(0),
    refreshToken: CharArray = CharArray(0),
    var tokenExpiresAt: Long = 0L,
    apiKey: CharArray = CharArray(0),
    syncPassword: CharArray = CharArray(0),
    vaultKey: CharArray = CharArray(0)
) {
    var accessToken: CharArray = accessToken
        private set
    var refreshToken: CharArray = refreshToken
        private set
    var apiKey: CharArray = apiKey
        private set
    var syncPassword: CharArray = syncPassword
        private set
    var vaultKey: CharArray = vaultKey
        private set

    fun setAccessToken(value: String) {
        accessToken.fill('\u0000')
        accessToken = value.toCharArray()
    }

    fun setRefreshToken(value: String) {
        refreshToken.fill('\u0000')
        refreshToken = value.toCharArray()
    }

    fun setApiKey(value: String) {
        apiKey.fill('\u0000')
        apiKey = value.toCharArray()
    }

    fun setSyncPassword(value: CharArray) {
        syncPassword.fill('\u0000')
        syncPassword = value.copyOf()
    }

    fun setSyncPassword(value: String) {
        syncPassword.fill('\u0000')
        syncPassword = value.toCharArray()
    }

    fun clearSyncPassword() {
        syncPassword.fill('\u0000')
        syncPassword = CharArray(0)
    }

    fun setVaultKey(value: String) {
        vaultKey.fill('\u0000')
        vaultKey = value.toCharArray()
    }

    fun hasAuthMaterial(): Boolean = accessToken.isNotEmpty() || apiKey.isNotEmpty()
    fun hasSyncPassword(): Boolean = syncPassword.isNotEmpty()
    fun hasVaultKey(): Boolean = vaultKey.isNotEmpty()

    fun copy(): SyncCredentials = SyncCredentials(
        accessToken = accessToken.copyOf(),
        refreshToken = refreshToken.copyOf(),
        tokenExpiresAt = tokenExpiresAt,
        apiKey = apiKey.copyOf(),
        syncPassword = syncPassword.copyOf(),
        vaultKey = vaultKey.copyOf()
    )

    fun clearSecure() {
        accessToken.fill('\u0000')
        refreshToken.fill('\u0000')
        apiKey.fill('\u0000')
        syncPassword.fill('\u0000')
        vaultKey.fill('\u0000')
        accessToken = CharArray(0)
        refreshToken = CharArray(0)
        apiKey = CharArray(0)
        syncPassword = CharArray(0)
        vaultKey = CharArray(0)
        tokenExpiresAt = 0L
    }
}

enum class SyncStatus {
    OK,
    OFFICIAL_NOT_CONFIGURED,
    INVALID_SERVER_URL,
    NETWORK_ERROR,
    AUTH_FAILED,
    CONFLICT,
    CANCELLED,
    SYNC_PASSWORD_REQUIRED,
    SYNC_UPGRADE_PASSWORD_REQUIRED,
    SYNC_PASSWORD_MISMATCH,
    CORRUPTED_PAYLOAD,
    SERVER_ERROR
}

/**
 * Canonical rule deciding whether a server-side `/forget` reset (`lock_mode == "none"` with
 * `lock_reset_at > 0`) supersedes this device's local App Lock / Sync Lock state.
 */
object SyncLockResetPolicy {
    fun isUnacknowledgedReset(
        remoteLockMode: SyncLockMode,
        remoteLockResetAt: Long,
        lastHandledResetAt: Long,
        localLockSetAt: Long
    ): Boolean = remoteLockMode == SyncLockMode.NONE &&
        remoteLockResetAt > 0L &&
        remoteLockResetAt > lastHandledResetAt &&
        remoteLockResetAt >= localLockSetAt
}

data class SyncAccountInfo(
    val status: SyncStatus = SyncStatus.NETWORK_ERROR,
    val httpStatus: Int = 0,
    val userId: Long = 0L,
    val email: String = "",
    val displayName: String = "",
    val lockMode: SyncLockMode = SyncLockMode.NONE,
    val otherDevicesLockMode: SyncLockMode = SyncLockMode.NONE,
    val lockRequired: Boolean = false,
    val hasVault: Boolean = false,
    val revision: Long = 0L,
    val lockResetAt: Long = 0L,
    val vaultKey: String = "",
    val errorMessage: String = ""
)

data class SyncVaultOptions(
    val localDeviceLockMode: SyncLockMode = SyncLockMode.NONE,
    val knownRevision: Long = 0L,
    val localLockSetAt: Long = 0L,
    val lastHandledResetAt: Long = 0L,
    val allowDowngrade: Boolean = false,
    val forcePush: Boolean = false,
    val overrideDecryptSecret: CharArray = CharArray(0),
    val overrideEncryptSecret: CharArray = CharArray(0)
) {
    fun clearOverrides() {
        overrideDecryptSecret.fill('\u0000')
        overrideEncryptSecret.fill('\u0000')
    }
}

data class SyncVaultResult(
    val status: SyncStatus = SyncStatus.NETWORK_ERROR,
    val newRevision: Long = 0L,
    val remoteLockMode: SyncLockMode = SyncLockMode.NONE,
    val otherDevicesLockMode: SyncLockMode = SyncLockMode.NONE,
    val remoteLockRequired: Boolean = false,
    val remoteHasVault: Boolean = false,
    val lockResetAt: Long = 0L,
    val lockResetTriggered: Boolean = false,
    val localChanged: Boolean = false,
    val pushedToCloud: Boolean = false,
    val mergedAccounts: List<OtpAccount> = emptyList(),
    val mergedTombstones: List<DeletedAccountTombstone> = emptyList(),
    val errorMessage: String = ""
)

data class OAuthPendingSession(
    val serverBaseUrl: String,
    val clientId: String,
    val codeVerifier: String,
    val state: String,
    val redirectUri: String,
    val providerMode: SyncProviderMode,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class ServerHealthInfo(
    val ok: Boolean = false,
    val version: String = "",
    val oauthEnabled: Boolean = true,
    val apiKeyEnabled: Boolean = true,
    val officialName: String = ""
)
