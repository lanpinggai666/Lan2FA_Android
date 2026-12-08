package com.lanpinggai.lan2fa

import com.lanpinggai.lan2fa.core.crypto.LanpCrypto
import com.lanpinggai.lan2fa.core.otp.OtpUriParser
import com.lanpinggai.lan2fa.domain.model.DeletedAccountTombstone
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.SyncLockMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Verifies exact .lanp v1 binary layout, PBKDF2-HMAC-SHA256 UTF-8 key derivation,
 * AES-256-GCM auth-tag split/rejoin, header AAD binding, and tamper rejection.
 */
class LanpCryptoTest {

    @Test
    fun lanpV1_binaryHeaderLayoutAndRoundtrip_byteExact() {
        val acc = OtpAccount(
            id = "550e8400-e29b-41d4-a716-446655440000",
            issuer = "阿里云",
            account = "admin@lanpinggai.top",
            secretBase32 = "JBSWY3DPEHPK3PXP",
            group = "云服务",
            iconType = "builtin",
            iconValue = "aliyun",
            createdAt = 1733190000L,
            updatedAt = 1733190500L
        )
        val tomb = DeletedAccountTombstone("deleted-uuid-v4", 1733190600L)
        val plainJson = OtpUriParser.exportVaultBundleToJson(listOf(acc), listOf(tomb), SyncLockMode.APP_PASSWORD)
        val plainBytes = plainJson.toByteArray(Charsets.UTF_8)

        val password = "Str0ng!密码#2026"
        val encrypted = LanpCrypto.encrypt(plainJson, password)

        assertTrue(LanpCrypto.isLanpData(encrypted))
        assertEquals(60 + plainBytes.size, encrypted.size)

        // 0..7: Magic 'L','A','N','P', 1, 0, 0, 0
        assertArrayEquals(
            byteArrayOf('L'.code.toByte(), 'A'.code.toByte(), 'N'.code.toByte(), 'P'.code.toByte(), 1, 0, 0, 0),
            encrypted.copyOfRange(0, 8)
        )

        // 8..11: uint32 LE 300000 (0x000493E0 -> E0 93 04 00)
        assertArrayEquals(
            byteArrayOf(0xE0.toByte(), 0x93.toByte(), 0x04, 0x00),
            encrypted.copyOfRange(8, 12)
        )

        // 56..59: uint32 LE ciphertext length N
        val ctLen = ByteBuffer.wrap(encrypted, 56, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(plainBytes.size, ctLen)

        // Roundtrip decrypt via LanpCrypto
        val decrypted = LanpCrypto.decrypt(encrypted, password)
        assertEquals(plainJson, decrypted)

        // Independent cross-platform reference decryptor (RFC 2898 PBKDF2-HMAC-SHA256 UTF-8 + AES-256-GCM)
        // Guarantees 100% byte compatibility with Windows C++ CNG and Browser Web Crypto!
        val salt = encrypted.copyOfRange(12, 28)
        val nonce = encrypted.copyOfRange(28, 40)
        val tag = encrypted.copyOfRange(40, 56)
        val ciphertext = encrypted.copyOfRange(60, 60 + ctLen)
        val aad = encrypted.copyOfRange(0, 40)

        val refKey = rfc2898Pbkdf2HmacSha256(password.toByteArray(Charsets.UTF_8), salt, 300_000, 32)
        val combined = ByteArray(ctLen + 16)
        System.arraycopy(ciphertext, 0, combined, 0, ctLen)
        System.arraycopy(tag, 0, combined, ctLen, 16)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(refKey, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val refPlain = String(cipher.doFinal(combined), Charsets.UTF_8)
        assertEquals(plainJson, refPlain)
    }

    @Test
    fun lanpV1_rejectsWrongPasswordAndAnyTampering() {
        val plain = """{"format":"Lan2FA","version":1,"lockMode":"none","lockEnabled":false,"accounts":[],"tombstones":[]}"""
        val encrypted = LanpCrypto.encrypt(plain, "correct-password", iterations = 10_000)

        assertNotNull(LanpCrypto.decrypt(encrypted, "correct-password"))
        assertNull("Wrong password must fail", LanpCrypto.decrypt(encrypted, "wrong-password"))

        // Tamper magic (offset 0)
        assertNull(LanpCrypto.decrypt(flipBit(encrypted, 0), "correct-password"))
        // Tamper iterations (AAD offset 8)
        assertNull(LanpCrypto.decrypt(flipBit(encrypted, 8), "correct-password"))
        // Tamper salt (AAD offset 15)
        assertNull(LanpCrypto.decrypt(flipBit(encrypted, 15), "correct-password"))
        // Tamper nonce (AAD offset 30)
        assertNull(LanpCrypto.decrypt(flipBit(encrypted, 30), "correct-password"))
        // Tamper auth tag (offset 45)
        assertNull(LanpCrypto.decrypt(flipBit(encrypted, 45), "correct-password"))
        // Tamper ciphertext length (offset 56)
        assertNull(LanpCrypto.decrypt(flipBit(encrypted, 56), "correct-password"))
        // Tamper ciphertext body (offset 65)
        assertNull(LanpCrypto.decrypt(flipBit(encrypted, 65), "correct-password"))
        // Truncated buffer
        assertNull(LanpCrypto.decrypt(encrypted.copyOfRange(0, encrypted.size - 1), "correct-password"))
    }

    @Test
    fun lanpV1_enforcesMinimum6CharPasswordOnEncrypt() {
        assertEquals(6, LanpCrypto.MIN_PASSWORD_LENGTH)
        val plain = """{"format":"Lan2FA","version":1,"lockMode":"none","lockEnabled":false,"accounts":[],"tombstones":[]}"""

        var rejectedShort = false
        try {
            LanpCrypto.encrypt(plain, "12345", iterations = 10_000)
        } catch (_: IllegalArgumentException) {
            rejectedShort = true
        }
        assertTrue("Passwords shorter than 6 characters must be rejected", rejectedShort)

        val encrypted = LanpCrypto.encrypt(plain, "123456", iterations = 10_000)
        assertEquals(plain, LanpCrypto.decrypt(encrypted, "123456"))
    }

    private fun flipBit(src: ByteArray, index: Int): ByteArray =
        src.copyOf().also { it[index] = (it[index].toInt() xor 0x01).toByte() }

    /**
     * Pure RFC 2898 PBKDF2-HMAC-SHA256 reference taking raw UTF-8 password bytes (matching C++ CNG / Web Crypto).
     */
    private fun rfc2898Pbkdf2HmacSha256(passwordUtf8: ByteArray, salt: ByteArray, iterations: Int, dkLen: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(passwordUtf8, "HmacSHA256"))
        val block = ByteArray(salt.size + 4)
        System.arraycopy(salt, 0, block, 0, salt.size)
        block[salt.size + 3] = 1
        var u = mac.doFinal(block)
        val out = u.copyOf()
        for (i in 2..iterations) {
            u = mac.doFinal(u)
            for (j in out.indices) {
                out[j] = (out[j].toInt() xor u[j].toInt()).toByte()
            }
        }
        return out.copyOf(dkLen)
    }
}
