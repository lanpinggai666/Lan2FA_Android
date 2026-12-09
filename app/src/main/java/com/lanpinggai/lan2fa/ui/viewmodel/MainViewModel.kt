package com.lanpinggai.lan2fa.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lanpinggai.lan2fa.BuildConfig
import com.lanpinggai.lan2fa.core.crypto.LanpCrypto
import com.lanpinggai.lan2fa.core.crypto.PasswordHasher
import com.lanpinggai.lan2fa.core.otp.OtpEngine
import com.lanpinggai.lan2fa.core.otp.OtpUriParser
import com.lanpinggai.lan2fa.data.qr.QrImageDecoder
import com.lanpinggai.lan2fa.data.storage.IconRepository
import com.lanpinggai.lan2fa.data.storage.VaultStorage
import com.lanpinggai.lan2fa.data.sync.SyncApiClient
import com.lanpinggai.lan2fa.data.sync.SyncConfig
import com.lanpinggai.lan2fa.data.update.UpdateCheckResult
import com.lanpinggai.lan2fa.data.update.UpdateRepository
import com.lanpinggai.lan2fa.domain.model.AppSettings
import com.lanpinggai.lan2fa.domain.model.AppUpdateRelease
import com.lanpinggai.lan2fa.domain.model.AutoLockPolicy
import com.lanpinggai.lan2fa.domain.model.DeletedAccountTombstone
import com.lanpinggai.lan2fa.domain.model.OAuthPendingSession
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.SyncAccountInfo
import com.lanpinggai.lan2fa.domain.model.SyncAuthMode
import com.lanpinggai.lan2fa.domain.model.SyncCredentials
import com.lanpinggai.lan2fa.domain.model.SyncLockMode
import com.lanpinggai.lan2fa.domain.model.SyncLockResetPolicy
import com.lanpinggai.lan2fa.domain.model.SyncProviderMode
import com.lanpinggai.lan2fa.domain.model.SyncStatus
import com.lanpinggai.lan2fa.domain.model.SyncVaultOptions
import com.lanpinggai.lan2fa.domain.model.ThemeMode
import com.lanpinggai.lan2fa.domain.model.UpdateDownloadState
import com.lanpinggai.lan2fa.ui.components.BiometricHelper
import com.lanpinggai.lan2fa.ui.components.ClipboardHelper
import com.lanpinggai.lan2fa.ui.components.ImportCandidate
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject

enum class NavTab(val label: String) {
    ALL("全部验证码"),
    FAVORITES("已收藏"),
    IMPORT("导入"),
    SYNC("同步"),
    SETTINGS("设置")
}

data class RevealedCodeState(
    val expiresAtMs: Long,
    val totpStep: Long
)

sealed interface ActiveDialog {
    data object None : ActiveDialog

    data class AccountEditor(val editing: OtpAccount?) : ActiveDialog
    data class ShowQrCode(val account: OtpAccount) : ActiveDialog
    data class ConfirmDelete(val account: OtpAccount) : ActiveDialog
    data class ImportPreview(val candidates: List<ImportCandidate>) : ActiveDialog
    data class DecryptLanpImport(val bytes: ByteArray, val error: String? = null) : ActiveDialog

    data class VerifyIdentity(
        val subtitle: String,
        val purpose: IdentityVerifyPurpose
    ) : ActiveDialog

    data class SetAppPassword(
        val isChange: Boolean,
        val previousPasswordForSync: String? = null
    ) : ActiveDialog

    data class ExportLanpPassword(val error: String? = null) : ActiveDialog

    data class SyncPasswordPrompt(
        val title: String,
        val subtitle: String,
        val label: String,
        val requireConfirm: Boolean,
        val error: String? = null,
        val verifySaltHex: String? = null,
        val verifyHashHex: String? = null,
        val showForgetResetLink: Boolean = false,
        val onSubmitted: (String) -> Unit
    ) : ActiveDialog

    data object UpdateAvailable : ActiveDialog
}

enum class IdentityVerifyPurpose {
    DISABLE_LOCK,
    DISABLE_BIOMETRICS,
    REMOVE_APP_PASSWORD,
    CHANGE_APP_PASSWORD,
    EXPORT_LANP,
    CHANGE_SYNC_PASSWORD
}

sealed interface UiEvent {
    data class ShowSnackbar(
        val message: String,
        val actionLabel: String? = null,
        val onAction: (() -> Unit)? = null
    ) : UiEvent
    data class LaunchCustomTab(val url: String) : UiEvent
    data class LaunchCreateLanpDocument(val suggestedFileName: String) : UiEvent
    data class LaunchApkInstaller(val apkFilePath: String, val fallbackUrl: String) : UiEvent
    data object LaunchUnknownSourcesSettings : UiEvent
    data class OpenExternalUrl(val url: String) : UiEvent
    data object RequestBiometricUnlock : UiEvent
    data object RequestBiometricVerifyDialog : UiEvent
}

data class MainUiState(
    val selectedTab: NavTab = NavTab.ALL,
    val settings: AppSettings = AppSettings(),
    val accounts: List<OtpAccount> = emptyList(),
    val searchQuery: String = "",
    val searchExpanded: Boolean = false,
    val selectedGroup: String? = null,
    val isLocked: Boolean = false,
    val lockError: String? = null,
    val lockCanReloginSync: Boolean = false,
    val revealedMap: Map<String, RevealedCodeState> = emptyMap(),
    val hotpCooldownUntilMs: Map<String, Long> = emptyMap(),
    val isScannerOpen: Boolean = false,
    val isSyncBusy: Boolean = false,
    val isOAuthWaiting: Boolean = false,
    val hasCachedSyncPassword: Boolean = false,
    val syncStatusBanner: String? = null,
    val healthCheckStatus: String? = null,
    val isCheckingUpdate: Boolean = false,
    val availableUpdate: AppUpdateRelease? = null,
    val updateDownloadState: UpdateDownloadState = UpdateDownloadState.Idle,
    val updateStatusNote: String? = null,
    val activeDialog: ActiveDialog = ActiveDialog.None
) {
    val hasVisibleUpdateBadge: Boolean
        get() = availableUpdate != null && availableUpdate.versionName != settings.ignoredUpdateVersion
    val allGroups: List<String>
        get() = accounts.mapNotNull { it.group.trim().takeIf(String::isNotEmpty) }.distinct().sorted()

    val filteredAccounts: List<OtpAccount>
        get() {
            val base = if (selectedTab == NavTab.FAVORITES) {
                accounts.filter { it.isFavorite }
            } else {
                accounts
            }
            val byGroup = if (selectedGroup.isNullOrBlank()) {
                base
            } else {
                base.filter { it.group.equals(selectedGroup, ignoreCase = true) }
            }
            val q = searchQuery.trim().lowercase()
            val bySearch = if (q.isEmpty()) {
                byGroup
            } else {
                byGroup.filter { acc ->
                    acc.issuer.lowercase().contains(q) ||
                        acc.account.lowercase().contains(q) ||
                        acc.group.lowercase().contains(q)
                }
            }
            return bySearch.sortedWith(
                compareByDescending<OtpAccount> { it.isFavorite }
                    .thenBy { it.displayTitle.lowercase() }
                    .thenBy { it.createdAt }
            )
        }
}

@HiltViewModel
class MainViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val vaultStorage: VaultStorage,
    private val iconRepository: IconRepository,
    private val syncApiClient: SyncApiClient,
    private val qrImageDecoder: QrImageDecoder,
    private val updateRepository: UpdateRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    // Sensitive in-memory state — wiped immediately on lockApp()
    private var tombstones: MutableList<DeletedAccountTombstone> = mutableListOf()
    private var syncCredentials: SyncCredentials = SyncCredentials()
    private var pendingOAuthSession: OAuthPendingSession? = null
    private var pendingExportPassword: CharArray? = null
    private var lastActivityElapsedMs: Long = SystemClock.elapsedRealtime()
    private var backgroundEnteredElapsedMs: Long = 0L
    private var suppressAutoLockExternalFlow: Boolean = false
    private var idleCheckJob: Job? = null
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var lockResetCheckJob: Job? = null
    private var autoUpdateCheckedThisSession: Boolean = false
    private var waitingForInstallPermission: Boolean = false
    private var pendingForgetResetCheck: Boolean = false
    private var checkedRemoteResetWhileUnlocked: Boolean = false

    init {
        bootstrap()
    }

    private fun bootstrap() {
        var loadedSettings = vaultStorage.loadSettings()
        if (loadedSettings.syncDeviceId.isBlank()) {
            loadedSettings = loadedSettings.copy(syncDeviceId = UUID.randomUUID().toString())
            vaultStorage.saveSettings(loadedSettings)
        }

        val startLocked = loadedSettings.isSecurityActive()
        if (startLocked) {
            _uiState.update {
                it.copy(
                    settings = loadedSettings,
                    accounts = emptyList(),
                    isLocked = true
                )
            }
            if (loadedSettings.syncEnabled) {
                checkRemoteLockResetIfConnected()
            }
        } else {
            val bundle = vaultStorage.loadVaultData()
            tombstones = bundle.tombstones.toMutableList()
            syncCredentials = vaultStorage.loadSyncCredentials()
            _uiState.update {
                it.copy(
                    settings = loadedSettings,
                    accounts = bundle.accounts,
                    isLocked = false,
                    hasCachedSyncPassword = syncCredentials.hasSyncPassword()
                )
            }
            startIdleAutoLockWatcher()
            if (loadedSettings.syncEnabled && loadedSettings.syncAutoEnabled && syncCredentials.hasAuthMaterial()) {
                triggerAutoSyncIfConnected()
            }
            triggerAutoUpdateCheckIfEligible()
        }
    }

    override fun onCleared() {
        updateCheckJob?.cancel()
        updateDownloadJob?.cancel()
        lockResetCheckJob?.cancel()
        syncCredentials.clearSecure()
        pendingExportPassword?.fill('\u0000')
        pendingExportPassword = null
        super.onCleared()
    }

    fun resolveCachedIconFile(iconValue: String): File? = iconRepository.resolveCachedFile(iconValue)

    suspend fun saveCroppedIcon(bitmap: Bitmap): String? = iconRepository.saveCroppedBitmap(bitmap)

    suspend fun fetchRemoteFavicon(urlOrDomain: String): String? = iconRepository.downloadRemoteFavicon(urlOrDomain)

    fun recordUserActivity() {
        lastActivityElapsedMs = SystemClock.elapsedRealtime()
    }

    fun markExternalFlowStarted() {
        suppressAutoLockExternalFlow = true
    }

    // -------------------------------------------------------------------------
    // App Lifecycle: Privacy auto-rehide + Auto-Lock memory wiping
    // -------------------------------------------------------------------------

    fun onAppPaused() {
        clearAllRevealedCodes()
        backgroundEnteredElapsedMs = SystemClock.elapsedRealtime()

        val settings = _uiState.value.settings
        if (settings.isSecurityActive() &&
            settings.autoLockPolicy == AutoLockPolicy.ON_BACKGROUND &&
            !_uiState.value.isLocked &&
            !suppressAutoLockExternalFlow &&
            !_uiState.value.isOAuthWaiting
        ) {
            lockApp()
        }
    }

    fun onAppResumed() {
        val wasExternal = suppressAutoLockExternalFlow
        suppressAutoLockExternalFlow = false
        val wasAway = backgroundEnteredElapsedMs > 0L
        val settings = _uiState.value.settings
        if (!wasExternal &&
            settings.isSecurityActive() &&
            !_uiState.value.isLocked &&
            settings.autoLockMinutes > 0 &&
            wasAway
        ) {
            val awayMs = SystemClock.elapsedRealtime() - backgroundEnteredElapsedMs
            if (awayMs >= settings.autoLockMinutes * 60_000L) {
                lockApp()
                return
            }
        }
        backgroundEnteredElapsedMs = 0L
        recordUserActivity()
        if (waitingForInstallPermission) {
            onUnknownSourcesPermissionReturned()
        }
        val shouldCheckReset = pendingForgetResetCheck ||
            (_uiState.value.isLocked && wasAway) ||
            (_uiState.value.activeDialog is ActiveDialog.VerifyIdentity ||
                _uiState.value.activeDialog is ActiveDialog.SyncPasswordPrompt)
        if (shouldCheckReset && settings.syncEnabled) {
            pendingForgetResetCheck = false
            checkRemoteLockResetIfConnected()
        } else {
            pendingForgetResetCheck = false
        }
    }

    fun lockApp() {
        if (!_uiState.value.settings.isSecurityActive()) return
        idleCheckJob?.cancel()
        updateCheckJob?.cancel()
        updateDownloadJob?.cancel()
        lockResetCheckJob?.cancel()
        waitingForInstallPermission = false
        pendingForgetResetCheck = false
        checkedRemoteResetWhileUnlocked = false
        // Immediately wipe sensitive in-memory vault & credentials
        syncCredentials.clearSecure()
        tombstones.clear()
        pendingExportPassword?.fill('\u0000')
        pendingExportPassword = null
        _uiState.update {
            it.copy(
                accounts = emptyList(),
                revealedMap = emptyMap(),
                hotpCooldownUntilMs = emptyMap(),
                isLocked = true,
                lockError = null,
                lockCanReloginSync = false,
                isScannerOpen = false,
                activeDialog = ActiveDialog.None
            )
        }
    }

    fun unlockWithPassword(password: String) {
        val settings = _uiState.value.settings
        if (!settings.hasAppPassword()) return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.Default) {
                PasswordHasher.verifyPassword(password, settings.passwordSaltHex, settings.passwordHashHex)
            }
            if (ok) {
                completeUnlock()
            } else {
                _uiState.update { it.copy(lockError = "密码错误，请重试") }
            }
        }
    }

    fun onBiometricUnlockSucceeded() {
        completeUnlock()
    }

    fun onBiometricUnlockError(message: String) {
        _uiState.update { it.copy(lockError = message) }
    }

    private fun completeUnlock(skipAutoSync: Boolean = false) {
        val bundle = vaultStorage.loadVaultData()
        tombstones = bundle.tombstones.toMutableList()
        syncCredentials.clearSecure()
        syncCredentials = vaultStorage.loadSyncCredentials()
        lastActivityElapsedMs = SystemClock.elapsedRealtime()
        backgroundEnteredElapsedMs = 0L

        _uiState.update {
            it.copy(
                accounts = bundle.accounts,
                isLocked = false,
                lockError = null,
                lockCanReloginSync = false,
                hasCachedSyncPassword = syncCredentials.hasSyncPassword()
            )
        }
        startIdleAutoLockWatcher()
        if (!skipAutoSync) {
            triggerAutoSyncIfConnected()
        }
        triggerAutoUpdateCheckIfEligible()
    }

    private fun startIdleAutoLockWatcher() {
        idleCheckJob?.cancel()
        idleCheckJob = viewModelScope.launch {
            while (isActive) {
                delay(10_000L)
                val state = _uiState.value
                val mins = state.settings.autoLockMinutes
                if (!state.isLocked &&
                    state.settings.isSecurityActive() &&
                    mins > 0 &&
                    !suppressAutoLockExternalFlow &&
                    !state.isOAuthWaiting
                ) {
                    val idleMs = SystemClock.elapsedRealtime() - lastActivityElapsedMs
                    if (idleMs >= mins * 60_000L) {
                        lockApp()
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Navigation, Search & Privacy Reveal Management
    // -------------------------------------------------------------------------

    fun selectTab(tab: NavTab) {
        recordUserActivity()
        if (_uiState.value.selectedTab != tab) {
            clearAllRevealedCodes()
            _uiState.update {
                it.copy(
                    selectedTab = tab,
                    searchExpanded = false,
                    searchQuery = ""
                )
            }
        }
    }

    fun setSearchExpanded(expanded: Boolean) {
        recordUserActivity()
        _uiState.update {
            it.copy(
                searchExpanded = expanded,
                searchQuery = if (expanded) it.searchQuery else ""
            )
        }
    }

    fun updateSearchQuery(query: String) {
        recordUserActivity()
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun selectGroupFilter(group: String?) {
        recordUserActivity()
        _uiState.update { it.copy(selectedGroup = if (it.selectedGroup == group) null else group) }
    }

    fun clearAllRevealedCodes() {
        if (_uiState.value.revealedMap.isNotEmpty()) {
            _uiState.update { it.copy(revealedMap = emptyMap()) }
        }
    }

    /**
     * Periodic cleanup invoked by UI ticker: expires revealed codes after 5s OR on TOTP period flip,
     * and clears expired HOTP cooldowns.
     */
    fun pruneEphemeralTimers(nowMillis: Long) {
        val state = _uiState.value
        var changed = false

        val nextRevealed = if (state.revealedMap.isNotEmpty()) {
            val accById = state.accounts.associateBy { it.id }
            state.revealedMap.filter { (id, rev) ->
                val acc = accById[id]
                val notExpired = nowMillis < rev.expiresAtMs
                val sameStep = acc == null || acc.period <= 0 ||
                    OtpEngine.getCurrentTotpStep(acc.period, nowMillis) == rev.totpStep
                val keep = notExpired && sameStep
                if (!keep) changed = true
                keep
            }
        } else state.revealedMap

        val nextCooldowns = if (state.hotpCooldownUntilMs.isNotEmpty()) {
            state.hotpCooldownUntilMs.filter { (_, until) ->
                val keep = nowMillis < until
                if (!keep) changed = true
                keep
            }
        } else state.hotpCooldownUntilMs

        if (changed) {
            _uiState.update {
                it.copy(revealedMap = nextRevealed, hotpCooldownUntilMs = nextCooldowns)
            }
        }
    }

    /**
     * Right copy icon: silently copies OTP without revealing hidden digits.
     * Snackbar NEVER leaks plaintext OTP digits in hidden mode!
     */
    fun silentCopyAccountCode(account: OtpAccount) {
        recordUserActivity()
        val raw = OtpEngine.generateCode(account)
        if (raw.isEmpty()) return
        val formatted = if (_uiState.value.settings.copyWithoutSpaces) {
            raw
        } else {
            OtpEngine.formatCodeForDisplay(raw, account.isSteam)
        }
        ClipboardHelper.copySensitiveOtp(appContext, formatted)
        emitSnackbar("已复制「${account.displayTitle}」的验证码")
    }

    /**
     * Tapping masked code area:
     * - If hideCodes is OFF: simply copies the code.
     * - If hideCodes is ON and already revealed: immediately hides it again.
     * - If hideCodes is ON and hidden: temporarily reveals for 5s AND copies it silently (no digits in Snackbar!).
     */
    fun onTapCodeArea(account: OtpAccount) {
        recordUserActivity()
        val state = _uiState.value
        val nowMs = System.currentTimeMillis()
        if (!state.settings.hideCodes) {
            silentCopyAccountCode(account)
            return
        }

        if (state.revealedMap.containsKey(account.id)) {
            _uiState.update { it.copy(revealedMap = it.revealedMap - account.id) }
            return
        }

        val step = OtpEngine.getCurrentTotpStep(account.period, nowMs)
        _uiState.update {
            it.copy(
                revealedMap = it.revealedMap + (account.id to RevealedCodeState(nowMs + 5_000L, step))
            )
        }
        val raw = OtpEngine.generateCode(account, nowMs / 1000L)
        if (raw.isNotEmpty()) {
            val formatted = if (state.settings.copyWithoutSpaces) {
                raw
            } else {
                OtpEngine.formatCodeForDisplay(raw, account.isSteam)
            }
            ClipboardHelper.copySensitiveOtp(appContext, formatted)
        }
        emitSnackbar("已复制验证码")
    }

    fun copyNextAccountCode(account: OtpAccount) {
        recordUserActivity()
        val raw = OtpEngine.generateNextCode(account)
        if (raw.isEmpty()) return
        val formatted = if (_uiState.value.settings.copyWithoutSpaces) {
            raw
        } else {
            OtpEngine.formatCodeForDisplay(raw, account.isSteam)
        }
        ClipboardHelper.copySensitiveOtp(appContext, formatted)
        emitSnackbar("已复制「${account.displayTitle}」的下一组验证码")
    }

    fun incrementHotpCounter(account: OtpAccount) {
        recordUserActivity()
        val nowMs = System.currentTimeMillis()
        val cooldownUntil = _uiState.value.hotpCooldownUntilMs[account.id] ?: 0L
        if (nowMs < cooldownUntil) return

        val nowSec = nowMs / 1000L
        val updated = account.copy(counter = account.counter + 1L, updatedAt = nowSec)
        val newList = _uiState.value.accounts.map { if (it.id == account.id) updated else it }
        persistVault(newList)
        _uiState.update {
            it.copy(hotpCooldownUntilMs = it.hotpCooldownUntilMs + (account.id to (nowMs + 5_000L)))
        }
        triggerAutoSyncIfConnected()
    }

    // -------------------------------------------------------------------------
    // Account CRUD & Deletion Tombstones
    // -------------------------------------------------------------------------

    fun openAddAccountEditor() {
        recordUserActivity()
        _uiState.update { it.copy(activeDialog = ActiveDialog.AccountEditor(null)) }
    }

    fun openEditAccountEditor(account: OtpAccount) {
        recordUserActivity()
        _uiState.update { it.copy(activeDialog = ActiveDialog.AccountEditor(account)) }
    }

    fun openQrCodeDialog(account: OtpAccount) {
        recordUserActivity()
        _uiState.update { it.copy(activeDialog = ActiveDialog.ShowQrCode(account)) }
    }

    fun requestDeleteAccount(account: OtpAccount) {
        recordUserActivity()
        _uiState.update { it.copy(activeDialog = ActiveDialog.ConfirmDelete(account)) }
    }

    fun dismissDialog() {
        _uiState.update { it.copy(activeDialog = ActiveDialog.None) }
    }

    fun saveAccount(account: OtpAccount) {
        recordUserActivity()
        val existing = _uiState.value.accounts
        val exists = existing.any { it.id == account.id }
        val newList = if (exists) {
            existing.map { if (it.id == account.id) account else it }
        } else {
            existing + account
        }
        // Remove any tombstone if reusing an id
        tombstones.removeAll { it.id == account.id }
        persistVault(newList)
        _uiState.update { it.copy(activeDialog = ActiveDialog.None) }
        emitSnackbar(if (exists) "已更新「${account.displayTitle}」" else "已添加「${account.displayTitle}」")
        triggerAutoSyncIfConnected()
    }

    fun toggleFavorite(account: OtpAccount) {
        recordUserActivity()
        val nowSec = System.currentTimeMillis() / 1000L
        val updated = account.copy(isFavorite = !account.isFavorite, updatedAt = nowSec)
        val newList = _uiState.value.accounts.map { if (it.id == account.id) updated else it }
        persistVault(newList)
        triggerAutoSyncIfConnected()
    }

    fun confirmDeleteAccount(account: OtpAccount) {
        recordUserActivity()
        val nowSec = System.currentTimeMillis() / 1000L
        val newList = _uiState.value.accounts.filterNot { it.id == account.id }
        tombstones.removeAll { it.id == account.id }
        tombstones.add(DeletedAccountTombstone(account.id, nowSec))
        if (account.iconType == "local" || account.iconType == "remote") {
            iconRepository.deleteCachedIcon(account.iconValue)
        }
        persistVault(newList)
        _uiState.update {
            it.copy(
                activeDialog = ActiveDialog.None,
                revealedMap = it.revealedMap - account.id
            )
        }
        emitSnackbar("已删除「${account.displayTitle}」")
        triggerAutoSyncIfConnected()
    }

    private fun persistVault(newAccounts: List<OtpAccount>) {
        vaultStorage.saveVaultData(newAccounts, tombstones)
        _uiState.update { it.copy(accounts = newAccounts) }
    }

    // -------------------------------------------------------------------------
    // All-Channel Import & Encrypted .lanp Export (ZERO plaintext export!)
    // -------------------------------------------------------------------------

    fun openScanner() {
        recordUserActivity()
        _uiState.update { it.copy(isScannerOpen = true) }
    }

    fun closeScanner() {
        _uiState.update { it.copy(isScannerOpen = false) }
    }

    fun onQrScannedFromCamera(rawValue: String) {
        _uiState.update { it.copy(isScannerOpen = false) }
        importFromRawText(rawValue)
    }

    fun importFromImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        recordUserActivity()
        viewModelScope.launch {
            val parsed = mutableListOf<OtpAccount>()
            for (uri in uris) {
                val qrStrings = qrImageDecoder.decodeFromUri(uri)
                for (raw in qrStrings) {
                    parsed.addAll(OtpUriParser.parseAnyText(raw))
                }
            }
            presentImportCandidates(parsed, emptyMessage = "没有识别到有效的二维码")
        }
    }

    fun importFromClipboard() {
        recordUserActivity()
        when (val clip = ClipboardHelper.readClipboard(appContext)) {
            is ClipboardHelper.ClipboardContent.Empty -> {
                emitSnackbar("剪贴板为空")
            }
            is ClipboardHelper.ClipboardContent.Text -> {
                importFromRawText(clip.value)
            }
            is ClipboardHelper.ClipboardContent.ImageUri -> {
                importFromImages(listOf(clip.uri))
            }
        }
    }

    fun importFromRawText(text: String) {
        recordUserActivity()
        val parsed = OtpUriParser.parseAnyText(text)
        presentImportCandidates(parsed, emptyMessage = "未识别到有效的 otpauth://、Steam、迁移码或 JSON 账户")
    }

    fun importFromFileUri(uri: Uri) {
        recordUserActivity()
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
            }
            if (bytes == null || bytes.isEmpty()) {
                emitSnackbar("无法读取所选文件")
                return@launch
            }
            if (LanpCrypto.isLanpData(bytes)) {
                _uiState.update { it.copy(activeDialog = ActiveDialog.DecryptLanpImport(bytes)) }
                return@launch
            }
            val text = String(bytes, Charsets.UTF_8)
            val parsed = OtpUriParser.parseAnyText(text)
            presentImportCandidates(parsed, emptyMessage = "未找到有效的 2FA 账户数据")
        }
    }

    fun decryptAndPreviewLanpImport(bytes: ByteArray, password: String) {
        viewModelScope.launch {
            val decrypted = withContext(Dispatchers.Default) {
                LanpCrypto.decrypt(bytes, password)
            }
            if (decrypted == null) {
                _uiState.update {
                    it.copy(
                        activeDialog = ActiveDialog.DecryptLanpImport(
                            bytes = bytes,
                            error = "密码错误或文件已损坏"
                        )
                    )
                }
                return@launch
            }
            val bundle = OtpUriParser.parseVaultBundleJson(decrypted)
            if (bundle == null || bundle.accounts.isEmpty()) {
                _uiState.update { it.copy(activeDialog = ActiveDialog.None) }
                emitSnackbar("此备份不包含任何账户")
                return@launch
            }
            presentImportCandidates(bundle.accounts, emptyMessage = "此备份不包含有效账户")
        }
    }

    private fun presentImportCandidates(parsed: List<OtpAccount>, emptyMessage: String) {
        if (parsed.isEmpty()) {
            emitSnackbar(emptyMessage)
            return
        }
        val existingKeys = _uiState.value.accounts.map { it.dedupKey() }.toMutableSet()
        val candidates = parsed.map { acc ->
            val key = acc.dedupKey()
            val isDup = existingKeys.contains(key)
            existingKeys.add(key)
            ImportCandidate(account = acc, isDuplicate = isDup)
        }
        _uiState.update { it.copy(activeDialog = ActiveDialog.ImportPreview(candidates)) }
    }

    fun confirmBatchImport(selected: List<OtpAccount>) {
        if (selected.isEmpty()) {
            dismissDialog()
            return
        }
        val nowSec = System.currentTimeMillis() / 1000L
        val normalized = selected.map { acc ->
            acc.copy(
                id = UUID.randomUUID().toString(),
                createdAt = if (acc.createdAt > 0L) acc.createdAt else nowSec,
                updatedAt = nowSec
            )
        }
        val newList = _uiState.value.accounts + normalized
        persistVault(newList)
        _uiState.update { it.copy(activeDialog = ActiveDialog.None) }
        emitSnackbar("已成功导入 ${normalized.size} 个账户")
        triggerAutoSyncIfConnected()
    }

    /**
     * Encrypted .lanp backup export ONLY — verifies identity first if App Lock is active.
     */
    fun startEncryptedLanpExport() {
        recordUserActivity()
        if (_uiState.value.accounts.isEmpty()) {
            emitSnackbar("当前没有可导出的账户")
            return
        }
        if (_uiState.value.settings.isSecurityActive()) {
            _uiState.update {
                it.copy(
                    activeDialog = ActiveDialog.VerifyIdentity(
                        subtitle = "请验证",
                        purpose = IdentityVerifyPurpose.EXPORT_LANP
                    )
                )
            }
        } else {
            _uiState.update { it.copy(activeDialog = ActiveDialog.ExportLanpPassword()) }
        }
    }

    fun confirmExportLanpPassword(password: String) {
        if (password.length < LanpCrypto.MIN_PASSWORD_LENGTH) {
            _uiState.update {
                it.copy(
                    activeDialog = ActiveDialog.ExportLanpPassword(
                        error = "加密密码长度至少需要 ${LanpCrypto.MIN_PASSWORD_LENGTH} 位"
                    )
                )
            }
            return
        }
        pendingExportPassword?.fill('\u0000')
        pendingExportPassword = password.toCharArray()
        _uiState.update { it.copy(activeDialog = ActiveDialog.None) }
        markExternalFlowStarted()
        val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        _events.tryEmit(UiEvent.LaunchCreateLanpDocument("Lan2FA_Backup_$ts.lanp"))
    }

    fun writeEncryptedLanpToUri(uri: Uri) {
        val pwChars = pendingExportPassword ?: return
        pendingExportPassword = null
        val accountsSnap = _uiState.value.accounts
        val tombSnap = tombstones.toList()
        val lockMode = _uiState.value.settings.effectiveSyncLockMode()

        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) {
                val plainBytes = OtpUriParser.exportVaultBundleToJson(accountsSnap, tombSnap, lockMode)
                    .toByteArray(Charsets.UTF_8)
                try {
                    val encrypted = LanpCrypto.encrypt(plainBytes, pwChars)
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(encrypted)
                        out.flush()
                    } != null
                } catch (_: Exception) {
                    false
                } finally {
                    plainBytes.fill(0)
                    pwChars.fill('\u0000')
                }
            }
            emitSnackbar(if (success) "已导出加密备份" else "导出失败")
        }
    }

    fun cancelPendingExport() {
        pendingExportPassword?.fill('\u0000')
        pendingExportPassword = null
    }

    // -------------------------------------------------------------------------
    // Settings: Appearance, Privacy & Optional App Lock
    // -------------------------------------------------------------------------

    fun setThemeMode(mode: ThemeMode) = updateSettings { it.copy(theme = mode.value) }
    fun setUseDynamicColor(enabled: Boolean) = updateSettings { it.copy(useDynamicColor = enabled) }

    fun toggleHideCodes() {
        val next = !_uiState.value.settings.hideCodes
        if (next) clearAllRevealedCodes()
        updateSettings { it.copy(hideCodes = next) }
    }

    fun setHideCodes(enabled: Boolean) {
        if (enabled) clearAllRevealedCodes()
        updateSettings { it.copy(hideCodes = enabled) }
    }

    fun setShowNextCode(enabled: Boolean) = updateSettings { it.copy(showNextCode = enabled) }
    fun setCopyWithoutSpaces(enabled: Boolean) = updateSettings { it.copy(copyWithoutSpaces = enabled) }
    fun setFlagSecure(enabled: Boolean) = updateSettings { it.copy(flagSecureEnabled = enabled) }
    fun setAutoLockPolicy(policy: AutoLockPolicy) = updateSettings { it.copy(autoLockMinutes = policy.minutes) }

    fun onToggleAppLockMaster(enable: Boolean) {
        recordUserActivity()
        val settings = _uiState.value.settings
        if (enable) {
            if (settings.useBiometrics || settings.hasAppPassword()) {
                val nowSec = nowUnixSeconds()
                updateSettings { it.copy(lockEnabled = true, localLockSetAt = nowSec) }
                reconcileCloudLockStateAfterSecurityChange(isDisablingLock = false)
            } else {
                // Prompt user to set an initial app password (or they can turn on biometrics directly)
                _uiState.update { it.copy(activeDialog = ActiveDialog.SetAppPassword(isChange = false)) }
            }
        } else {
            if (settings.isSecurityActive()) {
                _uiState.update {
                    it.copy(
                        activeDialog = ActiveDialog.VerifyIdentity(
                            subtitle = "请验证密码",
                            purpose = IdentityVerifyPurpose.DISABLE_LOCK
                        )
                    )
                }
            } else {
                updateSettings { it.copy(lockEnabled = false) }
            }
        }
    }

    fun onToggleBiometrics(enable: Boolean, hardwareAvailable: Boolean) {
        recordUserActivity()
        val settings = _uiState.value.settings
        val cap = BiometricHelper.getCapability(appContext)
        if (enable) {
            if (!hardwareAvailable || !cap.isAvailable) {
                emitSnackbar(cap.unavailableMessage.ifBlank { "当前系统未录入或不支持指纹 / 人脸" })
                return
            }
            val nowSec = nowUnixSeconds()
            updateSettings { it.copy(lockEnabled = true, useBiometrics = true, localLockSetAt = nowSec) }
            emitSnackbar("已启用${cap.unlockLabel}")
            reconcileCloudLockStateAfterSecurityChange(isDisablingLock = false)
        } else {
            if (settings.isSecurityActive()) {
                _uiState.update {
                    it.copy(
                        activeDialog = ActiveDialog.VerifyIdentity(
                            subtitle = cap.verifySubtitle,
                            purpose = IdentityVerifyPurpose.DISABLE_BIOMETRICS
                        )
                    )
                }
            } else {
                updateSettings { it.copy(useBiometrics = false) }
            }
        }
    }

    fun onRequestSetOrChangeAppPassword() {
        recordUserActivity()
        val settings = _uiState.value.settings
        if (settings.isSecurityActive()) {
            _uiState.update {
                it.copy(
                    activeDialog = ActiveDialog.VerifyIdentity(
                        subtitle = "请验证密码。",
                        purpose = IdentityVerifyPurpose.CHANGE_APP_PASSWORD
                    )
                )
            }
        } else {
            _uiState.update { it.copy(activeDialog = ActiveDialog.SetAppPassword(isChange = false)) }
        }
    }

    fun onRequestRemoveAppPassword() {
        recordUserActivity()
        if (!_uiState.value.settings.hasAppPassword()) return
        _uiState.update {
            it.copy(
                activeDialog = ActiveDialog.VerifyIdentity(
                    subtitle = "请验证密码。",
                    purpose = IdentityVerifyPurpose.REMOVE_APP_PASSWORD
                )
            )
        }
    }

    fun onIdentityVerified(purpose: IdentityVerifyPurpose) {
        _uiState.update { it.copy(activeDialog = ActiveDialog.None) }
        val settings = _uiState.value.settings
        when (purpose) {
            IdentityVerifyPurpose.DISABLE_LOCK -> {
                updateSettings { it.copy(lockEnabled = false, localLockSetAt = 0L) }
                emitSnackbar("已关闭应用锁")
                reconcileCloudLockStateAfterSecurityChange(isDisablingLock = true)
            }
            IdentityVerifyPurpose.DISABLE_BIOMETRICS -> {
                val cap = BiometricHelper.getCapability(appContext)
                val remainLock = settings.hasAppPassword()
                updateSettings {
                    it.copy(
                        useBiometrics = false,
                        lockEnabled = remainLock,
                        localLockSetAt = if (remainLock) it.localLockSetAt else 0L
                    )
                }
                emitSnackbar(if (remainLock) "已关闭${cap.unlockLabel}，保留应用密码" else "已关闭应用锁")
                reconcileCloudLockStateAfterSecurityChange(isDisablingLock = true)
            }
            IdentityVerifyPurpose.REMOVE_APP_PASSWORD -> {
                val cap = BiometricHelper.getCapability(appContext)
                val remainLock = settings.useBiometrics
                updateSettings {
                    it.copy(
                        passwordSaltHex = "",
                        passwordHashHex = "",
                        lockEnabled = remainLock,
                        localLockSetAt = if (remainLock) it.localLockSetAt else 0L
                    )
                }
                emitSnackbar(if (remainLock) "已移除应用密码，保留${cap.unlockLabel}" else "已关闭应用锁")
                reconcileCloudLockStateAfterSecurityChange(isDisablingLock = true)
            }
            IdentityVerifyPurpose.CHANGE_APP_PASSWORD -> {
                _uiState.update { it.copy(activeDialog = ActiveDialog.SetAppPassword(isChange = true)) }
            }
            IdentityVerifyPurpose.EXPORT_LANP -> {
                _uiState.update { it.copy(activeDialog = ActiveDialog.ExportLanpPassword()) }
            }
            IdentityVerifyPurpose.CHANGE_SYNC_PASSWORD -> {
                promptForNewSyncPassword()
            }
        }
    }

    fun confirmSetAppPassword(newPassword: String) {
        viewModelScope.launch {
            val hashed = withContext(Dispatchers.Default) {
                PasswordHasher.hashPassword(newPassword)
            }
            if (hashed == null) {
                emitSnackbar("密码长度至少 ${PasswordHasher.MIN_PASSWORD_LENGTH} 位")
                return@launch
            }
            val nowSec = nowUnixSeconds()
            updateSettings {
                it.copy(
                    lockEnabled = true,
                    passwordSaltHex = hashed.saltHex,
                    passwordHashHex = hashed.hashHex,
                    localLockSetAt = nowSec
                )
            }
            _uiState.update { it.copy(activeDialog = ActiveDialog.None) }
            emitSnackbar("密码已保存")
            reconcileCloudLockStateAfterSecurityChange(
                newlySetAppPassword = newPassword,
                isDisablingLock = false
            )
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_uiState.value.settings)
        vaultStorage.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
    }

    // -------------------------------------------------------------------------
    // Cloud Sync Configuration, OAuth 2.0 PKCE & 3-State Lock Reconciliation
    // -------------------------------------------------------------------------

    fun setSyncProviderMode(mode: SyncProviderMode) {
        updateSettings {
            it.copy(
                syncProviderMode = mode.value,
                syncAuthMode = if (mode == SyncProviderMode.OFFICIAL) SyncAuthMode.WEB_OAUTH.value else it.syncAuthMode
            )
        }
        _uiState.update { it.copy(healthCheckStatus = null) }
    }

    fun setSyncAuthMode(mode: SyncAuthMode) {
        updateSettings { it.copy(syncAuthMode = mode.value) }
    }

    fun updateSelfHostedConfig(serverUrl: String, clientId: String) {
        updateSettings {
            it.copy(
                syncServerUrl = serverUrl.trim(),
                syncOAuthClientId = clientId.trim()
            )
        }
    }

    fun setSyncAutoEnabled(enabled: Boolean) {
        updateSettings { it.copy(syncAutoEnabled = enabled) }
    }

    fun testServerHealth(rawUrl: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(healthCheckStatus = "正在检测服务器连接...") }
            val result = syncApiClient.checkHealth(rawUrl)
            result.onSuccess { info ->
                _uiState.update {
                    it.copy(
                        healthCheckStatus = "连接成功 · ${info.officialName.ifBlank { "Lan2FA Server" }} v${info.version}"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(healthCheckStatus = "连接失败：${err.message ?: "未知错误"}") }
            }
        }
    }

    /**
     * Initiates OAuth 2.0 + PKCE (S256) login via Chrome Custom Tabs (never WebView!).
     */
    fun startWebOAuthLogin() {
        recordUserActivity()
        val settings = _uiState.value.settings
        val urlRes = syncApiClient.resolveServerBaseUrl(settings)
        if (!urlRes.valid) {
            emitSnackbar(urlRes.error)
            return
        }
        val clientId = syncApiClient.resolveClientId(settings)
        val created = syncApiClient.createOAuthSession(
            serverBaseUrl = urlRes.normalizedUrl,
            clientId = clientId,
            deviceId = settings.syncDeviceId,
            providerMode = settings.providerMode
        )
        if (created == null) {
            emitSnackbar("无法创建 OAuth 授权会话")
            return
        }
        val (authorizeUrl, session) = created
        pendingOAuthSession = session
        markExternalFlowStarted()
        _uiState.update { it.copy(isOAuthWaiting = true, syncStatusBanner = "正在等待浏览器完成授权...") }
        _events.tryEmit(UiEvent.LaunchCustomTab(authorizeUrl))
    }

    fun cancelWebOAuthLogin() {
        pendingOAuthSession = null
        _uiState.update { it.copy(isOAuthWaiting = false, syncStatusBanner = null) }
    }

    /**
     * Handles Deep Link callback `lan2fa://oauth/callback?code=...&state=...` delivered to MainActivity.
     */
    fun handleOAuthCallbackUri(uri: Uri) {
        val pending = pendingOAuthSession ?: return
        pendingOAuthSession = null
        _uiState.update { it.copy(isOAuthWaiting = false, isSyncBusy = true, syncStatusBanner = "正在登录...") }

        viewModelScope.launch {
            val deviceId = _uiState.value.settings.syncDeviceId
            val exchange = syncApiClient.exchangeOAuthCallback(pending, uri, deviceId)
            _uiState.update { it.copy(isSyncBusy = false, syncStatusBanner = null) }

            if (exchange.status != SyncStatus.OK) {
                val msg = exchange.errorMessage.ifBlank { "登录失败" }
                if (_uiState.value.isLocked) {
                    _uiState.update { it.copy(lockError = msg) }
                }
                emitSnackbar(msg)
                return@launch
            }

            val info = exchange.accountInfo
            val prevSettings = _uiState.value.settings
            val changedAccount = isDifferentSyncAccount(prevSettings, pending.serverBaseUrl, info)
            val effectiveLastHandled = if (changedAccount) 0L else prevSettings.lastHandledResetAt
            val resetUnack = SyncLockResetPolicy.isUnacknowledgedReset(
                remoteLockMode = info.lockMode,
                remoteLockResetAt = info.lockResetAt,
                lastHandledResetAt = effectiveLastHandled,
                localLockSetAt = prevSettings.localLockSetAt
            )

            updateSettings {
                it.copy(
                    syncEnabled = true,
                    syncProviderMode = pending.providerMode.value,
                    syncAuthMode = SyncAuthMode.WEB_OAUTH.value,
                    syncAccountEmail = info.email.ifBlank { info.displayName.ifBlank { "已连接" } },
                    syncAccountUserId = info.userId,
                    syncRemoteLockMode = info.lockMode.rank,
                    syncRemoteLockRequired = info.lockRequired,
                    syncLastRevision = info.revision,
                    lastHandledResetAt = if (changedAccount) 0L else it.lastHandledResetAt
                )
            }

            if (_uiState.value.isLocked) {
                if (resetUnack) {
                    applyGlobalLockReset(
                        resetAt = info.lockResetAt,
                        newVaultKey = info.vaultKey,
                        showToast = true,
                        diskCredsIfLocked = exchange.credentials
                    )
                    orchestrateSync(
                        remoteHasVaultHint = info.hasVault,
                        remoteLockModeHint = SyncLockMode.NONE,
                        silent = false,
                        allowDowngrade = true,
                        skipPreflightCheck = true
                    )
                } else {
                    if (info.lockMode == SyncLockMode.NONE && info.lockResetAt > effectiveLastHandled) {
                        updateSettings { it.copy(lastHandledResetAt = maxOf(it.lastHandledResetAt, info.lockResetAt)) }
                    }
                    vaultStorage.saveSyncCredentials(exchange.credentials)
                    exchange.credentials.clearSecure()
                    _uiState.update {
                        it.copy(
                            lockCanReloginSync = false,
                            lockError = "云端尚未关闭应用锁，请先前往网页重置或输入密码解锁"
                        )
                    }
                }
                return@launch
            }

            syncCredentials.clearSecure()
            syncCredentials = exchange.credentials
            vaultStorage.saveSyncCredentials(syncCredentials)

            if (resetUnack) {
                applyGlobalLockReset(
                    resetAt = info.lockResetAt,
                    newVaultKey = info.vaultKey,
                    showToast = true
                )
                orchestrateSync(
                    remoteHasVaultHint = info.hasVault,
                    remoteLockModeHint = SyncLockMode.NONE,
                    silent = false,
                    allowDowngrade = true,
                    skipPreflightCheck = true
                )
                return@launch
            }

            if (info.lockMode == SyncLockMode.NONE && info.lockResetAt > effectiveLastHandled) {
                updateSettings { it.copy(lastHandledResetAt = maxOf(it.lastHandledResetAt, info.lockResetAt)) }
            }

            _uiState.update { it.copy(hasCachedSyncPassword = syncCredentials.hasSyncPassword()) }
            emitSnackbar("正在同步...")

            // Trigger 3-state encrypted sync immediately:
            // - lock_mode == NONE -> passwordless sync with vault_key (NO prompt!)
            // - APP_PASSWORD -> prompts App Lock Password once
            // - SYNC_PASSWORD -> sets or verifies Sync Password once
            orchestrateSync(
                remoteHasVaultHint = info.hasVault,
                remoteLockModeHint = info.lockMode,
                silent = false,
                skipPreflightCheck = true
            )
        }
    }

    fun connectWithApiKey(serverUrl: String, apiKey: String) {
        recordUserActivity()
        val trimmedKey = apiKey.trim()
        if (trimmedKey.length < 8) {
            emitSnackbar("请输入有效的API Key")
            return
        }
        val urlRes = syncApiClient.normalizeAndValidateServerUrl(serverUrl)
        if (!urlRes.valid) {
            emitSnackbar(urlRes.error)
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSyncBusy = true, syncStatusBanner = "正在验证 API Key...") }
            val tempCred = SyncCredentials().apply { setApiKey(trimmedKey) }
            val settings = _uiState.value.settings
            val clientId = syncApiClient.resolveClientId(settings)
            val (info, _) = syncApiClient.verifyConnection(
                serverBaseUrl = urlRes.normalizedUrl,
                authMode = SyncAuthMode.API_KEY,
                inOutCred = tempCred,
                clientId = clientId,
                deviceId = settings.syncDeviceId,
                requestVaultKey = false
            )
            _uiState.update { it.copy(isSyncBusy = false, syncStatusBanner = null) }

            if (info.status != SyncStatus.OK) {
                tempCred.clearSecure()
                emitSnackbar(info.errorMessage.ifBlank { "API Key 错误" })
                return@launch
            }

            syncCredentials.clearSecure()
            syncCredentials = tempCred
            vaultStorage.saveSyncCredentials(syncCredentials)

            val prevSettings = _uiState.value.settings
            val changedAccount = isDifferentSyncAccount(prevSettings, urlRes.normalizedUrl, info)
            val effectiveLastHandled = if (changedAccount) 0L else prevSettings.lastHandledResetAt
            val resetUnack = SyncLockResetPolicy.isUnacknowledgedReset(
                remoteLockMode = info.lockMode,
                remoteLockResetAt = info.lockResetAt,
                lastHandledResetAt = effectiveLastHandled,
                localLockSetAt = prevSettings.localLockSetAt
            )

            updateSettings {
                it.copy(
                    syncEnabled = true,
                    syncProviderMode = SyncProviderMode.SELF_HOSTED.value,
                    syncAuthMode = SyncAuthMode.API_KEY.value,
                    syncServerUrl = urlRes.normalizedUrl,
                    syncAccountEmail = info.email.ifBlank { info.displayName.ifBlank { "API Key" } },
                    syncAccountUserId = info.userId,
                    syncRemoteLockMode = info.lockMode.rank,
                    syncRemoteLockRequired = info.lockRequired,
                    syncLastRevision = info.revision,
                    lastHandledResetAt = if (changedAccount) 0L else it.lastHandledResetAt
                )
            }

            if (resetUnack) {
                applyGlobalLockReset(
                    resetAt = info.lockResetAt,
                    newVaultKey = info.vaultKey,
                    showToast = true
                )
                orchestrateSync(
                    remoteHasVaultHint = info.hasVault,
                    remoteLockModeHint = SyncLockMode.NONE,
                    silent = false,
                    allowDowngrade = true,
                    skipPreflightCheck = true
                )
                return@launch
            }

            if (info.lockMode == SyncLockMode.NONE && info.lockResetAt > effectiveLastHandled) {
                updateSettings { it.copy(lastHandledResetAt = maxOf(it.lastHandledResetAt, info.lockResetAt)) }
            }

            _uiState.update { it.copy(hasCachedSyncPassword = syncCredentials.hasSyncPassword()) }
            emitSnackbar("正在同步...")

            orchestrateSync(
                remoteHasVaultHint = info.hasVault,
                remoteLockModeHint = info.lockMode,
                silent = false,
                skipPreflightCheck = true
            )
        }
    }

    fun syncNowManual() {
        recordUserActivity()
        val state = _uiState.value
        if (!state.settings.syncEnabled || state.isSyncBusy || state.isOAuthWaiting || state.isLocked) return
        orchestrateSync(
            remoteHasVaultHint = true,
            remoteLockModeHint = state.settings.remoteSyncLockMode(),
            silent = false
        )
    }

    fun triggerAutoSyncIfConnected() {
        val state = _uiState.value
        if (!state.settings.syncEnabled ||
            !state.settings.syncAutoEnabled ||
            state.isSyncBusy ||
            state.isOAuthWaiting ||
            state.isLocked
        ) return
        if (!syncCredentials.hasAuthMaterial()) return
        val effMode = state.settings.effectiveSyncLockMode()
        if (effMode != SyncLockMode.NONE && !syncCredentials.hasSyncPassword()) {
            if (!checkedRemoteResetWhileUnlocked) {
                checkedRemoteResetWhileUnlocked = true
                checkRemoteLockResetIfConnected()
            }
            return
        }

        orchestrateSync(
            remoteHasVaultHint = true,
            remoteLockModeHint = state.settings.remoteSyncLockMode(),
            silent = true
        )
    }

    /**
     * Exact 3-state E2EE Cloud Sync Orchestrator matching Windows EnsureSyncPasswordAndSyncAsync.
     */
    private fun orchestrateSync(
        remoteHasVaultHint: Boolean,
        remoteLockModeHint: SyncLockMode,
        silent: Boolean,
        allowDowngrade: Boolean = false,
        overrideDecrypt: CharArray = CharArray(0),
        overrideEncrypt: CharArray = CharArray(0),
        forcePush: Boolean = false,
        errorBanner: String? = null,
        skipPreflightCheck: Boolean = false
    ) {
        val settings = _uiState.value.settings
        if (!settings.syncEnabled || !syncCredentials.hasAuthMaterial()) {
            overrideDecrypt.fill('\u0000')
            overrideEncrypt.fill('\u0000')
            return
        }

        val localLockMode = settings.localSyncLockMode()
        val effectiveLockMode = if (allowDowngrade) {
            localLockMode
        } else {
            SyncLockMode.max(localLockMode, remoteLockModeHint)
        }

        val willNeedPrompt = when (effectiveLockMode) {
            SyncLockMode.APP_PASSWORD -> overrideEncrypt.isEmpty() && !syncCredentials.hasSyncPassword()
            SyncLockMode.SYNC_PASSWORD -> {
                if (remoteHasVaultHint && remoteLockModeHint == SyncLockMode.APP_PASSWORD) {
                    val hasDec = overrideDecrypt.isNotEmpty() || syncCredentials.hasSyncPassword()
                    !hasDec || overrideEncrypt.isEmpty()
                } else {
                    val creatingNew = !remoteHasVaultHint || remoteLockModeHint != SyncLockMode.SYNC_PASSWORD
                    !(overrideEncrypt.isNotEmpty() || (!creatingNew && syncCredentials.hasSyncPassword()))
                }
            }
            SyncLockMode.NONE -> false
        }

        // Before prompting for App Lock / Sync Password, check /api/v1/auth/verify for global /forget reset
        if (willNeedPrompt && !silent && !skipPreflightCheck) {
            verifyRemoteLockResetBeforePrompt(
                allowDowngrade = allowDowngrade,
                overrideDecrypt = overrideDecrypt,
                overrideEncrypt = overrideEncrypt,
                forcePush = forcePush,
                errorBanner = errorBanner
            )
            return
        }

        // State 2: APP_PASSWORD -> prompt once for App Lock Password (NEVER ask to set a separate Sync Password)
        if (effectiveLockMode == SyncLockMode.APP_PASSWORD) {
            val hasKey = overrideEncrypt.isNotEmpty() || syncCredentials.hasSyncPassword()
            if (!hasKey) {
                if (silent) {
                    overrideDecrypt.fill('\u0000')
                    overrideEncrypt.fill('\u0000')
                    return
                }
                val verifyLocal = (localLockMode == SyncLockMode.APP_PASSWORD) &&
                    (!remoteHasVaultHint || remoteLockModeHint == SyncLockMode.NONE)
                val subtitle = if (verifyLocal) {
                    "请输入本机应用锁密码"
                } else {
                    "请输入应用锁密码完成验证"
                }
                _uiState.update {
                    it.copy(
                        activeDialog = ActiveDialog.SyncPasswordPrompt(
                            title = "验证应用锁密码",
                            subtitle = subtitle,
                            label = "应用锁密码",
                            requireConfirm = false,
                            error = errorBanner,
                            verifySaltHex = if (verifyLocal) settings.passwordSaltHex else null,
                            verifyHashHex = if (verifyLocal) settings.passwordHashHex else null,
                            showForgetResetLink = true,
                            onSubmitted = { entered ->
                                _uiState.update { st -> st.copy(activeDialog = ActiveDialog.None) }
                                if (overrideDecrypt.isNotEmpty()) {
                                    orchestrateSync(
                                        remoteHasVaultHint, remoteLockModeHint, silent = false,
                                        allowDowngrade = allowDowngrade,
                                        overrideDecrypt = overrideDecrypt,
                                        overrideEncrypt = entered.toCharArray(),
                                        forcePush = forcePush,
                                        skipPreflightCheck = true
                                    )
                                } else {
                                    syncCredentials.setSyncPassword(entered)
                                    orchestrateSync(
                                        remoteHasVaultHint, remoteLockModeHint, silent = false,
                                        allowDowngrade = allowDowngrade,
                                        forcePush = forcePush,
                                        skipPreflightCheck = true
                                    )
                                }
                            }
                        )
                    )
                }
                return
            }
        }
        // State 3: SYNC_PASSWORD -> set or verify dedicated Sync Password (ONLY when Biometrics / Windows Hello active)
        else if (effectiveLockMode == SyncLockMode.SYNC_PASSWORD) {
            if (remoteHasVaultHint && remoteLockModeHint == SyncLockMode.APP_PASSWORD) {
                // Subcase A: Remote is AppPassword-encrypted while Android has Biometrics enabled
                val decSecret = if (overrideDecrypt.isNotEmpty()) {
                    overrideDecrypt
                } else if (syncCredentials.hasSyncPassword()) {
                    syncCredentials.syncPassword.copyOf()
                } else {
                    CharArray(0)
                }

                if (decSecret.isEmpty()) {
                    if (silent) {
                        overrideEncrypt.fill('\u0000')
                        return
                    }
                    _uiState.update {
                        it.copy(
                            activeDialog = ActiveDialog.SyncPasswordPrompt(
                                title = "验证应用锁密码",
                                subtitle = "请先输入应用锁密码，设置同步密码。",
                                label = "应用锁密码",
                                requireConfirm = false,
                                error = errorBanner,
                                showForgetResetLink = true,
                                onSubmitted = { oldAppPw ->
                                    _uiState.update { st -> st.copy(activeDialog = ActiveDialog.None) }
                                    orchestrateSync(
                                        remoteHasVaultHint = true,
                                        remoteLockModeHint = SyncLockMode.APP_PASSWORD,
                                        silent = false,
                                        allowDowngrade = false,
                                        overrideDecrypt = oldAppPw.toCharArray(),
                                        overrideEncrypt = overrideEncrypt,
                                        forcePush = true,
                                        skipPreflightCheck = true
                                    )
                                }
                            )
                        )
                    }
                    return
                }

                if (overrideEncrypt.isEmpty()) {
                    if (silent) {
                        decSecret.fill('\u0000')
                        return
                    }
                    _uiState.update {
                        it.copy(
                            activeDialog = ActiveDialog.SyncPasswordPrompt(
                                title = "设置同步密码",
                                subtitle = "请设置同步密码。",
                                label = "同步密码",
                                requireConfirm = true,
                                error = null,
                                onSubmitted = { newSyncPw ->
                                    _uiState.update { st -> st.copy(activeDialog = ActiveDialog.None) }
                                    orchestrateSync(
                                        remoteHasVaultHint = true,
                                        remoteLockModeHint = SyncLockMode.APP_PASSWORD,
                                        silent = false,
                                        allowDowngrade = false,
                                        overrideDecrypt = decSecret,
                                        overrideEncrypt = newSyncPw.toCharArray(),
                                        forcePush = true,
                                        skipPreflightCheck = true
                                    )
                                }
                            )
                        )
                    }
                    return
                }
            } else {
                // Subcase B: Creating new Sync Password or verifying existing Sync Password
                val creatingNew = !remoteHasVaultHint || remoteLockModeHint != SyncLockMode.SYNC_PASSWORD
                val hasKey = overrideEncrypt.isNotEmpty() || (!creatingNew && syncCredentials.hasSyncPassword())
                if (!hasKey) {
                    if (silent) {
                        overrideDecrypt.fill('\u0000')
                        return
                    }
                    val title = if (creatingNew) "设置同步密码" else "验证同步密码"
                    val subtitle = if (creatingNew) {
                        "设置同步密码。"
                    } else {
                        "设置同步密码。"
                    }
                    _uiState.update {
                        it.copy(
                            activeDialog = ActiveDialog.SyncPasswordPrompt(
                                title = title,
                                subtitle = subtitle,
                                label = "同步密码",
                                requireConfirm = creatingNew,
                                error = errorBanner,
                                showForgetResetLink = !creatingNew,
                                onSubmitted = { entered ->
                                    _uiState.update { st -> st.copy(activeDialog = ActiveDialog.None) }
                                    if (creatingNew) {
                                        orchestrateSync(
                                            remoteHasVaultHint = remoteHasVaultHint,
                                            remoteLockModeHint = remoteLockModeHint,
                                            silent = false,
                                            allowDowngrade = allowDowngrade,
                                            overrideDecrypt = overrideDecrypt,
                                            overrideEncrypt = entered.toCharArray(),
                                            forcePush = true,
                                            skipPreflightCheck = true
                                        )
                                    } else {
                                        syncCredentials.setSyncPassword(entered)
                                        orchestrateSync(
                                            remoteHasVaultHint = remoteHasVaultHint,
                                            remoteLockModeHint = remoteLockModeHint,
                                            silent = false,
                                            allowDowngrade = allowDowngrade,
                                            forcePush = forcePush,
                                            skipPreflightCheck = true
                                        )
                                    }
                                }
                            )
                        )
                    }
                    return
                }
            }
        }

        // State 1 (NONE) or key is ready -> Execute encrypted bidirectional sync!
        val urlRes = syncApiClient.resolveServerBaseUrl(settings)
        if (!urlRes.valid) {
            overrideDecrypt.fill('\u0000')
            overrideEncrypt.fill('\u0000')
            if (!silent) emitSnackbar(urlRes.error)
            return
        }

        val authMode = authModeFor(settings)
        val clientId = syncApiClient.resolveClientId(settings)
        val accountsSnap = _uiState.value.accounts
        val tombSnap = tombstones.toList()
        val credCopy = syncCredentials.copy()
        val syncOpts = SyncVaultOptions(
            localDeviceLockMode = localLockMode,
            knownRevision = settings.syncLastRevision,
            localLockSetAt = settings.localLockSetAt,
            lastHandledResetAt = settings.lastHandledResetAt,
            allowDowngrade = allowDowngrade,
            forcePush = forcePush,
            overrideDecryptSecret = overrideDecrypt.copyOf(),
            overrideEncryptSecret = overrideEncrypt.copyOf()
        )

        viewModelScope.launch {
            _uiState.update { it.copy(isSyncBusy = true) }
            val (result, credUpdated) = syncApiClient.syncVault(
                serverBaseUrl = urlRes.normalizedUrl,
                authMode = authMode,
                inOutCred = credCopy,
                clientId = clientId,
                deviceId = settings.syncDeviceId,
                options = syncOpts,
                localAccounts = accountsSnap,
                localTombstones = tombSnap
            )
            syncOpts.clearOverrides()
            _uiState.update { it.copy(isSyncBusy = false) }

            if (credUpdated) {
                syncCredentials.setAccessToken(String(credCopy.accessToken))
                syncCredentials.setRefreshToken(String(credCopy.refreshToken))
                syncCredentials.tokenExpiresAt = credCopy.tokenExpiresAt
                if (credCopy.hasVaultKey()) {
                    syncCredentials.setVaultKey(String(credCopy.vaultKey))
                }
            }
            credCopy.clearSecure()

            when (result.status) {
                SyncStatus.AUTH_FAILED -> {
                    overrideDecrypt.fill('\u0000')
                    overrideEncrypt.fill('\u0000')
                    handleSyncAuthFailed(fromLockScreen = false, message = result.errorMessage)
                }
                SyncStatus.SYNC_PASSWORD_REQUIRED -> {
                    overrideDecrypt.fill('\u0000')
                    overrideEncrypt.fill('\u0000')
                    var banner: String? = null
                    if (syncCredentials.hasSyncPassword() &&
                        syncCredentials.syncPassword.size < LanpCrypto.MIN_PASSWORD_LENGTH
                    ) {
                        syncCredentials.clearSyncPassword()
                        _uiState.update { it.copy(hasCachedSyncPassword = false) }
                        banner = result.errorMessage.takeIf { it.isNotBlank() }
                    }
                    if (!silent) {
                        orchestrateSync(
                            remoteHasVaultHint = result.remoteHasVault,
                            remoteLockModeHint = result.remoteLockMode,
                            silent = false,
                            allowDowngrade = false,
                            forcePush = forcePush,
                            errorBanner = banner,
                            skipPreflightCheck = true
                        )
                    }
                }
                SyncStatus.SYNC_UPGRADE_PASSWORD_REQUIRED -> {
                    val dec = if (overrideDecrypt.isNotEmpty()) {
                        overrideDecrypt
                    } else if (syncCredentials.hasSyncPassword()) {
                        syncCredentials.syncPassword.copyOf()
                    } else {
                        CharArray(0)
                    }
                    overrideEncrypt.fill('\u0000')
                    if (!silent) {
                        orchestrateSync(
                            remoteHasVaultHint = true,
                            remoteLockModeHint = SyncLockMode.APP_PASSWORD,
                            silent = false,
                            allowDowngrade = false,
                            overrideDecrypt = dec,
                            forcePush = true,
                            skipPreflightCheck = true
                        )
                    } else {
                        dec.fill('\u0000')
                    }
                }
                SyncStatus.SYNC_PASSWORD_MISMATCH -> {
                    val msg = if (overrideDecrypt.isNotEmpty()) {
                        overrideDecrypt.fill('\u0000')
                        "密码错误"
                    } else {
                        syncCredentials.clearSyncPassword()
                        _uiState.update { it.copy(hasCachedSyncPassword = false) }
                        "密码错误"
                    }
                    overrideEncrypt.fill('\u0000')
                    if (!silent) {
                        orchestrateSync(
                            remoteHasVaultHint = true,
                            remoteLockModeHint = result.remoteLockMode,
                            silent = false,
                            allowDowngrade = false,
                            forcePush = forcePush,
                            errorBanner = msg,
                            skipPreflightCheck = true
                        )
                    }
                }
                SyncStatus.OK -> {
                    if (result.remoteLockMode == SyncLockMode.NONE) {
                        syncCredentials.clearSyncPassword()
                    } else if (overrideEncrypt.isNotEmpty()) {
                        syncCredentials.setSyncPassword(overrideEncrypt)
                    }
                    overrideDecrypt.fill('\u0000')
                    overrideEncrypt.fill('\u0000')

                    if (result.localChanged) {
                        tombstones = result.mergedTombstones.toMutableList()
                        persistVault(result.mergedAccounts)
                    }
                    val nowSec = nowUnixSeconds()
                    updateSettings {
                        it.copy(
                            syncLastRevision = result.newRevision,
                            syncLastTime = nowSec,
                            syncRemoteLockMode = result.remoteLockMode.rank,
                            syncRemoteLockRequired = result.remoteLockRequired,
                            lastHandledResetAt = maxOf(it.lastHandledResetAt, result.lockResetAt)
                        )
                    }
                    if (result.lockResetTriggered) {
                        applyGlobalLockReset(
                            resetAt = result.lockResetAt,
                            newVaultKey = null,
                            showToast = true
                        )
                    } else {
                        vaultStorage.saveSyncCredentials(syncCredentials)
                        _uiState.update { it.copy(hasCachedSyncPassword = syncCredentials.hasSyncPassword()) }
                    }

                    if (!silent) {
                        val msg = when {
                            result.localChanged -> "云同步完成 · 已导入共 ${_uiState.value.accounts.size} 个账户"
                            result.pushedToCloud -> "云同步完成 · 已上传至云端"
                            else -> "云同步完成 · 已是最新状态"
                        }
                        emitSnackbar(msg)
                    }
                }
                else -> {
                    overrideDecrypt.fill('\u0000')
                    overrideEncrypt.fill('\u0000')
                    if (!silent) {
                        emitSnackbar(result.errorMessage.ifBlank { "云同步失败" })
                    }
                }
            }
        }
    }

    /**
     * Reconciles cloud lock_mode when user enables/changes/disables App Lock or Biometrics in Settings.
     * Supports automatic downgrade back to `none` via `GET /api/v1/auth/verify?request_vault_key=1`.
     */
    private fun reconcileCloudLockStateAfterSecurityChange(
        newlySetAppPassword: String = "",
        isDisablingLock: Boolean
    ) {
        val state = _uiState.value
        val settings = state.settings
        if (!settings.syncEnabled || !syncCredentials.hasAuthMaterial() || state.isSyncBusy || state.isOAuthWaiting) {
            return
        }

        val localMode = settings.localSyncLockMode()
        val remoteMode = settings.remoteSyncLockMode()

        // Case 1: Biometrics enabled locally -> upgrade cloud to SYNC_PASSWORD
        if (localMode == SyncLockMode.SYNC_PASSWORD) {
            if (remoteMode != SyncLockMode.SYNC_PASSWORD || !syncCredentials.hasSyncPassword()) {
                val oldDec = if (remoteMode == SyncLockMode.APP_PASSWORD) {
                    syncCredentials.syncPassword.copyOf()
                } else CharArray(0)
                orchestrateSync(
                    remoteHasVaultHint = true,
                    remoteLockModeHint = remoteMode,
                    silent = false,
                    overrideDecrypt = oldDec,
                    forcePush = true
                )
            }
            return
        }

        // Case 2: App Password set or changed (no Biometrics locally)
        if (localMode == SyncLockMode.APP_PASSWORD && !isDisablingLock) {
            if (remoteMode == SyncLockMode.SYNC_PASSWORD) return
            if (newlySetAppPassword.isNotEmpty()) {
                val oldDec = if (remoteMode == SyncLockMode.APP_PASSWORD && syncCredentials.hasSyncPassword()) {
                    syncCredentials.syncPassword.copyOf()
                } else CharArray(0)
                orchestrateSync(
                    remoteHasVaultHint = true,
                    remoteLockModeHint = remoteMode,
                    silent = false,
                    overrideDecrypt = oldDec,
                    overrideEncrypt = newlySetAppPassword.toCharArray(),
                    forcePush = true
                )
                return
            }
            if (remoteMode == SyncLockMode.NONE) {
                orchestrateSync(
                    remoteHasVaultHint = true,
                    remoteLockModeHint = SyncLockMode.NONE,
                    silent = false,
                    forcePush = true
                )
            }
            return
        }

        // Case 3: Local device disabled App Lock or Biometrics -> check whether cloud can safely downgrade
        if (isDisablingLock) {
            val urlRes = syncApiClient.resolveServerBaseUrl(settings)
            if (!urlRes.valid) return
            val authMode = if (settings.providerMode == SyncProviderMode.SELF_HOSTED &&
                settings.authMode == SyncAuthMode.API_KEY
            ) SyncAuthMode.API_KEY else SyncAuthMode.WEB_OAUTH
            val clientId = syncApiClient.resolveClientId(settings)
            val credCopy = syncCredentials.copy()

            viewModelScope.launch {
                _uiState.update { it.copy(isSyncBusy = true) }
                val (info, credUpdated) = syncApiClient.verifyConnection(
                    serverBaseUrl = urlRes.normalizedUrl,
                    authMode = authMode,
                    inOutCred = credCopy,
                    clientId = clientId,
                    deviceId = settings.syncDeviceId,
                    requestVaultKey = true
                )
                _uiState.update { it.copy(isSyncBusy = false) }

                if (credUpdated) {
                    syncCredentials.setAccessToken(String(credCopy.accessToken))
                    syncCredentials.setRefreshToken(String(credCopy.refreshToken))
                    syncCredentials.tokenExpiresAt = credCopy.tokenExpiresAt
                    if (credCopy.hasVaultKey()) syncCredentials.setVaultKey(String(credCopy.vaultKey))
                }
                credCopy.clearSecure()
                if (info.status == SyncStatus.AUTH_FAILED) {
                    handleSyncAuthFailed(fromLockScreen = false, message = info.errorMessage)
                    return@launch
                }
                if (info.status != SyncStatus.OK) return@launch

                val curSettings = _uiState.value.settings
                if (info.lockMode == SyncLockMode.NONE && info.lockResetAt > curSettings.lastHandledResetAt) {
                    if (SyncLockResetPolicy.isUnacknowledgedReset(
                            remoteLockMode = info.lockMode,
                            remoteLockResetAt = info.lockResetAt,
                            lastHandledResetAt = curSettings.lastHandledResetAt,
                            localLockSetAt = curSettings.localLockSetAt
                        ) && curSettings.localSyncLockMode() != SyncLockMode.NONE
                    ) {
                        applyGlobalLockReset(info.lockResetAt, info.vaultKey, showToast = true)
                        return@launch
                    } else {
                        updateSettings { it.copy(lastHandledResetAt = maxOf(it.lastHandledResetAt, info.lockResetAt)) }
                    }
                }

                val desiredMode = SyncLockMode.max(localMode, info.otherDevicesLockMode)
                if (desiredMode == SyncLockMode.NONE &&
                    info.lockMode != SyncLockMode.NONE &&
                    syncCredentials.hasVaultKey()
                ) {
                    // All devices unlocked -> safely re-encrypt with vault_key and downgrade to NONE!
                    orchestrateSync(
                        remoteHasVaultHint = info.hasVault,
                        remoteLockModeHint = info.lockMode,
                        silent = false,
                        allowDowngrade = true,
                        overrideDecrypt = syncCredentials.syncPassword.copyOf(),
                        overrideEncrypt = syncCredentials.vaultKey.copyOf(),
                        forcePush = true,
                        skipPreflightCheck = true
                    )
                } else if (desiredMode == SyncLockMode.APP_PASSWORD &&
                    info.lockMode == SyncLockMode.SYNC_PASSWORD
                ) {
                    // Biometrics turned off on Android, App Password remains, no other Biometric/Hello device
                    _uiState.update {
                        it.copy(
                            activeDialog = ActiveDialog.SyncPasswordPrompt(
                                title = "切换为应用锁密码同步",
                                subtitle = "请输入应用锁密码",
                                label = "应用锁密码",
                                requireConfirm = false,
                                verifySaltHex = settings.passwordSaltHex,
                                verifyHashHex = settings.passwordHashHex,
                                showForgetResetLink = true,
                                onSubmitted = { appPw ->
                                    _uiState.update { st -> st.copy(activeDialog = ActiveDialog.None) }
                                    orchestrateSync(
                                        remoteHasVaultHint = info.hasVault,
                                        remoteLockModeHint = info.lockMode,
                                        silent = false,
                                        allowDowngrade = true,
                                        overrideDecrypt = syncCredentials.syncPassword.copyOf(),
                                        overrideEncrypt = appPw.toCharArray(),
                                        forcePush = true,
                                        skipPreflightCheck = true
                                    )
                                }
                            )
                        )
                    }
                }
            }
        }
    }

    /**
     * Only callable when effectiveSyncLockMode == SYNC_PASSWORD.
     */
    fun onRequestChangeSyncPassword() {
        recordUserActivity()
        val settings = _uiState.value.settings
        if (!settings.syncEnabled || settings.effectiveSyncLockMode() != SyncLockMode.SYNC_PASSWORD) return
        if (settings.isSecurityActive()) {
            _uiState.update {
                it.copy(
                    activeDialog = ActiveDialog.VerifyIdentity(
                        subtitle = "请输入密码 。",
                        purpose = IdentityVerifyPurpose.CHANGE_SYNC_PASSWORD
                    )
                )
            }
        } else {
            promptForNewSyncPassword()
        }
    }

    private fun promptForNewSyncPassword() {
        _uiState.update {
            it.copy(
                activeDialog = ActiveDialog.SyncPasswordPrompt(
                    title = "修改同步密码",
                    subtitle = "",
                    label = "新同步密码",
                    requireConfirm = true,
                    onSubmitted = { newSyncPw ->
                        _uiState.update { st -> st.copy(activeDialog = ActiveDialog.None) }
                        executeChangeSyncPassword(newSyncPw)
                    }
                )
            )
        }
    }

    private fun executeChangeSyncPassword(newSyncPassword: String) {
        val settings = _uiState.value.settings
        val urlRes = syncApiClient.resolveServerBaseUrl(settings)
        if (!urlRes.valid) {
            emitSnackbar(urlRes.error)
            return
        }
        val authMode = if (settings.providerMode == SyncProviderMode.SELF_HOSTED &&
            settings.authMode == SyncAuthMode.API_KEY
        ) SyncAuthMode.API_KEY else SyncAuthMode.WEB_OAUTH
        val clientId = syncApiClient.resolveClientId(settings)

        viewModelScope.launch {
            _uiState.update { it.copy(isSyncBusy = true) }

            // Pull & merge latest cloud state first if old password cached
            if (syncCredentials.hasSyncPassword()) {
                val credPre = syncCredentials.copy()
                val (preRes, preUpd) = syncApiClient.syncVault(
                    serverBaseUrl = urlRes.normalizedUrl,
                    authMode = authMode,
                    inOutCred = credPre,
                    clientId = clientId,
                    deviceId = settings.syncDeviceId,
                    options = SyncVaultOptions(
                        localDeviceLockMode = settings.localSyncLockMode(),
                        knownRevision = settings.syncLastRevision,
                        localLockSetAt = settings.localLockSetAt,
                        lastHandledResetAt = settings.lastHandledResetAt
                    ),
                    localAccounts = _uiState.value.accounts,
                    localTombstones = tombstones.toList()
                )
                if (preUpd) {
                    syncCredentials.setAccessToken(String(credPre.accessToken))
                    syncCredentials.setRefreshToken(String(credPre.refreshToken))
                    syncCredentials.tokenExpiresAt = credPre.tokenExpiresAt
                    if (credPre.hasVaultKey()) {
                        syncCredentials.setVaultKey(String(credPre.vaultKey))
                    }
                }
                credPre.clearSecure()
                if (preRes.status == SyncStatus.AUTH_FAILED) {
                    _uiState.update { it.copy(isSyncBusy = false) }
                    handleSyncAuthFailed(fromLockScreen = false, message = preRes.errorMessage)
                    return@launch
                }
                if (preRes.status == SyncStatus.OK) {
                    if (preRes.localChanged) {
                        tombstones = preRes.mergedTombstones.toMutableList()
                        persistVault(preRes.mergedAccounts)
                    }
                    updateSettings {
                        it.copy(
                            syncLastRevision = preRes.newRevision,
                            lastHandledResetAt = maxOf(it.lastHandledResetAt, preRes.lockResetAt)
                        )
                    }
                    if (preRes.lockResetTriggered) {
                        _uiState.update { it.copy(isSyncBusy = false) }
                        applyGlobalLockReset(preRes.lockResetAt, newVaultKey = null, showToast = true)
                        return@launch
                    }
                } else {
                    _uiState.update { it.copy(isSyncBusy = false) }
                    emitSnackbar(preRes.errorMessage.ifBlank { "Oppos，出错了" })
                    return@launch
                }
            }

            val oldPw = syncCredentials.syncPassword.copyOf()
            syncCredentials.setSyncPassword(newSyncPassword)
            val credPush = syncCredentials.copy()
            val curSettings = _uiState.value.settings

            val (pushRes, pushUpd) = syncApiClient.pushEncryptedVault(
                serverBaseUrl = urlRes.normalizedUrl,
                authMode = authMode,
                inOutCred = credPush,
                clientId = clientId,
                deviceId = curSettings.syncDeviceId,
                localDeviceLockMode = curSettings.localSyncLockMode(),
                targetLockMode = SyncLockMode.SYNC_PASSWORD,
                baseRevision = curSettings.syncLastRevision,
                accounts = _uiState.value.accounts,
                tombstones = tombstones.toList()
            )
            if (pushUpd) {
                syncCredentials.setAccessToken(String(credPush.accessToken))
                syncCredentials.setRefreshToken(String(credPush.refreshToken))
                syncCredentials.tokenExpiresAt = credPush.tokenExpiresAt
            }
            credPush.clearSecure()
            _uiState.update { it.copy(isSyncBusy = false) }

            when (pushRes.status) {
                SyncStatus.OK -> {
                    oldPw.fill('\u0000')
                    updateSettings {
                        it.copy(
                            syncLastRevision = pushRes.newRevision,
                            syncLastTime = nowUnixSeconds(),
                            syncRemoteLockMode = SyncLockMode.SYNC_PASSWORD.rank,
                            syncRemoteLockRequired = true
                        )
                    }
                    vaultStorage.saveSyncCredentials(syncCredentials)
                    _uiState.update { it.copy(hasCachedSyncPassword = true) }
                    emitSnackbar("密码已更新")
                }
                SyncStatus.AUTH_FAILED -> {
                    syncCredentials.setSyncPassword(oldPw)
                    oldPw.fill('\u0000')
                    handleSyncAuthFailed(fromLockScreen = false, message = pushRes.errorMessage)
                }
                SyncStatus.CONFLICT -> {
                    syncCredentials.setSyncPassword(oldPw)
                    oldPw.fill('\u0000')
                    orchestrateSync(
                        remoteHasVaultHint = true,
                        remoteLockModeHint = SyncLockMode.NONE,
                        silent = false,
                        skipPreflightCheck = true
                    )
                }
                else -> {
                    // Roll back cached sync password so subsequent sync still decrypts cloud cleanly
                    syncCredentials.setSyncPassword(oldPw)
                    oldPw.fill('\u0000')
                    emitSnackbar(pushRes.errorMessage.ifBlank { "修改密码失败" })
                }
            }
        }
    }

    fun disconnectCloudSync() {
        recordUserActivity()
        val settings = _uiState.value.settings
        val urlRes = syncApiClient.resolveServerBaseUrl(settings)
        val authMode = authModeFor(settings)
        val credCopy = syncCredentials.copy()
        val deviceId = settings.syncDeviceId

        syncCredentials.clearSecure()
        vaultStorage.clearSyncCredentials()
        pendingOAuthSession = null

        updateSettings {
            it.copy(
                syncEnabled = false,
                syncAccountEmail = "",
                syncAccountUserId = 0L,
                syncLastRevision = 0L,
                syncLastTime = 0L,
                syncRemoteLockMode = SyncLockMode.NONE.rank,
                syncRemoteLockRequired = false,
                lastHandledResetAt = 0L
            )
        }
        _uiState.update {
            it.copy(
                isOAuthWaiting = false,
                hasCachedSyncPassword = false,
                syncStatusBanner = null
            )
        }

        if (urlRes.valid && credCopy.hasAuthMaterial()) {
            viewModelScope.launch {
                syncApiClient.revokeSession(urlRes.normalizedUrl, authMode, credCopy, deviceId)
                credCopy.clearSecure()
            }
        } else {
            credCopy.clearSecure()
        }

        emitSnackbar("已退出")
    }

    // -------------------------------------------------------------------------
    // Global Lock Reset (`/forget`) & Revoked Session Recovery
    // -------------------------------------------------------------------------

    fun openForgetSyncResetPage() {
        recordUserActivity()
        val urlRes = syncApiClient.buildForgetResetUrl(_uiState.value.settings, focus = "sync")
        if (!urlRes.valid) {
            emitSnackbar(urlRes.error)
            return
        }
        pendingForgetResetCheck = true
        markExternalFlowStarted()
        _events.tryEmit(UiEvent.OpenExternalUrl(urlRes.normalizedUrl))
    }

    private fun checkRemoteLockResetIfConnected() {
        val state = _uiState.value
        val settings = state.settings
        if (!settings.syncEnabled) return
        val urlRes = syncApiClient.resolveServerBaseUrl(settings)
        if (!urlRes.valid) return
        val authMode = authModeFor(settings)
        val clientId = syncApiClient.resolveClientId(settings)
        val lockedAtStart = state.isLocked

        lockResetCheckJob?.cancel()
        lockResetCheckJob = viewModelScope.launch {
            val diskCred = if (lockedAtStart) {
                withContext(Dispatchers.IO) { vaultStorage.loadSyncCredentials() }
            } else {
                syncCredentials.copy()
            }
            if (!diskCred.hasAuthMaterial()) {
                diskCred.clearSecure()
                if (lockedAtStart) {
                    _uiState.update {
                        it.copy(
                            lockCanReloginSync = (authMode == SyncAuthMode.WEB_OAUTH),
                            lockError = if (authMode == SyncAuthMode.WEB_OAUTH) {
                                "云同步授权已失效，若已在网页重置安全设置，请重新登录云同步"
                            } else it.lockError
                        )
                    }
                }
                return@launch
            }

            val (info, credUpdated) = syncApiClient.verifyConnection(
                serverBaseUrl = urlRes.normalizedUrl,
                authMode = authMode,
                inOutCred = diskCred,
                clientId = clientId,
                deviceId = settings.syncDeviceId,
                requestVaultKey = false
            )

            if (credUpdated && !lockedAtStart) {
                syncCredentials.setAccessToken(String(diskCred.accessToken))
                syncCredentials.setRefreshToken(String(diskCred.refreshToken))
                syncCredentials.tokenExpiresAt = diskCred.tokenExpiresAt
                if (diskCred.hasVaultKey()) syncCredentials.setVaultKey(String(diskCred.vaultKey))
                vaultStorage.saveSyncCredentials(syncCredentials)
            } else if (credUpdated && lockedAtStart && info.status == SyncStatus.OK) {
                withContext(Dispatchers.IO) { vaultStorage.saveSyncCredentials(diskCred) }
            }

            if (info.status == SyncStatus.AUTH_FAILED) {
                diskCred.clearSecure()
                handleSyncAuthFailed(fromLockScreen = lockedAtStart, message = info.errorMessage)
                return@launch
            }

            if (info.status == SyncStatus.OK) {
                val curSettings = _uiState.value.settings
                val resetUnack = SyncLockResetPolicy.isUnacknowledgedReset(
                    remoteLockMode = info.lockMode,
                    remoteLockResetAt = info.lockResetAt,
                    lastHandledResetAt = curSettings.lastHandledResetAt,
                    localLockSetAt = curSettings.localLockSetAt
                )
                if (resetUnack && curSettings.localSyncLockMode() != SyncLockMode.NONE) {
                    applyGlobalLockReset(
                        resetAt = info.lockResetAt,
                        newVaultKey = info.vaultKey,
                        showToast = true,
                        diskCredsIfLocked = if (lockedAtStart) diskCred else null
                    )
                    if (!lockedAtStart) diskCred.clearSecure()
                    orchestrateSync(
                        remoteHasVaultHint = info.hasVault,
                        remoteLockModeHint = SyncLockMode.NONE,
                        silent = !lockedAtStart,
                        allowDowngrade = true,
                        skipPreflightCheck = true
                    )
                    return@launch
                } else if (info.lockMode == SyncLockMode.NONE && info.lockResetAt > curSettings.lastHandledResetAt) {
                    updateSettings { it.copy(lastHandledResetAt = maxOf(it.lastHandledResetAt, info.lockResetAt)) }
                }
            }
            diskCred.clearSecure()
        }
    }

    private fun verifyRemoteLockResetBeforePrompt(
        allowDowngrade: Boolean,
        overrideDecrypt: CharArray,
        overrideEncrypt: CharArray,
        forcePush: Boolean,
        errorBanner: String?
    ) {
        val settings = _uiState.value.settings
        val urlRes = syncApiClient.resolveServerBaseUrl(settings)
        if (!urlRes.valid) {
            overrideDecrypt.fill('\u0000')
            overrideEncrypt.fill('\u0000')
            emitSnackbar(urlRes.error)
            return
        }
        val authMode = authModeFor(settings)
        val clientId = syncApiClient.resolveClientId(settings)
        val credCopy = syncCredentials.copy()

        viewModelScope.launch {
            _uiState.update { it.copy(isSyncBusy = true) }
            val (info, credUpdated) = syncApiClient.verifyConnection(
                serverBaseUrl = urlRes.normalizedUrl,
                authMode = authMode,
                inOutCred = credCopy,
                clientId = clientId,
                deviceId = settings.syncDeviceId,
                requestVaultKey = false
            )
            _uiState.update { it.copy(isSyncBusy = false) }

            if (credUpdated) {
                syncCredentials.setAccessToken(String(credCopy.accessToken))
                syncCredentials.setRefreshToken(String(credCopy.refreshToken))
                syncCredentials.tokenExpiresAt = credCopy.tokenExpiresAt
                if (credCopy.hasVaultKey()) syncCredentials.setVaultKey(String(credCopy.vaultKey))
                vaultStorage.saveSyncCredentials(syncCredentials)
            }
            credCopy.clearSecure()

            when (info.status) {
                SyncStatus.OK -> {
                    val cur = _uiState.value.settings
                    val resetUnack = SyncLockResetPolicy.isUnacknowledgedReset(
                        remoteLockMode = info.lockMode,
                        remoteLockResetAt = info.lockResetAt,
                        lastHandledResetAt = cur.lastHandledResetAt,
                        localLockSetAt = cur.localLockSetAt
                    )
                    if (resetUnack && cur.localSyncLockMode() != SyncLockMode.NONE) {
                        overrideDecrypt.fill('\u0000')
                        overrideEncrypt.fill('\u0000')
                        applyGlobalLockReset(info.lockResetAt, info.vaultKey, showToast = true)
                        orchestrateSync(
                            remoteHasVaultHint = info.hasVault,
                            remoteLockModeHint = SyncLockMode.NONE,
                            silent = false,
                            allowDowngrade = true,
                            forcePush = forcePush,
                            skipPreflightCheck = true
                        )
                    } else {
                        updateSettings {
                            it.copy(
                                syncRemoteLockMode = info.lockMode.rank,
                                syncRemoteLockRequired = info.lockRequired,
                                lastHandledResetAt = if (info.lockMode == SyncLockMode.NONE) {
                                    maxOf(it.lastHandledResetAt, info.lockResetAt)
                                } else it.lastHandledResetAt
                            )
                        }
                        orchestrateSync(
                            remoteHasVaultHint = info.hasVault,
                            remoteLockModeHint = info.lockMode,
                            silent = false,
                            allowDowngrade = allowDowngrade,
                            overrideDecrypt = overrideDecrypt,
                            overrideEncrypt = overrideEncrypt,
                            forcePush = forcePush,
                            errorBanner = errorBanner,
                            skipPreflightCheck = true
                        )
                    }
                }
                SyncStatus.AUTH_FAILED -> {
                    overrideDecrypt.fill('\u0000')
                    overrideEncrypt.fill('\u0000')
                    handleSyncAuthFailed(fromLockScreen = false, message = info.errorMessage)
                }
                else -> {
                    overrideDecrypt.fill('\u0000')
                    overrideEncrypt.fill('\u0000')
                    emitSnackbar(info.errorMessage.ifBlank { "云同步失败" })
                }
            }
        }
    }

    private fun applyGlobalLockReset(
        resetAt: Long,
        newVaultKey: String?,
        showToast: Boolean,
        diskCredsIfLocked: SyncCredentials? = null
    ) {
        idleCheckJob?.cancel()
        val wasLocked = _uiState.value.isLocked
        val targetCreds = diskCredsIfLocked ?: syncCredentials
        targetCreds.clearSyncPassword()
        if (!newVaultKey.isNullOrBlank()) {
            targetCreds.setVaultKey(newVaultKey)
        }
        vaultStorage.saveSyncCredentials(targetCreds)

        updateSettings {
            it.copy(
                lockEnabled = false,
                useBiometrics = false,
                passwordSaltHex = "",
                passwordHashHex = "",
                localLockSetAt = 0L,
                syncRemoteLockMode = SyncLockMode.NONE.rank,
                syncRemoteLockRequired = false,
                lastHandledResetAt = maxOf(it.lastHandledResetAt, resetAt)
            )
        }

        _uiState.update { state ->
            val dismissPrompt = state.activeDialog is ActiveDialog.VerifyIdentity ||
                state.activeDialog is ActiveDialog.SyncPasswordPrompt
            state.copy(
                hasCachedSyncPassword = false,
                lockError = null,
                lockCanReloginSync = false,
                activeDialog = if (dismissPrompt) ActiveDialog.None else state.activeDialog
            )
        }

        if (wasLocked) {
            completeUnlock(skipAutoSync = true)
        } else {
            // Ensure in-memory syncCredentials also drops syncPassword and carries the new vault_key
            syncCredentials.clearSyncPassword()
            if (!newVaultKey.isNullOrBlank()) {
                syncCredentials.setVaultKey(newVaultKey)
            }
        }

        if (showToast) {
            emitSnackbar("已在其他端重置安全设置，全平台应用锁已关闭")
        }
    }

    private fun handleSyncAuthFailed(fromLockScreen: Boolean, message: String) {
        val settings = _uiState.value.settings
        val authMode = authModeFor(settings)
        if (fromLockScreen) {
            val diskCred = vaultStorage.loadSyncCredentials()
            diskCred.clearSecure()
            vaultStorage.clearSyncCredentials()
            _uiState.update {
                it.copy(
                    lockCanReloginSync = (authMode == SyncAuthMode.WEB_OAUTH),
                    lockError = if (authMode == SyncAuthMode.WEB_OAUTH) {
                        "云同步授权已失效，若已在网页重置安全设置，请重新登录云同步"
                    } else {
                        "API Key 已失效，请在网页重置后重新连接"
                    }
                )
            }
            return
        }

        syncCredentials.clearSecure()
        vaultStorage.clearSyncCredentials()
        updateSettings { it.copy(syncEnabled = false) }
        _uiState.update { state ->
            val dismissSyncPrompt = state.activeDialog is ActiveDialog.SyncPasswordPrompt
            state.copy(
                hasCachedSyncPassword = false,
                syncStatusBanner = null,
                activeDialog = if (dismissSyncPrompt) ActiveDialog.None else state.activeDialog
            )
        }
        val msg = message.ifBlank { "登录凭证已失效，请重新登录云同步" }
        if (authMode == SyncAuthMode.WEB_OAUTH) {
            emitSnackbar(msg, actionLabel = "重新登录", onAction = ::startWebOAuthLogin)
        } else {
            emitSnackbar(msg, actionLabel = "去设置", onAction = { selectTab(NavTab.SYNC) })
        }
    }

    private fun isDifferentSyncAccount(
        prev: AppSettings,
        newNormalizedUrl: String,
        info: SyncAccountInfo
    ): Boolean {
        val prevHasIdentity = prev.syncAccountEmail.isNotBlank() ||
            prev.syncAccountUserId > 0L ||
            prev.syncServerUrl.isNotBlank()
        if (prevHasIdentity) {
            val prevUrl = syncApiClient.resolveServerBaseUrl(prev).normalizedUrl
            if (prevUrl.isNotBlank() && !prevUrl.equals(newNormalizedUrl, ignoreCase = true)) {
                return true
            }
        }
        if (prev.syncAccountUserId > 0L && info.userId > 0L && prev.syncAccountUserId != info.userId) {
            return true
        }
        if (prev.syncAccountEmail.isNotBlank() &&
            info.email.isNotBlank() &&
            !prev.syncAccountEmail.equals(info.email, ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    private fun authModeFor(settings: AppSettings): SyncAuthMode =
        if (settings.providerMode == SyncProviderMode.SELF_HOSTED &&
            settings.authMode == SyncAuthMode.API_KEY
        ) SyncAuthMode.API_KEY else SyncAuthMode.WEB_OAUTH

    private fun nowUnixSeconds(): Long = System.currentTimeMillis() / 1000L

    // -------------------------------------------------------------------------
    // In-App Update Check, Verified Download & APK Installation
    // -------------------------------------------------------------------------

    fun setAutoCheckUpdates(enabled: Boolean) {
        recordUserActivity()
        updateSettings { it.copy(autoCheckUpdates = enabled) }
    }

    fun triggerAutoUpdateCheckIfEligible() {
        val state = _uiState.value
        val settings = state.settings
        if (state.isLocked || !settings.autoCheckUpdates || autoUpdateCheckedThisSession) return
        val nowSec = System.currentTimeMillis() / 1000L
        if (nowSec - settings.lastUpdateCheckTime < 24L * 3600L) return

        autoUpdateCheckedThisSession = true
        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch {
            val result = updateRepository.checkLatestRelease(BuildConfig.VERSION_NAME)
            val checkedAt = System.currentTimeMillis() / 1000L
            when (result) {
                is UpdateCheckResult.Available -> {
                    updateSettings { it.copy(lastUpdateCheckTime = checkedAt) }
                    val release = result.release
                    if (release.versionName == _uiState.value.settings.ignoredUpdateVersion) {
                        return@launch
                    }
                    val dlState = resolveInitialDownloadState(release)
                    _uiState.update {
                        it.copy(
                            availableUpdate = release,
                            updateDownloadState = dlState,
                            updateStatusNote = null
                        )
                    }
                    emitSnackbar(
                        message = "发现新版本 v${release.versionName}",
                        actionLabel = "查看",
                        onAction = ::openUpdateDialog
                    )
                }
                is UpdateCheckResult.UpToDate -> {
                    updateSettings { it.copy(lastUpdateCheckTime = checkedAt) }
                    _uiState.update {
                        it.copy(
                            availableUpdate = null,
                            updateDownloadState = UpdateDownloadState.Idle
                        )
                    }
                }
                is UpdateCheckResult.Error -> Unit
            }
        }
    }

    fun checkForUpdatesManually() {
        recordUserActivity()
        if (_uiState.value.isCheckingUpdate) return
        _uiState.update { it.copy(isCheckingUpdate = true, updateStatusNote = null) }

        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch {
            val result = updateRepository.checkLatestRelease(BuildConfig.VERSION_NAME)
            val checkedAt = System.currentTimeMillis() / 1000L
            when (result) {
                is UpdateCheckResult.Available -> {
                    val release = result.release
                    updateSettings {
                        it.copy(
                            lastUpdateCheckTime = checkedAt,
                            ignoredUpdateVersion = if (it.ignoredUpdateVersion == release.versionName) "" else it.ignoredUpdateVersion
                        )
                    }
                    val existingState = _uiState.value.updateDownloadState
                    val sameActiveDownload = _uiState.value.availableUpdate?.versionName == release.versionName &&
                        (existingState is UpdateDownloadState.Downloading || existingState is UpdateDownloadState.Verifying)
                    val nextDlState = if (sameActiveDownload) {
                        existingState
                    } else {
                        resolveInitialDownloadState(release)
                    }
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            availableUpdate = release,
                            updateDownloadState = nextDlState,
                            updateStatusNote = null,
                            activeDialog = ActiveDialog.UpdateAvailable
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    updateSettings { it.copy(lastUpdateCheckTime = checkedAt) }
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            availableUpdate = null,
                            updateDownloadState = UpdateDownloadState.Idle,
                            updateStatusNote = "已是最新版本"
                        )
                    }
                    emitSnackbar("已是最新版本 (v${BuildConfig.VERSION_NAME})")
                }
                is UpdateCheckResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            updateStatusNote = result.message
                        )
                    }
                    emitSnackbar(result.message)
                }
            }
        }
    }

    fun openUpdateDialog() {
        recordUserActivity()
        val release = _uiState.value.availableUpdate ?: return
        val dlState = _uiState.value.updateDownloadState
        val refreshedState = if (dlState is UpdateDownloadState.ReadyToInstall && File(dlState.apkFilePath).isFile) {
            dlState.copy(requiresUnknownSourcesPermission = !canInstallPackages())
        } else if (dlState is UpdateDownloadState.ReadyToInstall) {
            UpdateDownloadState.Idle
        } else {
            dlState
        }
        _uiState.update {
            it.copy(
                availableUpdate = release,
                updateDownloadState = refreshedState,
                activeDialog = ActiveDialog.UpdateAvailable
            )
        }
    }

    fun startUpdateDownloadOrInstall() {
        recordUserActivity()
        val release = _uiState.value.availableUpdate ?: return
        val currentDl = _uiState.value.updateDownloadState

        if (currentDl is UpdateDownloadState.ReadyToInstall && File(currentDl.apkFilePath).isFile) {
            if (canInstallPackages()) {
                _uiState.update {
                    it.copy(
                        updateDownloadState = currentDl.copy(requiresUnknownSourcesPermission = false)
                    )
                }
                markExternalFlowStarted()
                _events.tryEmit(UiEvent.LaunchApkInstaller(currentDl.apkFilePath, release.htmlUrl))
            } else {
                _uiState.update {
                    it.copy(
                        updateDownloadState = currentDl.copy(requiresUnknownSourcesPermission = true)
                    )
                }
            }
            return
        }

        if (updateDownloadJob?.isActive == true) return
        updateDownloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(updateDownloadState = UpdateDownloadState.Downloading(0L, release.apkSizeBytes))
            }
            try {
                val res = updateRepository.downloadAndVerifyApk(
                    release = release,
                    onProgress = { downloaded, total ->
                        _uiState.update { state ->
                            if (state.updateDownloadState is UpdateDownloadState.Downloading) {
                                state.copy(updateDownloadState = UpdateDownloadState.Downloading(downloaded, total))
                            } else state
                        }
                    },
                    onVerifying = {
                        _uiState.update { state ->
                            state.copy(updateDownloadState = UpdateDownloadState.Verifying)
                        }
                    }
                )
                res.fold(
                    onSuccess = { apkFile ->
                        val canInstall = canInstallPackages()
                        _uiState.update {
                            it.copy(
                                updateDownloadState = UpdateDownloadState.ReadyToInstall(
                                    apkFilePath = apkFile.absolutePath,
                                    requiresUnknownSourcesPermission = !canInstall
                                )
                            )
                        }
                        if (canInstall) {
                            markExternalFlowStarted()
                            _events.tryEmit(UiEvent.LaunchApkInstaller(apkFile.absolutePath, release.htmlUrl))
                        }
                    },
                    onFailure = { err ->
                        _uiState.update {
                            it.copy(
                                updateDownloadState = UpdateDownloadState.Error(
                                    err.message?.takeIf { m -> m.isNotBlank() } ?: "下载失败"
                                )
                            )
                        }
                    }
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _uiState.update { it.copy(updateDownloadState = UpdateDownloadState.Idle) }
    }

    fun openUnknownSourcesSettings() {
        recordUserActivity()
        waitingForInstallPermission = true
        markExternalFlowStarted()
        _events.tryEmit(UiEvent.LaunchUnknownSourcesSettings)
    }

    fun onUnknownSourcesPermissionReturned() {
        waitingForInstallPermission = false
        val release = _uiState.value.availableUpdate ?: return
        val dlState = _uiState.value.updateDownloadState as? UpdateDownloadState.ReadyToInstall ?: return
        val apkFile = File(dlState.apkFilePath)
        if (!apkFile.isFile) {
            _uiState.update { it.copy(updateDownloadState = UpdateDownloadState.Idle) }
            return
        }
        val canInstall = canInstallPackages()
        _uiState.update {
            it.copy(updateDownloadState = dlState.copy(requiresUnknownSourcesPermission = !canInstall))
        }
        if (canInstall) {
            markExternalFlowStarted()
            _events.tryEmit(UiEvent.LaunchApkInstaller(apkFile.absolutePath, release.htmlUrl))
        }
    }

    fun downloadUpdateInBrowser() {
        recordUserActivity()
        val url = _uiState.value.availableUpdate?.htmlUrl ?: UpdateRepository.RELEASES_PAGE_URL
        markExternalFlowStarted()
        _events.tryEmit(UiEvent.OpenExternalUrl(url))
    }

    fun ignoreCurrentUpdate() {
        recordUserActivity()
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        val release = _uiState.value.availableUpdate
        if (release != null) {
            updateSettings { it.copy(ignoredUpdateVersion = release.versionName) }
        }
        updateRepository.cleanupUpdatesDir()
        _uiState.update {
            it.copy(
                availableUpdate = null,
                updateDownloadState = UpdateDownloadState.Idle,
                activeDialog = ActiveDialog.None
            )
        }
    }

    private suspend fun resolveInitialDownloadState(release: AppUpdateRelease): UpdateDownloadState {
        val cached = updateRepository.getVerifiedCachedApkIfPresent(release)
        return if (cached != null) {
            UpdateDownloadState.ReadyToInstall(
                apkFilePath = cached.absolutePath,
                requiresUnknownSourcesPermission = !canInstallPackages()
            )
        } else {
            UpdateDownloadState.Idle
        }
    }

    private fun canInstallPackages(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    private fun emitSnackbar(
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        _events.tryEmit(UiEvent.ShowSnackbar(message, actionLabel, onAction))
    }
}
