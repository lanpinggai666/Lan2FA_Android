package com.lanpinggai.lan2fa.core.crypto

import java.security.SecureRandom

/**
 * App Lock password hasher matching Lan2FA Windows SecurityService:
 * PBKDF2-HMAC-SHA256, 200,000 iterations, 16-byte random salt, 32-byte derived hash,
 * constant-time comparison. Never stores plaintext passwords.
 */
object PasswordHasher {
    const val PBKDF2_ITERATIONS = 200_000
    const val SALT_BYTES = 16
    const val HASH_BYTES = 32
    const val MIN_PASSWORD_LENGTH = 4

    private val secureRandom = SecureRandom()

    data class PasswordHash(
        val saltHex: String,
        val hashHex: String
    )

    fun hashPassword(password: CharArray): PasswordHash? {
        if (password.size < MIN_PASSWORD_LENGTH) return null
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val derived = LanpCrypto.derivePbkdf2Sha256(password, salt, PBKDF2_ITERATIONS, HASH_BYTES)
        return try {
            PasswordHash(
                saltHex = PkceUtils.bytesToHexLower(salt),
                hashHex = PkceUtils.bytesToHexLower(derived)
            )
        } finally {
            salt.fill(0)
            derived.fill(0)
        }
    }

    fun hashPassword(password: String): PasswordHash? {
        val chars = password.toCharArray()
        return try {
            hashPassword(chars)
        } finally {
            chars.fill('\u0000')
        }
    }

    fun verifyPassword(password: CharArray, saltHex: String, expectedHashHex: String): Boolean {
        if (password.isEmpty()) return false
        val salt = hexToBytes(saltHex, SALT_BYTES) ?: return false
        val expected = hexToBytes(expectedHashHex, HASH_BYTES) ?: run {
            salt.fill(0)
            return false
        }
        val derived = LanpCrypto.derivePbkdf2Sha256(password, salt, PBKDF2_ITERATIONS, HASH_BYTES)
        return try {
            PkceUtils.constantTimeEquals(derived, expected)
        } finally {
            salt.fill(0)
            expected.fill(0)
            derived.fill(0)
        }
    }

    fun verifyPassword(password: String, saltHex: String, expectedHashHex: String): Boolean {
        val chars = password.toCharArray()
        return try {
            verifyPassword(chars, saltHex, expectedHashHex)
        } finally {
            chars.fill('\u0000')
        }
    }

    private fun hexToBytes(hex: String, expectedBytes: Int): ByteArray? {
        if (hex.length != expectedBytes * 2) return null
        val out = ByteArray(expectedBytes)
        for (i in 0 until expectedBytes) {
            val hi = hexDigit(hex[i * 2])
            val lo = hexDigit(hex[i * 2 + 1])
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}
