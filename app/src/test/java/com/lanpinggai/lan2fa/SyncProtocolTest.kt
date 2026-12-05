package com.lanpinggai.lan2fa

import com.lanpinggai.lan2fa.core.crypto.PkceUtils
import com.lanpinggai.lan2fa.domain.model.AppSettings
import com.lanpinggai.lan2fa.domain.model.DeletedAccountTombstone
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.SyncLockMode
import com.lanpinggai.lan2fa.domain.sync.VaultMerger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
