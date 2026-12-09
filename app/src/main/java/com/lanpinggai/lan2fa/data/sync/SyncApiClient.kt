package com.lanpinggai.lan2fa.data.sync

import android.net.Uri
import com.lanpinggai.lan2fa.BuildConfig
import com.lanpinggai.lan2fa.core.crypto.LanpCrypto
import com.lanpinggai.lan2fa.core.crypto.PkceUtils
import com.lanpinggai.lan2fa.core.otp.OtpUriParser
import com.lanpinggai.lan2fa.domain.model.AppSettings
import com.lanpinggai.lan2fa.domain.model.DeletedAccountTombstone
import com.lanpinggai.lan2fa.domain.model.OAuthPendingSession
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.ServerHealthInfo
import com.lanpinggai.lan2fa.domain.model.SyncAccountInfo
import com.lanpinggai.lan2fa.domain.model.SyncAuthMode
import com.lanpinggai.lan2fa.domain.model.SyncCredentials
import com.lanpinggai.lan2fa.domain.model.SyncLockMode
import com.lanpinggai.lan2fa.domain.model.SyncLockResetPolicy
import com.lanpinggai.lan2fa.domain.model.SyncProviderMode
import com.lanpinggai.lan2fa.domain.model.SyncStatus
import com.lanpinggai.lan2fa.domain.model.SyncVaultOptions
import com.lanpinggai.lan2fa.domain.model.SyncVaultResult
import com.lanpinggai.lan2fa.domain.sync.VaultMerger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Base64
import javax.net.ssl.SSLException

/**
 * Full REST & OAuth 2.0 PKCE Cloud Sync API Client.
 * Strictly enforces HTTPS (TLS 1.2 / 1.3) in Release; Debug permits local 127.0.0.1 / 10.0.2.2 only.
 * 100% protocol-compatible with Lan2FA PHP + MySQL backend and Windows WinUI 3 client.
 */
class SyncApiClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val allowDebugLocalhostHttp: Boolean = BuildConfig.DEBUG
) {
    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
        private val DEBUG_LOCAL_HOSTS = setOf("127.0.0.1", "localhost", "10.0.2.2", "::1")
    }

    data class UrlValidationResult(
        val valid: Boolean,
        val normalizedUrl: String = "",
        val error: String = ""
    )

    data class OAuthExchangeResult(
        val status: SyncStatus,
        val credentials: SyncCredentials = SyncCredentials(),
        val accountInfo: SyncAccountInfo = SyncAccountInfo(),
        val errorMessage: String = ""
    )

    fun normalizeAndValidateServerUrl(rawUrl: String): UrlValidationResult {
        var trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult(false, error = "请输入自部署服务器地址")
        }
        val lower = trimmed.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            trimmed = "https://$trimmed"
        }
        trimmed = trimmed.trimEnd('/')

        val parsed = trimmed.toHttpUrlOrNull()
            ?: return UrlValidationResult(false, error = "服务器 URL 格式无效")

        val isHttps = parsed.isHttps
        val isAllowedDebugHttp = allowDebugLocalhostHttp &&
            parsed.scheme.equals("http", ignoreCase = true) &&
            DEBUG_LOCAL_HOSTS.contains(parsed.host.lowercase())

        if (!isHttps && !isAllowedDebugHttp) {
            return UrlValidationResult(false, error = "云同步服务器必须使用HTTPS")
        }

        return UrlValidationResult(true, normalizedUrl = trimmed)
    }

    fun resolveServerBaseUrl(settings: AppSettings): UrlValidationResult {
        return if (settings.providerMode == SyncProviderMode.OFFICIAL) {
            if (!SyncConfig.isOfficialConfigured()) {
                UrlValidationResult(false, error = "官方云服务地址未配置")
            } else {
                normalizeAndValidateServerUrl(SyncConfig.OFFICIAL_SERVER_BASE_URL)
            }
        } else {
            normalizeAndValidateServerUrl(settings.syncServerUrl)
        }
    }

    fun resolveClientId(settings: AppSettings): String {
        return if (settings.providerMode == SyncProviderMode.OFFICIAL) {
            SyncConfig.OFFICIAL_OAUTH_CLIENT_ID
        } else {
            settings.syncOAuthClientId.trim().ifBlank { SyncConfig.DEFAULT_SELF_HOSTED_CLIENT_ID }
        }
    }

    fun buildForgetResetUrl(settings: AppSettings, focus: String = "sync"): UrlValidationResult {
        val base = resolveServerBaseUrl(settings)
        if (!base.valid) return base
        val safeFocus = if (focus == "account") "account" else "sync"
        return UrlValidationResult(
            valid = true,
            normalizedUrl = "${base.normalizedUrl}${SyncConfig.FORGET_PATH}?focus=$safeFocus"
        )
    }

    /**
     * Prepares an OAuth 2.0 + PKCE (S256) session for Chrome Custom Tabs launch.
     */
    fun createOAuthSession(
        serverBaseUrl: String,
        clientId: String,
        deviceId: String,
        providerMode: SyncProviderMode
    ): Pair<String, OAuthPendingSession>? {
        val urlCheck = normalizeAndValidateServerUrl(serverBaseUrl)
        if (!urlCheck.valid) return null

        val codeVerifier = PkceUtils.generateRandomBase64Url(32)
        val codeChallenge = PkceUtils.computePkceChallengeS256(codeVerifier)
        val state = PkceUtils.generateRandomBase64Url(16)
        val cid = clientId.ifBlank { SyncConfig.OFFICIAL_OAUTH_CLIENT_ID }

        val authUrl = buildString {
            append(urlCheck.normalizedUrl)
            append(SyncConfig.OAUTH_AUTHORIZE_PATH)
            append("?response_type=code")
            append("&client_id=").append(OtpUriParser.urlEncode(cid))
            append("&redirect_uri=").append(OtpUriParser.urlEncode(SyncConfig.OAUTH_REDIRECT_URI))
            append("&code_challenge=").append(OtpUriParser.urlEncode(codeChallenge))
            append("&code_challenge_method=S256")
            append("&state=").append(OtpUriParser.urlEncode(state))
            append("&scope=").append(OtpUriParser.urlEncode(SyncConfig.OAUTH_SCOPE))
            append("&device_id=").append(OtpUriParser.urlEncode(deviceId))
            append("&device_name=").append(OtpUriParser.urlEncode(SyncConfig.DEVICE_NAME))
        }

        val session = OAuthPendingSession(
            serverBaseUrl = urlCheck.normalizedUrl,
            clientId = cid,
            codeVerifier = codeVerifier,
            state = state,
            redirectUri = SyncConfig.OAUTH_REDIRECT_URI,
            providerMode = providerMode
        )
        return authUrl to session
    }

    suspend fun checkHealth(serverBaseUrl: String): Result<ServerHealthInfo> = withContext(Dispatchers.IO) {
        val urlCheck = normalizeAndValidateServerUrl(serverBaseUrl)
        if (!urlCheck.valid) return@withContext Result.failure(IllegalArgumentException(urlCheck.error))

        val resp = sendHttpJson(
            method = "GET",
            fullUrl = "${urlCheck.normalizedUrl}${SyncConfig.API_HEALTH_PATH}",
            jsonBody = null,
            authHeaderName = null,
            authHeaderValue = null,
            deviceId = ""
        )
        if (!resp.transportOk) return@withContext Result.failure(IOException(resp.error))
        if (resp.statusCode !in 200..299) {
            return@withContext Result.failure(IOException("健康检查失败 (HTTP ${resp.statusCode})"))
        }
        val obj = parseJsonObject(resp.body)
            ?: return@withContext Result.failure(IOException("服务端健康检查返回格式异常"))

        Result.success(
            ServerHealthInfo(
                ok = obj.getBool("ok", false),
                version = obj.getStr("version"),
                oauthEnabled = obj.getBool("oauth_enabled", true),
                apiKeyEnabled = obj.getBool("api_key_enabled", true),
                officialName = obj.getStr("official_name", "Lan2FA Cloud")
            )
        )
    }

    /**
     * Validates Deep Link callback (`lan2fa://oauth/callback?code=...&state=...`) and exchanges code + PKCE verifier.
     */
    suspend fun exchangeOAuthCallback(
        pending: OAuthPendingSession,
        callbackUri: Uri,
        deviceId: String
    ): OAuthExchangeResult = withContext(Dispatchers.IO) {
        val gotState = callbackUri.getQueryParameter("state").orEmpty()
        if (!PkceUtils.constantTimeEquals(gotState, pending.state)) {
            return@withContext OAuthExchangeResult(
                status = SyncStatus.AUTH_FAILED,
                errorMessage = "OAuth 安全状态校验失败，请重新登录"
            )
        }

        val oauthError = callbackUri.getQueryParameter("error")
        if (!oauthError.isNullOrBlank()) {
            val desc = callbackUri.getQueryParameter("error_description").orEmpty().ifBlank { oauthError }
            return@withContext OAuthExchangeResult(
                status = SyncStatus.CANCELLED,
                errorMessage = "网页授权未完成：$desc"
            )
        }

        val code = callbackUri.getQueryParameter("code").orEmpty()
        if (code.isBlank()) {
            return@withContext OAuthExchangeResult(
                status = SyncStatus.AUTH_FAILED,
                errorMessage = "回调缺少授权码，请重试"
            )
        }

        val bodyJson = buildJsonObject {
            put("grant_type", "authorization_code")
            put("code", code)
            put("code_verifier", pending.codeVerifier)
            put("redirect_uri", pending.redirectUri)
            put("client_id", pending.clientId)
            put("device_id", deviceId)
        }.toString()

        val tokenUrl = "${pending.serverBaseUrl}${SyncConfig.OAUTH_TOKEN_PATH}"
        val resp = sendHttpJson("POST", tokenUrl, bodyJson, null, null, deviceId)
        if (!resp.transportOk) {
            return@withContext OAuthExchangeResult(SyncStatus.NETWORK_ERROR, errorMessage = resp.error)
        }

        val jr = parseJsonObject(resp.body)
        if (resp.statusCode !in 200..299) {
            val status = if (resp.statusCode == 401 || resp.statusCode == 403) {
                SyncStatus.AUTH_FAILED
            } else {
                SyncStatus.SERVER_ERROR
            }
            val msg = jr?.getStr("error_description")?.ifBlank {
                jr.getStr("message").ifBlank { jr.getStr("error") }
            }.orEmpty().ifBlank { "换取登录令牌失败 (HTTP ${resp.statusCode})" }
            return@withContext OAuthExchangeResult(status, errorMessage = msg)
        }

        val accessToken = jr?.getStr("access_token").orEmpty()
        if (accessToken.isBlank()) {
            return@withContext OAuthExchangeResult(
                status = SyncStatus.SERVER_ERROR,
                errorMessage = "服务端响应缺少 access_token"
            )
        }

        val creds = SyncCredentials().apply {
            setAccessToken(accessToken)
            setRefreshToken(jr?.getStr("refresh_token").orEmpty())
            val expiresIn = (jr?.getLong("expires_in", 3600L) ?: 3600L).coerceAtLeast(60L)
            tokenExpiresAt = (System.currentTimeMillis() / 1000L) + expiresIn
            val tkVk = jr?.getStr("vault_key").orEmpty()
            if (tkVk.isNotEmpty()) setVaultKey(tkVk)
        }

        val verifyResult = verifyConnectionInternal(
            serverBaseUrl = pending.serverBaseUrl,
            authMode = SyncAuthMode.WEB_OAUTH,
            inOutCred = creds,
            clientId = pending.clientId,
            deviceId = deviceId,
            requestVaultKey = false
        )

        var accountInfo = verifyResult.first
        if (accountInfo.status != SyncStatus.OK && jr != null) {
            val lockReq = jr.getBool("lock_required", false)
            val lockMode = SyncLockMode.fromWire(jr.getStr("lock_mode"), lockReq)
            val otherMode = SyncLockMode.fromWire(jr.getStr("other_devices_lock_mode"), false)
            val email = jr.getStr("email")
            val vk = jr.getStr("vault_key")
            if (vk.isNotEmpty()) creds.setVaultKey(vk)
            if (email.isNotEmpty()) {
                accountInfo = SyncAccountInfo(
                    status = SyncStatus.OK,
                    httpStatus = resp.statusCode,
                    userId = jr.getLong("user_id", 0L).coerceAtLeast(0L),
                    email = email,
                    displayName = jr.getStr("display_name"),
                    lockMode = lockMode,
                    otherDevicesLockMode = otherMode,
                    lockRequired = lockMode != SyncLockMode.NONE,
                    hasVault = jr.getBool("has_vault", false),
                    revision = jr.getLong("revision", 0L).coerceAtLeast(0L),
                    lockResetAt = jr.getLong("lock_reset_at", 0L).coerceAtLeast(0L),
                    vaultKey = vk
                )
            }
        }

        if (accountInfo.status != SyncStatus.OK) {
            creds.clearSecure()
        }

        OAuthExchangeResult(
            status = accountInfo.status,
            credentials = creds,
            accountInfo = accountInfo,
            errorMessage = accountInfo.errorMessage
        )
    }

    suspend fun verifyConnection(
        serverBaseUrl: String,
        authMode: SyncAuthMode,
        inOutCred: SyncCredentials,
        clientId: String,
        deviceId: String,
        requestVaultKey: Boolean = false
    ): Pair<SyncAccountInfo, Boolean> = withContext(Dispatchers.IO) {
        verifyConnectionInternal(serverBaseUrl, authMode, inOutCred, clientId, deviceId, requestVaultKey)
    }

    private fun verifyConnectionInternal(
        serverBaseUrl: String,
        authMode: SyncAuthMode,
        inOutCred: SyncCredentials,
        clientId: String,
        deviceId: String,
        requestVaultKey: Boolean
    ): Pair<SyncAccountInfo, Boolean> {
        val urlCheck = normalizeAndValidateServerUrl(serverBaseUrl)
        if (!urlCheck.valid) {
            return SyncAccountInfo(SyncStatus.INVALID_SERVER_URL, errorMessage = urlCheck.error) to false
        }

        val url = buildString {
            append(urlCheck.normalizedUrl)
            append(SyncConfig.AUTH_VERIFY_PATH)
            if (requestVaultKey) append("?request_vault_key=1")
        }

        var credUpdated = false
        val (resp, refreshed) = sendAuthorizedJson(
            method = "GET",
            fullUrl = url,
            jsonBody = null,
            serverBaseUrl = urlCheck.normalizedUrl,
            authMode = authMode,
            inOutCred = inOutCred,
            clientId = clientId,
            deviceId = deviceId
        )
        if (refreshed) credUpdated = true

        if (!resp.transportOk) {
            return SyncAccountInfo(SyncStatus.NETWORK_ERROR, errorMessage = resp.error) to credUpdated
        }

        val jr = parseJsonObject(resp.body)
        if (resp.statusCode == 401 || resp.statusCode == 403) {
            return SyncAccountInfo(
                status = SyncStatus.AUTH_FAILED,
                httpStatus = resp.statusCode,
                errorMessage = jr?.getStr("message").orEmpty().ifBlank { "身份凭证无效或已过期，请重新登录" }
            ) to credUpdated
        }
        if (resp.statusCode !in 200..299 || jr == null) {
            return SyncAccountInfo(
                status = SyncStatus.SERVER_ERROR,
                httpStatus = resp.statusCode,
                errorMessage = jr?.getStr("message").orEmpty().ifBlank { "服务器返回异常 (HTTP ${resp.statusCode})" }
            ) to credUpdated
        }

        val lockReq = jr.getBool("lock_required", false)
        val lockMode = SyncLockMode.fromWire(jr.getStr("lock_mode"), lockReq)
        val otherMode = SyncLockMode.fromWire(jr.getStr("other_devices_lock_mode"), false)
        val lockResetAt = jr.getLong("lock_reset_at", 0L).coerceAtLeast(0L)
        val vk = jr.getStr("vault_key")
        if (vk.isNotEmpty() && !PkceUtils.constantTimeEquals(vk, String(inOutCred.vaultKey))) {
            inOutCred.setVaultKey(vk)
            credUpdated = true
        }

        return SyncAccountInfo(
            status = SyncStatus.OK,
            httpStatus = resp.statusCode,
            userId = jr.getLong("user_id", 0L).coerceAtLeast(0L),
            email = jr.getStr("email"),
            displayName = jr.getStr("display_name"),
            lockMode = lockMode,
            otherDevicesLockMode = otherMode,
            lockRequired = lockMode != SyncLockMode.NONE,
            hasVault = jr.getBool("has_vault", false),
            revision = jr.getLong("revision", 0L).coerceAtLeast(0L),
            lockResetAt = lockResetAt,
            vaultKey = vk
        ) to credUpdated
    }

    /**
     * Full encrypted bidirectional sync:
     * GET /api/v1/vault -> LANP header & SHA-256 check -> decrypt -> LWW merge ->
     * 3-state lock policy resolution -> .lanp v1 encrypt -> PUT /api/v1/vault -> retry once on 409 Conflict.
     */
    suspend fun syncVault(
        serverBaseUrl: String,
        authMode: SyncAuthMode,
        inOutCred: SyncCredentials,
        clientId: String,
        deviceId: String,
        options: SyncVaultOptions,
        localAccounts: List<OtpAccount>,
        localTombstones: List<DeletedAccountTombstone>
    ): Pair<SyncVaultResult, Boolean> = withContext(Dispatchers.IO) {
        val urlCheck = normalizeAndValidateServerUrl(serverBaseUrl)
        if (!urlCheck.valid) {
            return@withContext SyncVaultResult(SyncStatus.INVALID_SERVER_URL, errorMessage = urlCheck.error) to false
        }

        val normUrl = urlCheck.normalizedUrl
        val vaultUrl = "$normUrl${SyncConfig.VAULT_PATH}"
        var credUpdated = false
        var lockResetTriggered = false
        var observedLockResetAt = 0L

        for (attempt in 0 until 3) {
            val (getResp, refreshed) = sendAuthorizedJson(
                method = "GET",
                fullUrl = vaultUrl,
                jsonBody = null,
                serverBaseUrl = normUrl,
                authMode = authMode,
                inOutCred = inOutCred,
                clientId = clientId,
                deviceId = deviceId
            )
            if (refreshed) credUpdated = true

            if (!getResp.transportOk) {
                return@withContext SyncVaultResult(SyncStatus.NETWORK_ERROR, errorMessage = getResp.error) to credUpdated
            }
            if (getResp.statusCode == 401 || getResp.statusCode == 403) {
                return@withContext SyncVaultResult(
                    SyncStatus.AUTH_FAILED,
                    errorMessage = "登录凭证已过期，请重新登录云同步"
                ) to credUpdated
            }

            var remoteAccounts: List<OtpAccount> = emptyList()
            var remoteTombstones: List<DeletedAccountTombstone> = emptyList()
            var remoteLockMode = SyncLockMode.NONE
            var otherDevicesLockMode = SyncLockMode.NONE
            var remoteRevision = 0L
            var remoteHasData = false
            var remoteLockResetAt = 0L

            if (getResp.statusCode == 200 || getResp.statusCode == 404) {
                val jr = parseJsonObject(getResp.body)
                if (jr != null) {
                    remoteRevision = jr.getLong("revision", 0L).coerceAtLeast(0L)
                    val lockReq = jr.getBool("lock_required", false)
                    remoteLockMode = SyncLockMode.fromWire(jr.getStr("lock_mode"), lockReq)
                    otherDevicesLockMode = SyncLockMode.fromWire(jr.getStr("other_devices_lock_mode"), false)
                    remoteLockResetAt = jr.getLong("lock_reset_at", 0L).coerceAtLeast(0L)

                    val remoteVk = jr.getStr("vault_key")
                    if (remoteVk.isNotEmpty() && !PkceUtils.constantTimeEquals(remoteVk, String(inOutCred.vaultKey))) {
                        inOutCred.setVaultKey(remoteVk)
                        credUpdated = true
                    }

                    if (remoteLockMode == SyncLockMode.NONE && remoteLockResetAt > 0L) {
                        observedLockResetAt = maxOf(observedLockResetAt, remoteLockResetAt)
                        if (SyncLockResetPolicy.isUnacknowledgedReset(
                                remoteLockMode = remoteLockMode,
                                remoteLockResetAt = remoteLockResetAt,
                                lastHandledResetAt = options.lastHandledResetAt,
                                localLockSetAt = options.localLockSetAt
                            )
                        ) {
                            if (options.localDeviceLockMode != SyncLockMode.NONE) {
                                lockResetTriggered = true
                            }
                            if (inOutCred.hasSyncPassword()) {
                                inOutCred.clearSyncPassword()
                                credUpdated = true
                            }
                        }
                    }

                    if (getResp.statusCode == 200) {
                        val payloadB64 = jr.getStr("payload_b64")
                        val checksum = jr.getStr("checksum_sha256").lowercase()

                        if (payloadB64.isNotEmpty()) {
                            remoteHasData = true
                            val cipherBytes = OtpUriParser.base64DecodeFlexible(payloadB64)
                            if (cipherBytes == null || !LanpCrypto.isLanpData(cipherBytes)) {
                                return@withContext SyncVaultResult(
                                    SyncStatus.CORRUPTED_PAYLOAD,
                                    errorMessage = "云端密文格式异常"
                                ) to credUpdated
                            }
                            if (checksum.isNotEmpty()) {
                                val actualSha = PkceUtils.computeSha256Hex(cipherBytes)
                                if (!PkceUtils.constantTimeEquals(actualSha, checksum)) {
                                    return@withContext SyncVaultResult(
                                        SyncStatus.CORRUPTED_PAYLOAD,
                                        errorMessage = "云端数据完整性校验失败"
                                    ) to credUpdated
                                }
                            }

                            val decryptKeyChars: CharArray
                            if (remoteLockMode == SyncLockMode.NONE) {
                                if (!inOutCred.hasVaultKey()) {
                                    val (info, upd) = verifyConnectionInternal(
                                        normUrl, authMode, inOutCred, clientId, deviceId, requestVaultKey = true
                                    )
                                    if (upd) credUpdated = true
                                    if (info.status == SyncStatus.OK && info.vaultKey.isNotEmpty()) {
                                        inOutCred.setVaultKey(info.vaultKey)
                                        credUpdated = true
                                    }
                                }
                                if (!inOutCred.hasVaultKey()) {
                                    return@withContext SyncVaultResult(
                                        SyncStatus.SERVER_ERROR,
                                        errorMessage = "服务端未提供免密加密密钥 (vault_key)"
                                    ) to credUpdated
                                }
                                decryptKeyChars = inOutCred.vaultKey.copyOf()
                            } else {
                                val chosen = if (options.overrideDecryptSecret.isNotEmpty()) {
                                    options.overrideDecryptSecret
                                } else {
                                    inOutCred.syncPassword
                                }
                                if (chosen.isEmpty()) {
                                    return@withContext SyncVaultResult(
                                        status = SyncStatus.SYNC_PASSWORD_REQUIRED,
                                        remoteLockMode = remoteLockMode,
                                        otherDevicesLockMode = otherDevicesLockMode,
                                        remoteLockRequired = true,
                                        remoteHasVault = true,
                                        errorMessage = if (remoteLockMode == SyncLockMode.APP_PASSWORD) {
                                            "请输入应用锁密码"
                                        } else {
                                            "请输入同步密码"
                                        }
                                    ) to credUpdated
                                }
                                decryptKeyChars = chosen.copyOf()
                            }

                            val plainBytes = try {
                                LanpCrypto.decryptToBytes(cipherBytes, decryptKeyChars)
                            } finally {
                                decryptKeyChars.fill('\u0000')
                            }

                            if (plainBytes == null) {
                                return@withContext SyncVaultResult(
                                    status = if (remoteLockMode == SyncLockMode.NONE) {
                                        SyncStatus.CORRUPTED_PAYLOAD
                                    } else {
                                        SyncStatus.SYNC_PASSWORD_MISMATCH
                                    },
                                    remoteLockMode = remoteLockMode,
                                    otherDevicesLockMode = otherDevicesLockMode,
                                    remoteLockRequired = remoteLockMode != SyncLockMode.NONE,
                                    remoteHasVault = true,
                                    errorMessage = when (remoteLockMode) {
                                        SyncLockMode.NONE -> "密钥错误"
                                        SyncLockMode.APP_PASSWORD -> "密码不正确"
                                        SyncLockMode.SYNC_PASSWORD -> "密码不正确"
                                    }
                                ) to credUpdated
                            }

                            val parsedBundle = try {
                                OtpUriParser.parseVaultBundleJson(String(plainBytes, Charsets.UTF_8))
                            } finally {
                                plainBytes.fill(0)
                            }

                            if (parsedBundle == null) {
                                return@withContext SyncVaultResult(
                                    SyncStatus.CORRUPTED_PAYLOAD,
                                    errorMessage = "Oppos，出错了"
                                ) to credUpdated
                            }

                            remoteAccounts = parsedBundle.accounts
                            remoteTombstones = parsedBundle.tombstones
                            if (!options.allowDowngrade && !lockResetTriggered) {
                                remoteLockMode = SyncLockMode.max(remoteLockMode, parsedBundle.lockMode)
                            }
                        }
                    }
                }
            } else {
                val jr = parseJsonObject(getResp.body)
                return@withContext SyncVaultResult(
                    SyncStatus.SERVER_ERROR,
                    errorMessage = jr?.getStr("message").orEmpty().ifBlank { "拉取数据失败 (HTTP ${getResp.statusCode})" }
                ) to credUpdated
            }

            // 2. Compute effective 3-state lock mode (never re-escalate if remote /forget reset is active)
            val effectiveLocalDeviceMode = if (lockResetTriggered) SyncLockMode.NONE else options.localDeviceLockMode
            val allowDowngradeEffective = options.allowDowngrade || lockResetTriggered
            val deviceFloor = SyncLockMode.max(effectiveLocalDeviceMode, otherDevicesLockMode)
            val effectiveLockMode = if (allowDowngradeEffective) {
                deviceFloor
            } else {
                SyncLockMode.max(deviceFloor, remoteLockMode)
            }

            val effectiveEncryptOverride = if (lockResetTriggered) CharArray(0) else options.overrideEncryptSecret

            // Special upgrade transition: remote vault is AppPassword-encrypted, while this device
            // enabled Biometric lock (SyncPassword) -> require caller to set a dedicated Sync Password.
            if (remoteHasData &&
                remoteLockMode == SyncLockMode.APP_PASSWORD &&
                effectiveLockMode == SyncLockMode.SYNC_PASSWORD &&
                effectiveEncryptOverride.isEmpty()
            ) {
                return@withContext SyncVaultResult(
                    status = SyncStatus.SYNC_UPGRADE_PASSWORD_REQUIRED,
                    remoteLockMode = effectiveLockMode,
                    otherDevicesLockMode = otherDevicesLockMode,
                    remoteLockRequired = true,
                    remoteHasVault = true,
                    errorMessage = "请设置同步密码"
                ) to credUpdated
            }

            // Resolve outgoing encryption key
            val encryptKeyChars: CharArray
            if (effectiveLockMode == SyncLockMode.NONE) {
                if (effectiveEncryptOverride.isNotEmpty()) {
                    encryptKeyChars = effectiveEncryptOverride.copyOf()
                } else {
                    if (!inOutCred.hasVaultKey()) {
                        val (info, upd) = verifyConnectionInternal(
                            normUrl, authMode, inOutCred, clientId, deviceId, requestVaultKey = true
                        )
                        if (upd) credUpdated = true
                        if (info.status == SyncStatus.OK && info.vaultKey.isNotEmpty()) {
                            inOutCred.setVaultKey(info.vaultKey)
                            credUpdated = true
                        }
                    }
                    if (!inOutCred.hasVaultKey()) {
                        return@withContext SyncVaultResult(
                            SyncStatus.SERVER_ERROR,
                            errorMessage = "服务端未提供免密加密密钥 (vault_key)"
                        ) to credUpdated
                    }
                    encryptKeyChars = inOutCred.vaultKey.copyOf()
                }
            } else {
                val chosen = if (effectiveEncryptOverride.isNotEmpty()) {
                    effectiveEncryptOverride
                } else {
                    inOutCred.syncPassword
                }
                if (chosen.isEmpty()) {
                    return@withContext SyncVaultResult(
                        status = SyncStatus.SYNC_PASSWORD_REQUIRED,
                        remoteLockMode = effectiveLockMode,
                        otherDevicesLockMode = otherDevicesLockMode,
                        remoteLockRequired = true,
                        remoteHasVault = remoteHasData,
                        errorMessage = if (effectiveLockMode == SyncLockMode.APP_PASSWORD) {
                            "请验证应用锁密码"
                        } else {
                            "请设置或验证同步密码"
                        }
                    ) to credUpdated
                }
                encryptKeyChars = chosen.copyOf()
            }

            // 3. Deterministic LWW + 90-day tombstone merge
            val merged = VaultMerger.merge(
                localAccounts = localAccounts,
                localTombstones = localTombstones,
                remoteAccounts = remoteAccounts,
                remoteTombstones = remoteTombstones
            )

            val lockStateChanged = effectiveLockMode != remoteLockMode
            val needPush = options.forcePush ||
                merged.remoteDiffers ||
                lockStateChanged ||
                (!remoteHasData && (merged.mergedAccounts.isNotEmpty() || effectiveLockMode != SyncLockMode.NONE))

            val latestRev = maxOf(remoteRevision, options.knownRevision)
            if (!needPush) {
                encryptKeyChars.fill('\u0000')
                return@withContext SyncVaultResult(
                    status = SyncStatus.OK,
                    newRevision = latestRev,
                    remoteLockMode = effectiveLockMode,
                    otherDevicesLockMode = otherDevicesLockMode,
                    remoteLockRequired = effectiveLockMode != SyncLockMode.NONE,
                    remoteHasVault = remoteHasData,
                    lockResetAt = observedLockResetAt,
                    lockResetTriggered = lockResetTriggered,
                    localChanged = merged.localChanged,
                    pushedToCloud = false,
                    mergedAccounts = merged.mergedAccounts,
                    mergedTombstones = merged.mergedTombstones
                ) to credUpdated
            }

            // 4. Encrypt merged vault into .lanp v1 locally & PUT over TLS
            val encryptedBytes = encryptVaultPayload(
                accounts = merged.mergedAccounts,
                tombstones = merged.mergedTombstones,
                lockMode = effectiveLockMode,
                keyChars = encryptKeyChars
            )

            if (encryptedBytes == null) {
                return@withContext SyncVaultResult(
                    SyncStatus.SYNC_PASSWORD_REQUIRED,
                    errorMessage = if (effectiveLockMode == SyncLockMode.NONE) {
                        "加密失败"
                    } else {
                        "密码长度需至少 ${LanpCrypto.MIN_PASSWORD_LENGTH} 位"
                    }
                ) to credUpdated
            }

            val payloadB64 = Base64.getEncoder().encodeToString(encryptedBytes)
            val sha256 = PkceUtils.computeSha256Hex(encryptedBytes)

            val putBody = buildJsonObject {
                put("base_revision", remoteRevision)
                put("device_id", deviceId)
                put("device_lock_mode", effectiveLocalDeviceMode.wireValue)
                put("lock_mode", effectiveLockMode.wireValue)
                put("lock_enabled", effectiveLockMode != SyncLockMode.NONE)
                put("checksum_sha256", sha256)
                put("payload_b64", payloadB64)
            }.toString()

            val (putResp, putRefreshed) = sendAuthorizedJson(
                method = "PUT",
                fullUrl = vaultUrl,
                jsonBody = putBody,
                serverBaseUrl = normUrl,
                authMode = authMode,
                inOutCred = inOutCred,
                clientId = clientId,
                deviceId = deviceId
            )
            if (putRefreshed) credUpdated = true

            if (!putResp.transportOk) {
                return@withContext SyncVaultResult(SyncStatus.NETWORK_ERROR, errorMessage = putResp.error) to credUpdated
            }
            if (putResp.statusCode == 409 && attempt < 2) {
                // Optimistic concurrency or device lock conflict (including concurrent /forget) -> re-pull & retry!
                continue
            }
            if (putResp.statusCode == 401 || putResp.statusCode == 403) {
                return@withContext SyncVaultResult(
                    SyncStatus.AUTH_FAILED,
                    errorMessage = "登录凭证已失效，请重新登录"
                ) to credUpdated
            }
            if (putResp.statusCode !in 200..299) {
                val pjr = parseJsonObject(putResp.body)
                return@withContext SyncVaultResult(
                    SyncStatus.SERVER_ERROR,
                    errorMessage = pjr?.getStr("message").orEmpty().ifBlank { "上传云端密文失败 (HTTP ${putResp.statusCode})" }
                ) to credUpdated
            }

            val pjr = parseJsonObject(putResp.body)
            val newRev = maxOf(remoteRevision + 1L, pjr?.getLong("revision", remoteRevision + 1L) ?: (remoteRevision + 1L))
            val finalLockMode = pjr?.getStr("lock_mode")?.takeIf { it.isNotBlank() }?.let {
                SyncLockMode.fromWire(it, effectiveLockMode != SyncLockMode.NONE)
            } ?: effectiveLockMode
            val finalOtherMode = pjr?.getStr("other_devices_lock_mode")?.takeIf { it.isNotBlank() }?.let {
                SyncLockMode.fromWire(it, false)
            } ?: otherDevicesLockMode

            return@withContext SyncVaultResult(
                status = SyncStatus.OK,
                newRevision = newRev,
                remoteLockMode = finalLockMode,
                otherDevicesLockMode = finalOtherMode,
                remoteLockRequired = finalLockMode != SyncLockMode.NONE,
                remoteHasVault = true,
                lockResetAt = observedLockResetAt,
                lockResetTriggered = lockResetTriggered,
                localChanged = merged.localChanged,
                pushedToCloud = true,
                mergedAccounts = merged.mergedAccounts,
                mergedTombstones = merged.mergedTombstones
            ) to credUpdated
        }

        SyncVaultResult(SyncStatus.SERVER_ERROR, errorMessage = "同步版本冲突，请稍后重试") to credUpdated
    }

    suspend fun pushEncryptedVault(
        serverBaseUrl: String,
        authMode: SyncAuthMode,
        inOutCred: SyncCredentials,
        clientId: String,
        deviceId: String,
        localDeviceLockMode: SyncLockMode,
        targetLockMode: SyncLockMode,
        baseRevision: Long,
        accounts: List<OtpAccount>,
        tombstones: List<DeletedAccountTombstone>
    ): Pair<SyncVaultResult, Boolean> = withContext(Dispatchers.IO) {
        val keyChars = if (targetLockMode == SyncLockMode.NONE) {
            inOutCred.vaultKey.copyOf()
        } else {
            inOutCred.syncPassword.copyOf()
        }
        if (keyChars.isEmpty()) {
            return@withContext SyncVaultResult(
                SyncStatus.SYNC_PASSWORD_REQUIRED,
                errorMessage = if (targetLockMode == SyncLockMode.NONE) "缺少账户加密密钥" else "缺少加密密码"
            ) to false
        }

        val urlCheck = normalizeAndValidateServerUrl(serverBaseUrl)
        if (!urlCheck.valid) {
            keyChars.fill('\u0000')
            return@withContext SyncVaultResult(SyncStatus.INVALID_SERVER_URL, errorMessage = urlCheck.error) to false
        }

        val encryptedBytes = encryptVaultPayload(
            accounts = accounts,
            tombstones = tombstones,
            lockMode = targetLockMode,
            keyChars = keyChars
        )

        if (encryptedBytes == null) {
            return@withContext SyncVaultResult(
                SyncStatus.SYNC_PASSWORD_REQUIRED,
                errorMessage = if (targetLockMode == SyncLockMode.NONE) {
                    "加密失败"
                } else {
                    "密码长度需至少 ${LanpCrypto.MIN_PASSWORD_LENGTH} 位"
                }
            ) to false
        }

        val payloadB64 = Base64.getEncoder().encodeToString(encryptedBytes)
        val sha = PkceUtils.computeSha256Hex(encryptedBytes)

        val putBody = buildJsonObject {
            put("base_revision", baseRevision)
            put("device_id", deviceId)
            put("device_lock_mode", localDeviceLockMode.wireValue)
            put("lock_mode", targetLockMode.wireValue)
            put("lock_enabled", targetLockMode != SyncLockMode.NONE)
            put("checksum_sha256", sha)
            put("payload_b64", payloadB64)
        }.toString()

        val normUrl = urlCheck.normalizedUrl
        val (putResp, credUpdated) = sendAuthorizedJson(
            method = "PUT",
            fullUrl = "$normUrl${SyncConfig.VAULT_PATH}",
            jsonBody = putBody,
            serverBaseUrl = normUrl,
            authMode = authMode,
            inOutCred = inOutCred,
            clientId = clientId,
            deviceId = deviceId
        )

        if (!putResp.transportOk) {
            return@withContext SyncVaultResult(SyncStatus.NETWORK_ERROR, errorMessage = putResp.error) to credUpdated
        }
        if (putResp.statusCode == 401 || putResp.statusCode == 403) {
            return@withContext SyncVaultResult(SyncStatus.AUTH_FAILED, errorMessage = "登录凭证已失效，请重新登录") to credUpdated
        }
        if (putResp.statusCode == 409) {
            return@withContext SyncVaultResult(SyncStatus.CONFLICT, errorMessage = "同步版本冲突，正在重新同步") to credUpdated
        }
        if (putResp.statusCode !in 200..299) {
            val jr = parseJsonObject(putResp.body)
            return@withContext SyncVaultResult(
                SyncStatus.SERVER_ERROR,
                errorMessage = jr?.getStr("message").orEmpty().ifBlank { "更新云端密文失败 (HTTP ${putResp.statusCode})" }
            ) to credUpdated
        }

        val pjr = parseJsonObject(putResp.body)
        val newRev = maxOf(baseRevision + 1L, pjr?.getLong("revision", baseRevision + 1L) ?: (baseRevision + 1L))
        SyncVaultResult(
            status = SyncStatus.OK,
            newRevision = newRev,
            remoteLockMode = targetLockMode,
            remoteLockRequired = targetLockMode != SyncLockMode.NONE,
            remoteHasVault = true,
            pushedToCloud = true
        ) to credUpdated
    }

    suspend fun revokeSession(
        serverBaseUrl: String,
        authMode: SyncAuthMode,
        credentials: SyncCredentials,
        deviceId: String
    ) = withContext(Dispatchers.IO) {
        val urlCheck = normalizeAndValidateServerUrl(serverBaseUrl)
        if (!urlCheck.valid) return@withContext
        val (hName, hVal) = if (authMode == SyncAuthMode.API_KEY) {
            "X-API-Key" to String(credentials.apiKey)
        } else {
            "Authorization" to "Bearer ${String(credentials.accessToken)}"
        }
        if (hVal.isBlank() || hVal == "Bearer ") return@withContext
        val body = buildJsonObject { put("device_id", deviceId) }.toString()
        sendHttpJson("POST", "${urlCheck.normalizedUrl}${SyncConfig.AUTH_REVOKE_PATH}", body, hName, hVal, deviceId)
    }

    private fun tryRefreshOAuthToken(
        serverBaseUrl: String,
        clientId: String,
        deviceId: String,
        inOutCred: SyncCredentials
    ): Boolean {
        if (inOutCred.refreshToken.isEmpty()) return false
        val body = buildJsonObject {
            put("grant_type", "refresh_token")
            put("refresh_token", String(inOutCred.refreshToken))
            put("client_id", clientId)
            put("device_id", deviceId)
        }.toString()

        val resp = sendHttpJson("POST", "$serverBaseUrl${SyncConfig.OAUTH_TOKEN_PATH}", body, null, null, deviceId)
        if (!resp.transportOk || resp.statusCode !in 200..299) return false

        val jr = parseJsonObject(resp.body) ?: return false
        val newAccess = jr.getStr("access_token")
        if (newAccess.isBlank()) return false

        inOutCred.setAccessToken(newAccess)
        val newRefresh = jr.getStr("refresh_token")
        if (newRefresh.isNotBlank()) inOutCred.setRefreshToken(newRefresh)
        val expiresIn = jr.getLong("expires_in", 3600L).coerceAtLeast(60L)
        inOutCred.tokenExpiresAt = (System.currentTimeMillis() / 1000L) + expiresIn
        return true
    }

    private fun sendAuthorizedJson(
        method: String,
        fullUrl: String,
        jsonBody: String?,
        serverBaseUrl: String,
        authMode: SyncAuthMode,
        inOutCred: SyncCredentials,
        clientId: String,
        deviceId: String
    ): Pair<RawHttpResponse, Boolean> {
        var credUpdated = false
        val nowSec = System.currentTimeMillis() / 1000L
        if (authMode == SyncAuthMode.WEB_OAUTH &&
            inOutCred.tokenExpiresAt > 0L &&
            nowSec + 30L >= inOutCred.tokenExpiresAt &&
            inOutCred.refreshToken.isNotEmpty()
        ) {
            if (tryRefreshOAuthToken(serverBaseUrl, clientId, deviceId, inOutCred)) {
                credUpdated = true
            }
        }

        fun authHeader(): Pair<String, String> = if (authMode == SyncAuthMode.API_KEY) {
            "X-API-Key" to String(inOutCred.apiKey)
        } else {
            "Authorization" to "Bearer ${String(inOutCred.accessToken)}"
        }

        val (hName, hVal) = authHeader()
        var resp = sendHttpJson(method, fullUrl, jsonBody, hName, hVal, deviceId)

        if (resp.transportOk && resp.statusCode == 401 &&
            authMode == SyncAuthMode.WEB_OAUTH &&
            inOutCred.refreshToken.isNotEmpty()
        ) {
            if (tryRefreshOAuthToken(serverBaseUrl, clientId, deviceId, inOutCred)) {
                credUpdated = true
                val (hName2, hVal2) = authHeader()
                resp = sendHttpJson(method, fullUrl, jsonBody, hName2, hVal2, deviceId)
            }
        }
        return resp to credUpdated
    }

    private data class RawHttpResponse(
        val transportOk: Boolean = false,
        val statusCode: Int = 0,
        val body: String = "",
        val error: String = ""
    )

    private fun sendHttpJson(
        method: String,
        fullUrl: String,
        jsonBody: String?,
        authHeaderName: String?,
        authHeaderValue: String?,
        deviceId: String
    ): RawHttpResponse {
        val parsed = fullUrl.toHttpUrlOrNull()
            ?: return RawHttpResponse(error = "无效的服务器地址")

        val isAllowedDebugHttp = allowDebugLocalhostHttp &&
            parsed.scheme.equals("http", ignoreCase = true) &&
            DEBUG_LOCAL_HOSTS.contains(parsed.host.lowercase())

        if (!parsed.isHttps && !isAllowedDebugHttp) {
            return RawHttpResponse(error = "服务器必须使用HTTPS")
        }

        val builder = Request.Builder()
            .url(parsed)
            .header("Accept", "application/json")
            .header("User-Agent", "Lan2FA-Android/1.0")

        if (!authHeaderName.isNullOrBlank() && !authHeaderValue.isNullOrBlank()) {
            builder.header(authHeaderName, authHeaderValue)
        }
        if (deviceId.isNotBlank()) {
            builder.header("X-Device-Id", deviceId)
        }

        when (method.uppercase()) {
            "GET" -> builder.get()
            "POST" -> builder.post((jsonBody ?: "{}").toRequestBody(JSON_MEDIA))
            "PUT" -> builder.put((jsonBody ?: "{}").toRequestBody(JSON_MEDIA))
            else -> builder.method(method, jsonBody?.toRequestBody(JSON_MEDIA))
        }

        return try {
            okHttpClient.newCall(builder.build()).execute().use { resp ->
                val rawBytes = resp.body?.bytes() ?: ByteArray(0)
                if (rawBytes.size > MAX_RESPONSE_BYTES) {
                    return RawHttpResponse(error = "服务端响应体超过最大限制")
                }
                RawHttpResponse(
                    transportOk = true,
                    statusCode = resp.code,
                    body = String(rawBytes, Charsets.UTF_8)
                )
            }
        } catch (_: SSLException) {
            RawHttpResponse(error = "TLS/SSL 证书校验失败")
        } catch (_: SocketTimeoutException) {
            RawHttpResponse(error = "服务器超时")
        } catch (_: IOException) {
            RawHttpResponse(error = "无法连接到服务器，请检查网络与地址")
        } catch (_: Exception) {
            RawHttpResponse(error = "网络请求异常")
        }
    }

    /**
     * Serializes the vault bundle and encrypts it as `.lanp` v1 while wiping sensitive buffers.
     */
    private fun encryptVaultPayload(
        accounts: List<OtpAccount>,
        tombstones: List<DeletedAccountTombstone>,
        lockMode: SyncLockMode,
        keyChars: CharArray
    ): ByteArray? {
        val plainBytes = OtpUriParser.exportVaultBundleToJson(accounts, tombstones, lockMode)
            .toByteArray(Charsets.UTF_8)
        return try {
            if (keyChars.size < LanpCrypto.MIN_PASSWORD_LENGTH) null
            else LanpCrypto.encrypt(plainBytes, keyChars)
        } catch (_: Exception) {
            null
        } finally {
            plainBytes.fill(0)
            keyChars.fill('\u0000')
        }
    }

    private fun parseJsonObject(body: String): JsonObject? {
        if (body.isBlank()) return null
        return runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
    }

    private fun JsonObject.getStr(key: String, default: String = ""): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: default

    private fun JsonObject.getLong(key: String, default: Long = 0L): Long {
        val p = this[key] as? JsonPrimitive ?: return default
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull() ?: default
    }

    private fun JsonObject.getBool(key: String, default: Boolean = false): Boolean {
        val p = this[key] as? JsonPrimitive ?: return default
        return p.booleanOrNull ?: when (p.contentOrNull) {
            "1", "true" -> true
            "0", "false" -> false
            else -> default
        }
    }
}
