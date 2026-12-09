package com.lanpinggai.lan2fa.domain.model

import kotlinx.serialization.Serializable

enum class ThemeMode(val value: Int) {
    SYSTEM(0),
    LIGHT(1),
    DARK(2);

    companion object {
        fun fromValue(v: Int): ThemeMode = entries.firstOrNull { it.value == v } ?: SYSTEM
    }
}

/**
 * Auto-lock policies matching Lan2FA Windows & Android specification:
 *  0 = Launch only (仅启动时)
 * -1 = Immediately on background (切后台立即锁定)
 *  1 = After 1 minute
 *  5 = After 5 minutes
 * 15 = After 15 minutes
 */
enum class AutoLockPolicy(val minutes: Int, val label: String) {
    LAUNCH_ONLY(0, "仅启动时"),
    ON_BACKGROUND(-1, "切后台立即锁定"),
    ONE_MINUTE(1, "1 分钟"),
    FIVE_MINUTES(5, "5 分钟"),
    FIFTEEN_MINUTES(15, "15 分钟");

    companion object {
        fun fromMinutes(minutes: Int): AutoLockPolicy =
            entries.firstOrNull { it.minutes == minutes } ?: LAUNCH_ONLY
    }
}

/**
 * Non-sensitive application preferences & sync metadata stored in settings.json.
 * Never contains 2FA secrets, OAuth tokens, API keys, vault_key, or plaintext passwords.
 */
@Serializable
data class AppSettings(
    val theme: Int = ThemeMode.SYSTEM.value,
    val useDynamicColor: Boolean = true,
    val hideCodes: Boolean = true,             // Default hidden for privacy
    val flagSecureEnabled: Boolean = true,     // Default FLAG_SECURE enabled
    val showNextCode: Boolean = true,
    val copyWithoutSpaces: Boolean = true,

    // Optional App Lock (OFF by default)
    val lockEnabled: Boolean = false,
    val useBiometrics: Boolean = false,
    val passwordSaltHex: String = "",
    val passwordHashHex: String = "",
    val autoLockMinutes: Int = AutoLockPolicy.LAUNCH_ONLY.minutes,
    val localLockSetAt: Long = 0L,

    // Optional E2EE Cloud Sync metadata (OFF by default; tokens & keys live in Keystore sync_cred.enc)
    val syncEnabled: Boolean = false,
    val syncProviderMode: Int = SyncProviderMode.OFFICIAL.value,
    val syncAuthMode: Int = SyncAuthMode.WEB_OAUTH.value,
    val syncServerUrl: String = "",
    val syncOAuthClientId: String = "",
    val syncAccountEmail: String = "",
    val syncAccountUserId: Long = 0L,
    val syncDeviceId: String = "",
    val syncAutoEnabled: Boolean = true,
    val syncRemoteLockRequired: Boolean = false,
    val syncRemoteLockMode: Int = SyncLockMode.NONE.rank,
    val syncLastRevision: Long = 0L,
    val syncLastTime: Long = 0L,
    val lastHandledResetAt: Long = 0L,

    // In-app update preferences (via GitHub Releases)
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckTime: Long = 0L,
    val ignoredUpdateVersion: String = ""
) {
    val themeMode: ThemeMode get() = ThemeMode.fromValue(theme)
    val autoLockPolicy: AutoLockPolicy get() = AutoLockPolicy.fromMinutes(autoLockMinutes)
    val providerMode: SyncProviderMode get() = SyncProviderMode.fromValue(syncProviderMode)
    val authMode: SyncAuthMode get() = SyncAuthMode.fromValue(syncAuthMode)

    fun hasAppPassword(): Boolean = passwordSaltHex.isNotBlank() && passwordHashHex.isNotBlank()

    fun isSecurityActive(): Boolean = lockEnabled && (useBiometrics || hasAppPassword())

    /**
     * Local device lock mode:
     * - No active app lock -> NONE
     * - Biometric enabled (bound to local hardware like Windows Hello) -> SYNC_PASSWORD
     * - App password only -> APP_PASSWORD
     */
    fun localSyncLockMode(): SyncLockMode {
        if (!isSecurityActive()) return SyncLockMode.NONE
        if (useBiometrics) return SyncLockMode.SYNC_PASSWORD
        return SyncLockMode.APP_PASSWORD
    }

    fun remoteSyncLockMode(): SyncLockMode =
        SyncLockMode.fromRank(syncRemoteLockMode, syncRemoteLockRequired)

    fun effectiveSyncLockMode(): SyncLockMode =
        SyncLockMode.max(localSyncLockMode(), remoteSyncLockMode())
}
