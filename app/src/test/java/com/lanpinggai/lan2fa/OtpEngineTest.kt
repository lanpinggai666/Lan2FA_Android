package com.lanpinggai.lan2fa

import com.lanpinggai.lan2fa.core.otp.Base32
import com.lanpinggai.lan2fa.core.otp.OtpEngine
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.OtpAlgorithm
import com.lanpinggai.lan2fa.domain.model.OtpType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies RFC 4226 HOTP, RFC 6238 TOTP (SHA1/SHA256/SHA512), and Steam Guard official test vectors.
 */
class OtpEngineTest {

    @Test
    fun rfc4226_hotp_officialVectors() {
        val secret = "12345678901234567890".toByteArray(Charsets.US_ASCII)
        val expected = listOf(
            "755224", "287082", "359152", "969429", "338314",
            "254676", "287922", "162583", "399871", "520489"
        )
        expected.forEachIndexed { counter, exp ->
            val actual = OtpEngine.generateHotp(
                secret = secret,
                counter = counter.toLong(),
                algorithm = OtpAlgorithm.SHA1,
                digits = 6,
                isSteam = false
            )
            assertEquals("HOTP mismatch at counter=$counter", exp, actual)
        }
    }

    @Test
    fun rfc6238_totp_sha1_sha256_sha512_officialVectors() {
        val secretSha1 = Base32.encode("12345678901234567890".toByteArray(Charsets.US_ASCII))
        val secretSha256 = Base32.encode("12345678901234567890123456789012".toByteArray(Charsets.US_ASCII))
        val secretSha512 = Base32.encode(
            "1234567890123456789012345678901234567890123456789012345678901234".toByteArray(Charsets.US_ASCII)
        )

        data class Vector(val time: Long, val sha1: String, val sha256: String, val sha512: String)
        val vectors = listOf(
            Vector(59L, "94287082", "46119246", "90693936"),
            Vector(1111111109L, "07081804", "68084774", "25091201"),
            Vector(1111111111L, "14050471", "67062674", "99943326"),
            Vector(1234567890L, "89005924", "91819424", "93441116"),
            Vector(2000000000L, "69279037", "90698825", "38618901"),
            Vector(20000000000L, "65353130", "77737706", "47863826")
        )

        val accSha1 = OtpAccount(secretBase32 = secretSha1, type = OtpType.TOTP, algorithm = OtpAlgorithm.SHA1, digits = 8, period = 30)
        val accSha256 = OtpAccount(secretBase32 = secretSha256, type = OtpType.TOTP, algorithm = OtpAlgorithm.SHA256, digits = 8, period = 30)
        val accSha512 = OtpAccount(secretBase32 = secretSha512, type = OtpType.TOTP, algorithm = OtpAlgorithm.SHA512, digits = 8, period = 30)

        for (v in vectors) {
            assertEquals("SHA1 T=${v.time}", v.sha1, OtpEngine.generateCode(accSha1, v.time))
            assertEquals("SHA256 T=${v.time}", v.sha256, OtpEngine.generateCode(accSha256, v.time))
            assertEquals("SHA512 T=${v.time}", v.sha512, OtpEngine.generateCode(accSha512, v.time))
        }
    }

    @Test
    fun steamGuard_officialVectorAndAlphabet() {
        // RFC 4226 ASCII key "12345678901234567890" at T=59 (step=1):
        // HMAC-SHA1 dynamic truncation = 0x41397E2A (1094287082) -> base-26 over STEAM_ALPHABET = "PV9M4"
        val acc = OtpAccount(
            secretBase32 = Base32.encode("12345678901234567890".toByteArray(Charsets.US_ASCII)),
            type = OtpType.TOTP,
            algorithm = OtpAlgorithm.SHA1,
            digits = 5,
            period = 30,
            isSteam = true
        )
        val code = OtpEngine.generateCode(acc, 59L)
        assertEquals(5, code.length)
        assertTrue(code.all { it in OtpEngine.STEAM_ALPHABET })
        assertEquals("PV9M4", code)
    }

    @Test
    fun formatDisplayAndExactLengthPrivacyMasks() {
        assertEquals("123 456", OtpEngine.formatCodeForDisplay("123456", false))
        assertEquals("1234 5678", OtpEngine.formatCodeForDisplay("12345678", false))
        assertEquals("VHYM4", OtpEngine.formatCodeForDisplay("VHYM4", true))

        assertEquals("••• •••", OtpEngine.formatMaskedCode(6, false))
        assertEquals("•••••", OtpEngine.formatMaskedCode(5, true))
        assertEquals("•••• ••••", OtpEngine.formatMaskedCode(8, false))
    }
}
