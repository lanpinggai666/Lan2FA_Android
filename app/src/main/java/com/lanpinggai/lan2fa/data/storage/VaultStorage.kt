package com.lanpinggai.lan2fa.data.storage

import android.content.Context
import com.lanpinggai.lan2fa.core.crypto.KeystoreCrypto
import com.lanpinggai.lan2fa.core.otp.OtpUriParser
import com.lanpinggai.lan2fa.core.otp.VaultBundle
import com.lanpinggai.lan2fa.domain.model.AppSettings
import com.lanpinggai.lan2fa.domain.model.DeletedAccountTombstone
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.SyncCredentials
import com.lanpinggai.lan2fa.domain.model.SyncLockMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Hardware Keystore-backed local vault & sync credential storage.
 * - vault.enc: Android Keystore AES-256-GCM encrypted 2FA vault + tombstones
 * - sync_cred.enc: Android Keystore AES-256-GCM encrypted OAuth tokens, API keys, vault_key & sync password
 * - settings.json: non-sensitive UI/security/sync preferences only (NEVER stores secrets/tokens/passwords)
 */
class VaultStorage(
    private val context: Context,
    private val keystoreCrypto: KeystoreCrypto,
    private val json: Json
) {
    companion object {
        private val VAULT_MAGIC = byteArrayOf(
            'L'.code.toByte(), '2'.code.toByte(), 'F'.code.toByte(), 'A'.code.toByte(),
            1, 0, 0, 0
        )
        private val SYNC_CRED_MAGIC = byteArrayOf(
            'L'.code.toByte(), '2'.code.toByte(), 'S'.code.toByte(), 'C'.code.toByte(),
            1, 0, 0, 0
        )
    }

    @Serializable
    private data class SyncCredentialsDto(
        val accessToken: String = "",
        val refreshToken: String = "",
        val tokenExpiresAt: Long = 0L,
        val apiKey: String = "",
        val syncPassword: String = "",
        val vaultKey: String = ""
    )

    private val storageDir: File
        get() = File(context.filesDir, "lan2fa").apply { if (!exists()) mkdirs() }

    private val vaultFile: File get() = File(storageDir, "vault.enc")
    private val syncCredFile: File get() = File(storageDir, "sync_cred.enc")
    private val settingsFile: File get() = File(storageDir, "settings.json")

    fun loadVaultData(): VaultBundle {
        val file = vaultFile
        if (!file.exists()) {
            return VaultBundle(emptyList(), emptyList(), SyncLockMode.NONE)
        }
        val raw = runCatching { file.readBytes() }.getOrNull()
            ?: return VaultBundle(emptyList(), emptyList(), SyncLockMode.NONE)
        val plain = keystoreCrypto.decrypt(raw, VAULT_MAGIC)
            ?: return VaultBundle(emptyList(), emptyList(), SyncLockMode.NONE)
        return try {
            val jsonStr = String(plain, Charsets.UTF_8)
            OtpUriParser.parseVaultBundleJson(jsonStr)
                ?: VaultBundle(emptyList(), emptyList(), SyncLockMode.NONE)
        } finally {
            plain.fill(0)
        }
    }

    fun saveVaultData(
        accounts: List<OtpAccount>,
        tombstones: List<DeletedAccountTombstone>
    ): Boolean {
        val plainStr = OtpUriParser.exportVaultBundleToJson(accounts, tombstones, SyncLockMode.NONE)
        val plainBytes = plainStr.toByteArray(Charsets.UTF_8)
        return try {
            val encrypted = keystoreCrypto.encrypt(plainBytes, VAULT_MAGIC)
            atomicWrite(vaultFile, encrypted)
        } catch (_: Exception) {
            false
        } finally {
            plainBytes.fill(0)
        }
    }

    fun loadSyncCredentials(): SyncCredentials {
        val file = syncCredFile
        if (!file.exists()) return SyncCredentials()
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return SyncCredentials()
        val plain = keystoreCrypto.decrypt(raw, SYNC_CRED_MAGIC) ?: return SyncCredentials()
        return try {
            val dto = json.decodeFromString<SyncCredentialsDto>(String(plain, Charsets.UTF_8))
            SyncCredentials(
                accessToken = dto.accessToken.toCharArray(),
                refreshToken = dto.refreshToken.toCharArray(),
                tokenExpiresAt = dto.tokenExpiresAt,
                apiKey = dto.apiKey.toCharArray(),
                syncPassword = dto.syncPassword.toCharArray(),
                vaultKey = dto.vaultKey.toCharArray()
            )
        } catch (_: Exception) {
            SyncCredentials()
        } finally {
            plain.fill(0)
        }
    }

    fun saveSyncCredentials(credentials: SyncCredentials): Boolean {
        val dto = SyncCredentialsDto(
            accessToken = String(credentials.accessToken),
            refreshToken = String(credentials.refreshToken),
            tokenExpiresAt = credentials.tokenExpiresAt,
            apiKey = String(credentials.apiKey),
            syncPassword = String(credentials.syncPassword),
            vaultKey = String(credentials.vaultKey)
        )
        val plainBytes = json.encodeToString(dto).toByteArray(Charsets.UTF_8)
        return try {
            val encrypted = keystoreCrypto.encrypt(plainBytes, SYNC_CRED_MAGIC)
            atomicWrite(syncCredFile, encrypted)
        } catch (_: Exception) {
            false
        } finally {
            plainBytes.fill(0)
        }
    }

    fun clearSyncCredentials() {
        val file = syncCredFile
        if (!file.exists()) return
        runCatching {
            val len = file.length()
            if (len in 1..(1024 * 1024)) {
                RandomAccessFile(file, "rw").use { raf ->
                    raf.seek(0)
                    raf.write(ByteArray(len.toInt()))
                    raf.fd.sync()
                }
            }
        }
        file.delete()
    }

    fun loadSettings(): AppSettings {
        val file = settingsFile
        if (!file.exists()) return AppSettings()
        return runCatching {
            json.decodeFromString<AppSettings>(file.readText(Charsets.UTF_8))
        }.getOrElse { AppSettings() }
    }

    fun saveSettings(settings: AppSettings): Boolean {
        return runCatching {
            val bytes = json.encodeToString(settings).toByteArray(Charsets.UTF_8)
            atomicWrite(settingsFile, bytes)
        }.getOrDefault(false)
    }

    private fun atomicWrite(target: File, data: ByteArray): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        return try {
            FileOutputStream(tmp).use { fos ->
                fos.write(data)
                fos.flush()
                fos.fd.sync()
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    return false
                }
            }
            true
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }
}
