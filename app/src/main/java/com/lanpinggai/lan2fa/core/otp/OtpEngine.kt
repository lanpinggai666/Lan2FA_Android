package com.lanpinggai.lan2fa.core.otp

import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.OtpAlgorithm
import com.lanpinggai.lan2fa.domain.model.OtpType
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Pure local OTP algorithm engine using javax.crypto.Mac with zero network dependency.
 * Implements RFC 4226 (HOTP), RFC 6238 (TOTP: SHA1/SHA256/SHA512), and Steam Guard (5-char custom alphabet).
 */
object OtpEngine {
    const val STEAM_ALPHABET = "23456789BCDFGHJKMNPQRTVWXY"
    private const val STEAM_ALPHABET_LEN = 26

    private val POW10 = longArrayOf(
        1L, 10L, 100L, 1_000L, 10_000L, 100_000L,
        1_000_000L, 10_000_000L, 100_000_000L, 1_000_000_000L, 10_000_000_000L
    )

    fun generateHotp(
        secret: ByteArray,
        counter: Long,
        algorithm: OtpAlgorithm = OtpAlgorithm.SHA1,
        digits: Int = 6,
        isSteam: Boolean = false
    ): String {
        if (secret.isEmpty()) return ""

        val counterBytes = ByteArray(8)
        var c = counter
        for (i in 7 downTo 0) {
            counterBytes[i] = (c and 0xFFL).toByte()
            c = c ushr 8
        }

        val hmac = computeHmac(algorithm, secret, counterBytes)
        if (hmac.size < 20) return ""

        val offset = hmac[hmac.lastIndex].toInt() and 0x0F
        if (offset + 4 > hmac.size) return ""

        var binary: Long =
            (((hmac[offset].toInt() and 0x7F).toLong()) shl 24) or
            (((hmac[offset + 1].toInt() and 0xFF).toLong()) shl 16) or
            (((hmac[offset + 2].toInt() and 0xFF).toLong()) shl 8) or
            (hmac[offset + 3].toInt() and 0xFF).toLong()

        if (isSteam) {
            val chars = CharArray(5)
            for (i in 0 until 5) {
                chars[i] = STEAM_ALPHABET[(binary % STEAM_ALPHABET_LEN).toInt()]
                binary /= STEAM_ALPHABET_LEN
            }
            return String(chars)
        }

        val clampedDigits = digits.coerceIn(4, 10)
        var otp = binary % POW10[clampedDigits]
        val chars = CharArray(clampedDigits)
        for (i in clampedDigits - 1 downTo 0) {
            chars[i] = ('0'.code + (otp % 10L).toInt()).toChar()
            otp /= 10L
        }
        return String(chars)
    }

    fun generateTotp(
        account: OtpAccount,
        unixTimeSeconds: Long = System.currentTimeMillis() / 1000L,
        stepOffset: Int = 0
    ): String {
        val secret = Base32.decode(account.secretBase32) ?: return ""
        return try {
            val period = if (account.period > 0) account.period else 30
            val step = (Math.floorDiv(unixTimeSeconds, period.toLong()) + stepOffset).coerceAtLeast(0L)
            generateHotp(
                secret = secret,
                counter = step,
                algorithm = account.algorithm,
                digits = account.digits,
                isSteam = account.isSteam
            )
        } finally {
            secret.fill(0)
        }
    }

    fun generateCode(
        account: OtpAccount,
        unixTimeSeconds: Long = System.currentTimeMillis() / 1000L
    ): String {
        if (account.type == OtpType.HOTP) {
            val secret = Base32.decode(account.secretBase32) ?: return ""
            return try {
                generateHotp(
                    secret = secret,
                    counter = account.counter,
                    algorithm = account.algorithm,
                    digits = account.digits,
                    isSteam = account.isSteam
                )
            } finally {
                secret.fill(0)
            }
        }
        return generateTotp(account, unixTimeSeconds, 0)
    }

    fun generateNextCode(
        account: OtpAccount,
        unixTimeSeconds: Long = System.currentTimeMillis() / 1000L
    ): String {
        if (account.type == OtpType.HOTP) {
            val secret = Base32.decode(account.secretBase32) ?: return ""
            return try {
                generateHotp(
                    secret = secret,
                    counter = account.counter + 1L,
                    algorithm = account.algorithm,
                    digits = account.digits,
                    isSteam = account.isSteam
                )
            } finally {
                secret.fill(0)
            }
        }
        return generateTotp(account, unixTimeSeconds, 1)
    }

    fun formatCodeForDisplay(rawCode: String, isSteam: Boolean): String {
        if (isSteam || rawCode.length <= 5) return rawCode
        return when (rawCode.length) {
            6 -> "${rawCode.substring(0, 3)} ${rawCode.substring(3)}"
            7 -> "${rawCode.substring(0, 3)} ${rawCode.substring(3)}"
            8 -> "${rawCode.substring(0, 4)} ${rawCode.substring(4)}"
            else -> rawCode.chunked(3).joinToString(" ")
        }
    }

    /**
     * Exact digit-count privacy mask:
     * 5-char Steam -> "•••••", 6-digit -> "••• •••", 7-digit -> "••• ••••", 8-digit -> "•••• ••••".
     */
    fun formatMaskedCode(digits: Int, isSteam: Boolean): String {
        val len = if (isSteam) 5 else digits.coerceIn(4, 10)
        val raw = "•".repeat(len)
        return formatCodeForDisplay(raw, isSteam)
    }

    fun getRemainingSeconds(period: Int, unixTimeMillis: Long = System.currentTimeMillis()): Double {
        val p = if (period > 0) period.toDouble() else 30.0
        val seconds = unixTimeMillis / 1000.0
        var elapsed = seconds % p
        if (elapsed < 0.0) elapsed += p
        val remaining = p - elapsed
        return if (remaining <= 0.0) p else remaining
    }

    fun getCurrentTotpStep(period: Int, unixTimeMillis: Long = System.currentTimeMillis()): Long {
        val p = if (period > 0) period.toLong() else 30L
        return Math.floorDiv(unixTimeMillis / 1000L, p)
    }

    private fun computeHmac(algorithm: OtpAlgorithm, key: ByteArray, message: ByteArray): ByteArray {
        val jcaName = when (algorithm) {
            OtpAlgorithm.SHA1 -> "HmacSHA1"
            OtpAlgorithm.SHA256 -> "HmacSHA256"
            OtpAlgorithm.SHA512 -> "HmacSHA512"
        }
        val mac = Mac.getInstance(jcaName)
        mac.init(SecretKeySpec(key, jcaName))
        return mac.doFinal(message)
    }
}
