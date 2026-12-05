package com.lanpinggai.lan2fa.core.crypto

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Byte-for-byte compatible implementation of Lan2FA .lanp v1 authenticated encryption format.
 * Matches Windows (WinUI 3 + C++ CNG) and Web (Web Crypto API) 100%.
 *
 * Binary layout (60 + N bytes):
 *   0..7   (8B) : ASCII 'L','A','N','P' + version 0x01, 0x00, 0x00, 0x00
 *   8..11  (4B) : uint32 LE PBKDF2 iterations (default 300,000)
 *   12..27 (16B): Random Salt
 *   28..39 (12B): Random AES-GCM Nonce
 *   40..55 (16B): AES-256-GCM Auth Tag (split from Java Cipher ciphertext||tag)
 *   56..59 (4B) : uint32 LE ciphertext length N
 *   60..   (NB) : AES-256-GCM Ciphertext
 * AAD: bytes[0..39] (first 40 bytes)
 * KDF: PBKDF2WithHmacSHA256(passwordUtf8, salt, iterations, 256 bits)
 */
object LanpCrypto {
    val MAGIC_V1: ByteArray = byteArrayOf(
        'L'.code.toByte(), 'A'.code.toByte(), 'N'.code.toByte(), 'P'.code.toByte(),
        0x01, 0x00, 0x00, 0x00
    )

    const val SALT_BYTES = 16
    const val NONCE_BYTES = 12
    const val TAG_BYTES = 16
    const val AAD_SIZE = 40          // 8 + 4 + 16 + 12
    const val HEADER_SIZE = 60       // 40 + 16 + 4
    const val DEFAULT_ITERATIONS = 300_000
    const val MIN_ITERATIONS = 10_000
    const val MAX_ITERATIONS = 5_000_000
    const val MIN_PASSWORD_LENGTH = 4
    const val MAX_PAYLOAD_BYTES = 64 * 1024 * 1024

    private val secureRandom = SecureRandom()

    fun isLanpData(data: ByteArray?): Boolean {
        if (data == null || data.size < MAGIC_V1.size) return false
        for (i in MAGIC_V1.indices) {
            if (data[i] != MAGIC_V1[i]) return false
        }
        return true
    }

    fun encrypt(
        plaintextUtf8: String,
        password: String,
        iterations: Int = DEFAULT_ITERATIONS
    ): ByteArray {
        val pwChars = password.toCharArray()
        return try {
            encrypt(plaintextUtf8.toByteArray(Charsets.UTF_8), pwChars, iterations)
        } finally {
            pwChars.fill('\u0000')
        }
    }

    fun encrypt(
        plaintextBytes: ByteArray,
        password: CharArray,
        iterations: Int = DEFAULT_ITERATIONS
    ): ByteArray {
        require(password.size >= MIN_PASSWORD_LENGTH) { "Password must be at least $MIN_PASSWORD_LENGTH characters" }
        require(plaintextBytes.size <= MAX_PAYLOAD_BYTES) { "Plaintext exceeds max size" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Iterations out of range" }

        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val nonce = ByteArray(NONCE_BYTES).also { secureRandom.nextBytes(it) }
        val key = derivePbkdf2Sha256(password, salt, iterations, 32)
        val out = ByteArray(HEADER_SIZE + plaintextBytes.size)
        var combined: ByteArray? = null

        try {
            System.arraycopy(MAGIC_V1, 0, out, 0, MAGIC_V1.size)
            writeLe32(out, 8, iterations)
            System.arraycopy(salt, 0, out, 12, SALT_BYTES)
            System.arraycopy(nonce, 0, out, 28, NONCE_BYTES)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(TAG_BYTES * 8, nonce)
            )
            // AAD = first 40 bytes of header (0..39)
            cipher.updateAAD(out, 0, AAD_SIZE)
            combined = cipher.doFinal(plaintextBytes)

            val ctLen = combined.size - TAG_BYTES
            check(ctLen == plaintextBytes.size) { "Unexpected AES-GCM output length" }

            // Split trailing 16-byte auth tag into header bytes 40..55
            System.arraycopy(combined, ctLen, out, 40, TAG_BYTES)
            writeLe32(out, 56, ctLen)
            System.arraycopy(combined, 0, out, HEADER_SIZE, ctLen)
            return out
        } finally {
            key.fill(0)
            salt.fill(0)
            nonce.fill(0)
            combined?.fill(0)
        }
    }

    fun decrypt(data: ByteArray, password: String): String? {
        val pwChars = password.toCharArray()
        return try {
            val plain = decryptToBytes(data, pwChars) ?: return null
            try {
                String(plain, Charsets.UTF_8)
            } finally {
                plain.fill(0)
            }
        } finally {
            pwChars.fill('\u0000')
        }
    }

    fun decryptToBytes(data: ByteArray, password: CharArray): ByteArray? {
        if (data.size < HEADER_SIZE || password.isEmpty()) return null
        if (!isLanpData(data)) return null

        val iterationsLong = readLeUInt32(data, 8)
        if (iterationsLong < MIN_ITERATIONS || iterationsLong > MAX_ITERATIONS) return null
        val iterations = iterationsLong.toInt()

        val ctLenLong = readLeUInt32(data, 56)
        if (ctLenLong > MAX_PAYLOAD_BYTES || HEADER_SIZE + ctLenLong != data.size.toLong()) return null
        val ctLen = ctLenLong.toInt()

        val salt = data.copyOfRange(12, 28)
        val nonce = data.copyOfRange(28, 40)
        val combined = ByteArray(ctLen + TAG_BYTES)
        // Reassemble ciphertext || tag(16B) for Java AES/GCM/NoPadding
        System.arraycopy(data, HEADER_SIZE, combined, 0, ctLen)
        System.arraycopy(data, 40, combined, ctLen, TAG_BYTES)

        val key = derivePbkdf2Sha256(password, salt, iterations, 32)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(TAG_BYTES * 8, nonce)
            )
            // Authenticate header bytes 0..39
            cipher.updateAAD(data, 0, AAD_SIZE)
            cipher.doFinal(combined)
        } catch (_: Exception) {
            null
        } finally {
            key.fill(0)
            salt.fill(0)
            nonce.fill(0)
            combined.fill(0)
        }
    }

    internal fun derivePbkdf2Sha256(
        password: CharArray,
        salt: ByteArray,
        iterations: Int,
        keyLengthBytes: Int
    ): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, keyLengthBytes * 8)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    internal fun writeLe32(dst: ByteArray, offset: Int, value: Int) {
        val bb = ByteBuffer.wrap(dst, offset, 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(value)
    }

    internal fun readLeUInt32(src: ByteArray, offset: Int): Long {
        val bb = ByteBuffer.wrap(src, offset, 4).order(ByteOrder.LITTLE_ENDIAN)
        return bb.int.toLong() and 0xFFFFFFFFL
    }
}
