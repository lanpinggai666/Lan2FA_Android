package com.lanpinggai.lan2fa.core.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM encryption engine.
 * Prefers StrongBox HSM on API 28+ and falls back transparently to TEE hardware Keystore.
 */
class KeystoreCrypto(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) {
    companion object {
        const val DEFAULT_KEY_ALIAS = "lan2fa_master_aes256_gcm_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val GCM_TAG_BITS = 128
        private const val IV_LENGTH = 12
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generateKey(useStrongBox = true)
            } catch (_: StrongBoxUnavailableException) {
                // Fall back to TEE
            } catch (_: Exception) {
                // Some OEMs throw ProviderException for StrongBox; fall back to TEE
            }
        }
        return generateKey(useStrongBox = false)
    }

    private fun generateKey(useStrongBox: Boolean): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)

        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }

        keyGenerator.init(builder.build())
        return keyGenerator.generateKey()
    }

    /**
     * Format: magic(8B) || ivLen(1B) || iv(12B) || ciphertext || gcmTag(16B)
     * AAD: magic || ivLen || iv
     */
    fun encrypt(plaintext: ByteArray, magic: ByteArray): ByteArray {
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv.size == IV_LENGTH) { "Unexpected Keystore GCM IV length" }

        val header = ByteArray(magic.size + 1 + iv.size)
        System.arraycopy(magic, 0, header, 0, magic.size)
        header[magic.size] = iv.size.toByte()
        System.arraycopy(iv, 0, header, magic.size + 1, iv.size)

        cipher.updateAAD(header)
        val cipherAndTag = cipher.doFinal(plaintext)

        val out = ByteArray(header.size + cipherAndTag.size)
        System.arraycopy(header, 0, out, 0, header.size)
        System.arraycopy(cipherAndTag, 0, out, header.size, cipherAndTag.size)
        return out
    }

    fun decrypt(blob: ByteArray, expectedMagic: ByteArray): ByteArray? {
        val minHeader = expectedMagic.size + 1 + IV_LENGTH
        if (blob.size <= minHeader + 16) return null

        for (i in expectedMagic.indices) {
            if (blob[i] != expectedMagic[i]) return null
        }

        val ivLen = blob[expectedMagic.size].toInt() and 0xFF
        if (ivLen != IV_LENGTH) return null
        val headerSize = expectedMagic.size + 1 + ivLen
        if (blob.size <= headerSize + 16) return null

        val iv = blob.copyOfRange(expectedMagic.size + 1, headerSize)
        val header = blob.copyOfRange(0, headerSize)
        val cipherAndTag = blob.copyOfRange(headerSize, blob.size)

        return try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            cipher.doFinal(cipherAndTag)
        } catch (_: Exception) {
            null
        }
    }
}
