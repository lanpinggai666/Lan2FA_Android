package com.lanpinggai.lan2fa

import com.lanpinggai.lan2fa.core.crypto.LanpCrypto
import com.lanpinggai.lan2fa.core.crypto.PkceUtils
import com.lanpinggai.lan2fa.core.otp.OtpUriParser
import com.lanpinggai.lan2fa.data.sync.SyncApiClient
import com.lanpinggai.lan2fa.domain.model.AppSettings
import com.lanpinggai.lan2fa.domain.model.DeletedAccountTombstone
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.SyncAuthMode
import com.lanpinggai.lan2fa.domain.model.SyncCredentials
import com.lanpinggai.lan2fa.domain.model.SyncLockMode
import com.lanpinggai.lan2fa.domain.model.SyncLockResetPolicy
import com.lanpinggai.lan2fa.domain.model.SyncProviderMode
import com.lanpinggai.lan2fa.domain.model.SyncStatus
import com.lanpinggai.lan2fa.domain.model.SyncVaultOptions
import com.lanpinggai.lan2fa.domain.sync.VaultMerger
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Verifies RFC 7636 PKCE S256 test vector, LWW + 90-day tombstone bidirectional merge,
 * cross-device DedupKey deduplication, and 3-state SyncLockMode transitions.
 */
class SyncProtocolTest {

    @Test
    fun rfc7636_pkceS256_officialVector() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, PkceUtils.computePkceChallengeS256(verifier))
    }

    @Test
    fun vaultMerger_lwwAndTombstonesAndDedup() {
        val now = 1_800_000_000L
        val oldTombstoneTs = now - VaultMerger.TOMBSTONE_RETENTION_SECONDS - 100L

        val localAcc1 = OtpAccount(
            id = "acc-1",
            issuer = "GitHub",
            account = "old@example.com",
            secretBase32 = "JBSWY3DPEHPK3PXP",
            createdAt = now - 1000,
            updatedAt = now - 500
        )
        val remoteAcc1Newer = localAcc1.copy(
            account = "new@example.com",
            updatedAt = now - 100
        )

        val localAccDeletedOnRemote = OtpAccount(
            id = "acc-del",
            issuer = "OldService",
            secretBase32 = "KRSXG5CTMVRXEZLU",
            createdAt = now - 1000,
            updatedAt = now - 400
        )
        val remoteDeleteTomb = DeletedAccountTombstone("acc-del", now - 200)

        // Independent cross-device import of the exact same secret (different IDs, one favorited)
        val localDup = OtpAccount(
            id = "dup-local",
            issuer = "Cloudflare",
            secretBase32 = "MZXW6YTBOI======",
            isFavorite = true,
            createdAt = now - 300,
            updatedAt = now - 300
        )
        val remoteDupNewer = OtpAccount(
            id = "dup-remote",
            issuer = "Cloudflare Prod",
            secretBase32 = "mzxw6ytboi",
            isFavorite = false,
            createdAt = now - 250,
            updatedAt = now - 50
        )

        val expiredTomb = DeletedAccountTombstone("expired-id", oldTombstoneTs)

        val merged = VaultMerger.merge(
            localAccounts = listOf(localAcc1, localAccDeletedOnRemote, localDup),
            localTombstones = listOf(expiredTomb),
            remoteAccounts = listOf(remoteAcc1Newer, remoteDupNewer),
            remoteTombstones = listOf(remoteDeleteTomb),
            nowSeconds = now
        )

        assertTrue(merged.localChanged)
        assertTrue(merged.remoteDiffers)
        assertEquals(2, merged.mergedAccounts.size)

        val acc1Result = merged.mergedAccounts.first { it.id == "acc-1" }
        assertEquals("new@example.com", acc1Result.account)

        // Deleted account must be absent
        assertFalse(merged.mergedAccounts.any { it.id == "acc-del" })

        // Cross-device duplicate merged: newer title kept AND favorite preserved!
        val cf = merged.mergedAccounts.first { it.issuer == "Cloudflare Prod" }
        assertTrue(cf.isFavorite)

        // Expired >90d tombstone pruned, recent tombstone retained
        assertEquals(1, merged.mergedTombstones.size)
        assertEquals("acc-del", merged.mergedTombstones.first().id)
    }

    @Test
    fun syncLockMode_threeStatePrecedenceAndTransitions() {
        assertEquals(SyncLockMode.NONE, SyncLockMode.max(SyncLockMode.NONE, SyncLockMode.NONE))
        assertEquals(SyncLockMode.APP_PASSWORD, SyncLockMode.max(SyncLockMode.NONE, SyncLockMode.APP_PASSWORD))
        assertEquals(SyncLockMode.SYNC_PASSWORD, SyncLockMode.max(SyncLockMode.APP_PASSWORD, SyncLockMode.SYNC_PASSWORD))
        assertEquals(SyncLockMode.SYNC_PASSWORD, SyncLockMode.max(SyncLockMode.SYNC_PASSWORD, SyncLockMode.NONE))

        assertEquals(SyncLockMode.NONE, SyncLockMode.fromWire("none"))
        assertEquals(SyncLockMode.APP_PASSWORD, SyncLockMode.fromWire("password"))
        assertEquals(SyncLockMode.SYNC_PASSWORD, SyncLockMode.fromWire("sync_password"))
        assertEquals(SyncLockMode.SYNC_PASSWORD, SyncLockMode.fromWire("", fallbackLockRequired = true))

        // State 1: No lock locally or remotely -> NONE (passwordless vault_key sync)
        val unlocked = AppSettings(lockEnabled = false, useBiometrics = false)
        assertEquals(SyncLockMode.NONE, unlocked.localSyncLockMode())
        assertEquals(SyncLockMode.NONE, unlocked.effectiveSyncLockMode())

        // State 2: App password only -> APP_PASSWORD (no separate sync password)
        val appPwOnly = AppSettings(
            lockEnabled = true,
            useBiometrics = false,
            passwordSaltHex = "00112233445566778899aabbccddeeff",
            passwordHashHex = "00".repeat(32)
        )
        assertEquals(SyncLockMode.APP_PASSWORD, appPwOnly.localSyncLockMode())
        assertEquals(SyncLockMode.APP_PASSWORD, appPwOnly.effectiveSyncLockMode())

        // State 3: Biometrics enabled locally -> SYNC_PASSWORD
        val bioEnabled = appPwOnly.copy(useBiometrics = true)
        assertEquals(SyncLockMode.SYNC_PASSWORD, bioEnabled.localSyncLockMode())
        assertEquals(SyncLockMode.SYNC_PASSWORD, bioEnabled.effectiveSyncLockMode())

        // Remote Windows Hello forces SYNC_PASSWORD even when Android is unlocked
        val remoteHello = unlocked.copy(syncRemoteLockMode = SyncLockMode.SYNC_PASSWORD.rank)
        assertEquals(SyncLockMode.NONE, remoteHello.localSyncLockMode())
        assertEquals(SyncLockMode.SYNC_PASSWORD, remoteHello.effectiveSyncLockMode())
    }

    @Test
    fun syncLockResetPolicy_timestampAndLockModeGuards() {
        assertTrue(
            SyncLockResetPolicy.isUnacknowledgedReset(
                remoteLockMode = SyncLockMode.NONE,
                remoteLockResetAt = 1733710000L,
                lastHandledResetAt = 0L,
                localLockSetAt = 1733700000L
            )
        )
        // Exact boundary remoteLockResetAt == localLockSetAt triggers reset
        assertTrue(
            SyncLockResetPolicy.isUnacknowledgedReset(
                remoteLockMode = SyncLockMode.NONE,
                remoteLockResetAt = 1733710000L,
                lastHandledResetAt = 0L,
                localLockSetAt = 1733710000L
            )
        )
        // Never reset when remote lock_reset_at is 0
        assertFalse(
            SyncLockResetPolicy.isUnacknowledgedReset(
                remoteLockMode = SyncLockMode.NONE,
                remoteLockResetAt = 0L,
                lastHandledResetAt = 0L,
                localLockSetAt = 0L
            )
        )
        // Already acknowledged
        assertFalse(
            SyncLockResetPolicy.isUnacknowledgedReset(
                remoteLockMode = SyncLockMode.NONE,
                remoteLockResetAt = 1733710000L,
                lastHandledResetAt = 1733710000L,
                localLockSetAt = 0L
            )
        )
        // User enabled lock AFTER reset
        assertFalse(
            SyncLockResetPolicy.isUnacknowledgedReset(
                remoteLockMode = SyncLockMode.NONE,
                remoteLockResetAt = 1733710000L,
                lastHandledResetAt = 0L,
                localLockSetAt = 1733710005L
            )
        )
        // Remote lock_mode is not NONE
        assertFalse(
            SyncLockResetPolicy.isUnacknowledgedReset(
                remoteLockMode = SyncLockMode.APP_PASSWORD,
                remoteLockResetAt = 1733710000L,
                lastHandledResetAt = 0L,
                localLockSetAt = 0L
            )
        )
    }

    @Test
    fun buildForgetResetUrl_resolvesOfficialAndSelfHosted() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
        val api = SyncApiClient(OkHttpClient(), json, allowDebugLocalhostHttp = false)

        val official = api.buildForgetResetUrl(AppSettings(syncProviderMode = SyncProviderMode.OFFICIAL.value), "sync")
        assertTrue(official.valid)
        assertEquals("https://2fa.lanpinggai.top/forget?focus=sync", official.normalizedUrl)

        val selfHosted = api.buildForgetResetUrl(
            AppSettings(
                syncProviderMode = SyncProviderMode.SELF_HOSTED.value,
                syncServerUrl = "https://2fa.example.com/"
            ),
            "account"
        )
        assertTrue(selfHosted.valid)
        assertEquals("https://2fa.example.com/forget?focus=account", selfHosted.normalizedUrl)
    }

    @Test
    fun syncVault_remoteForgetReset_usesNewVaultKeyAndForcesNoneOnPush() = runBlocking {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
        val newVaultKey = "rotated_256bit_vault_key_for_reset_test_0123456"
        val remoteAcc = OtpAccount(
            id = "rem-1",
            issuer = "GitHub",
            account = "user@example.com",
            secretBase32 = "JBSWY3DPEHPK3PXP",
            createdAt = 1733700000L,
            updatedAt = 1733700000L
        )
        val localNewAcc = OtpAccount(
            id = "loc-2",
            issuer = "Cloudflare",
            account = "ops@example.com",
            secretBase32 = "KRSXG5CTMVRXEZLU",
            createdAt = 1733710100L,
            updatedAt = 1733710100L
        )
        val remoteCipher = LanpCrypto.encrypt(
            OtpUriParser.exportVaultBundleToJson(listOf(remoteAcc), emptyList(), SyncLockMode.NONE),
            newVaultKey,
            iterations = 10_000
        )
        val remoteB64 = Base64.getEncoder().encodeToString(remoteCipher)
        val remoteSha = PkceUtils.computeSha256Hex(remoteCipher)

        val putBodyRef = AtomicReference<JsonObject?>(null)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/vault") { ex ->
            val method = ex.requestMethod
            if (method == "GET") {
                val body = """
                    {
                      "revision": 5,
                      "updated_at": 1733710000,
                      "lock_mode": "none",
                      "other_devices_lock_mode": "none",
                      "lock_required": false,
                      "lock_reset_at": 1733710000,
                      "vault_key": "$newVaultKey",
                      "checksum_sha256": "$remoteSha",
                      "payload_b64": "$remoteB64"
                    }
                """.trimIndent().toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            } else if (method == "PUT") {
                val reqText = ex.requestBody.bufferedReader(Charsets.UTF_8).readText()
                putBodyRef.set(json.parseToJsonElement(reqText) as JsonObject)
                val resp = """
                    {
                      "revision": 6,
                      "updated_at": 1733710200,
                      "lock_mode": "none",
                      "other_devices_lock_mode": "none",
                      "lock_required": false
                    }
                """.trimIndent().toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val api = SyncApiClient(OkHttpClient(), json, allowDebugLocalhostHttp = true)
            val cred = SyncCredentials().apply {
                setAccessToken("tok-123")
                setSyncPassword("old-forgotten-password")
            }

            val (result, credUpdated) = api.syncVault(
                serverBaseUrl = baseUrl,
                authMode = SyncAuthMode.WEB_OAUTH,
                inOutCred = cred,
                clientId = "lan2fa-android",
                deviceId = "dev-android-1",
                options = SyncVaultOptions(
                    localDeviceLockMode = SyncLockMode.SYNC_PASSWORD,
                    knownRevision = 4L,
                    localLockSetAt = 1733600000L,
                    lastHandledResetAt = 0L
                ),
                localAccounts = listOf(localNewAcc),
                localTombstones = emptyList()
            )

            assertEquals(SyncStatus.OK, result.status)
            assertTrue(result.lockResetTriggered)
            assertEquals(1733710000L, result.lockResetAt)
            assertEquals(SyncLockMode.NONE, result.remoteLockMode)
            assertTrue(result.pushedToCloud)
            assertEquals(2, result.mergedAccounts.size)
            assertTrue(credUpdated)
            assertFalse(cred.hasSyncPassword())
            assertEquals(newVaultKey, String(cred.vaultKey))

            val putObj = putBodyRef.get()
            assertNotNull(putObj)
            assertEquals("none", putObj!!["device_lock_mode"]!!.jsonPrimitive.content)
            assertEquals("none", putObj["lock_mode"]!!.jsonPrimitive.content)
            assertEquals("false", putObj["lock_enabled"]!!.jsonPrimitive.content)

            // Uploaded payload must decrypt cleanly with rotated vault_key
            val uploadedBytes = Base64.getDecoder().decode(putObj["payload_b64"]!!.jsonPrimitive.content)
            assertNotNull(LanpCrypto.decrypt(uploadedBytes, newVaultKey))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun syncVault_conflict409DuringConcurrentForget_convergesToNoneWithoutLoop() = runBlocking {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
        val oldPassword = "old-app-password"
        val newVaultKey = "rotated_after_409_vault_key_0123456789abcdef"

        val initialAcc = OtpAccount(
            id = "acc-shared",
            issuer = "Google",
            account = "me@gmail.com",
            secretBase32 = "JBSWY3DPEHPK3PXP",
            createdAt = 1733700000L,
            updatedAt = 1733700000L
        )
        val localExtraAcc = OtpAccount(
            id = "acc-local",
            issuer = "Discord",
            account = "me#1",
            secretBase32 = "MZXW6YTBOI======",
            createdAt = 1733710050L,
            updatedAt = 1733710050L
        )

        val oldCipher = LanpCrypto.encrypt(
            OtpUriParser.exportVaultBundleToJson(listOf(initialAcc), emptyList(), SyncLockMode.APP_PASSWORD),
            oldPassword,
            iterations = 10_000
        )
        val oldB64 = Base64.getEncoder().encodeToString(oldCipher)
        val oldSha = PkceUtils.computeSha256Hex(oldCipher)

        val resetCipher = LanpCrypto.encrypt(
            OtpUriParser.exportVaultBundleToJson(listOf(initialAcc), emptyList(), SyncLockMode.NONE),
            newVaultKey,
            iterations = 10_000
        )
        val resetB64 = Base64.getEncoder().encodeToString(resetCipher)
        val resetSha = PkceUtils.computeSha256Hex(resetCipher)

        val getCount = AtomicInteger(0)
        val putCount = AtomicInteger(0)
        val finalPutObj = AtomicReference<JsonObject?>(null)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/vault") { ex ->
            if (ex.requestMethod == "GET") {
                val n = getCount.incrementAndGet()
                val body = if (n == 1) {
                    // Before /forget completes
                    """
                        {
                          "revision": 3,
                          "updated_at": 1733700000,
                          "lock_mode": "password",
                          "other_devices_lock_mode": "none",
                          "lock_required": true,
                          "lock_reset_at": 0,
                          "checksum_sha256": "$oldSha",
                          "payload_b64": "$oldB64"
                        }
                    """.trimIndent()
                } else {
                    // After /forget bumped revision to 4 and cleared all locks
                    """
                        {
                          "revision": 4,
                          "updated_at": 1733710100,
                          "lock_mode": "none",
                          "other_devices_lock_mode": "none",
                          "lock_required": false,
                          "lock_reset_at": 1733710100,
                          "vault_key": "$newVaultKey",
                          "checksum_sha256": "$resetSha",
                          "payload_b64": "$resetB64"
                        }
                    """.trimIndent()
                }.toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            } else if (ex.requestMethod == "PUT") {
                val p = putCount.incrementAndGet()
                val reqText = ex.requestBody.bufferedReader(Charsets.UTF_8).readText()
                if (p == 1) {
                    val conflict = """{"error":"conflict","revision":4}""".toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(409, conflict.size.toLong())
                    ex.responseBody.use { it.write(conflict) }
                } else {
                    finalPutObj.set(json.parseToJsonElement(reqText) as JsonObject)
                    val ok = """
                        {
                          "revision": 5,
                          "updated_at": 1733710110,
                          "lock_mode": "none",
                          "other_devices_lock_mode": "none",
                          "lock_required": false
                        }
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    ex.sendResponseHeaders(200, ok.size.toLong())
                    ex.responseBody.use { it.write(ok) }
                }
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val api = SyncApiClient(OkHttpClient(), json, allowDebugLocalhostHttp = true)
            val cred = SyncCredentials().apply {
                setAccessToken("tok-abc")
                setSyncPassword(oldPassword)
            }

            val (result, _) = api.syncVault(
                serverBaseUrl = baseUrl,
                authMode = SyncAuthMode.WEB_OAUTH,
                inOutCred = cred,
                clientId = "lan2fa-android",
                deviceId = "dev-android-1",
                options = SyncVaultOptions(
                    localDeviceLockMode = SyncLockMode.APP_PASSWORD,
                    knownRevision = 3L,
                    localLockSetAt = 1733600000L,
                    lastHandledResetAt = 0L
                ),
                localAccounts = listOf(initialAcc, localExtraAcc),
                localTombstones = emptyList()
            )

            assertEquals(SyncStatus.OK, result.status)
            assertEquals(2, getCount.get())
            assertEquals(2, putCount.get())
            assertTrue(result.lockResetTriggered)
            assertEquals(1733710100L, result.lockResetAt)
            assertEquals(SyncLockMode.NONE, result.remoteLockMode)
            assertFalse(cred.hasSyncPassword())
            assertEquals(newVaultKey, String(cred.vaultKey))

            val putObj = finalPutObj.get()!!
            assertEquals("none", putObj["device_lock_mode"]!!.jsonPrimitive.content)
            assertEquals("none", putObj["lock_mode"]!!.jsonPrimitive.content)
            val uploadedBytes = Base64.getDecoder().decode(putObj["payload_b64"]!!.jsonPrimitive.content)
            assertNotNull(LanpCrypto.decrypt(uploadedBytes, newVaultKey))
        } finally {
            server.stop(0)
        }
    }
}
