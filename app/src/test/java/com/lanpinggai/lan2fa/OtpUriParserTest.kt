package com.lanpinggai.lan2fa

import com.lanpinggai.lan2fa.core.otp.OtpUriParser
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.OtpAlgorithm
import com.lanpinggai.lan2fa.domain.model.OtpType
import com.lanpinggai.lan2fa.domain.model.SyncLockMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies otpauth://, steam://, Google Authenticator otpauth-migration:// Protobuf roundtrip,
 * and Lan2FA / Aegis / 2FAS JSON parsing.
 */
class OtpUriParserTest {

    @Test
    fun parseAndBuildOtpAuthAndSteamUris() {
        val totp = OtpUriParser.parseOtpAuthUri(
            "otpauth://totp/GitHub:alice%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=GitHub&algorithm=SHA256&digits=8&period=60"
        )
        assertNotNull(totp)
        assertEquals("GitHub", totp!!.issuer)
        assertEquals("alice@example.com", totp.account)
        assertEquals("JBSWY3DPEHPK3PXP", totp.secretBase32)
        assertEquals(OtpType.TOTP, totp.type)
        assertEquals(OtpAlgorithm.SHA256, totp.algorithm)
        assertEquals(8, totp.digits)
        assertEquals(60, totp.period)

        val rebuilt = OtpUriParser.buildOtpAuthUri(totp)
        val reparsed = OtpUriParser.parseOtpAuthUri(rebuilt)
        assertNotNull(reparsed)
        assertEquals(totp.dedupKey(), reparsed!!.dedupKey())

        val steam = OtpUriParser.parseOtpAuthUri("steam://JBSWY3DPEHPK3PXP")
        assertNotNull(steam)
        assertTrue(steam!!.isSteam)
        assertEquals(5, steam.digits)
        assertEquals("Steam", steam.issuer)
    }

    @Test
    fun googleAuthenticatorMigrationProtobuf_encodeDecodeRoundtrip() {
        val originals = listOf(
            OtpAccount(
                issuer = "GitHub",
                account = "alice@example.com",
                secretBase32 = "JBSWY3DPEHPK3PXP",
                type = OtpType.TOTP,
                algorithm = OtpAlgorithm.SHA1,
                digits = 6
            ),
            OtpAccount(
                issuer = "阿里云",
                account = "ops@lanpinggai.top",
                secretBase32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
                type = OtpType.TOTP,
                algorithm = OtpAlgorithm.SHA256,
                digits = 8
            ),
            OtpAccount(
                issuer = "YubiKey",
                account = "hardware-1",
                secretBase32 = "KRSXG5CTMVRXEZLU",
                type = OtpType.HOTP,
                algorithm = OtpAlgorithm.SHA512,
                digits = 6,
                counter = 42L
            )
        )

        val uri = OtpUriParser.buildGoogleMigrationUri(originals)
        assertTrue(uri.startsWith("otpauth-migration://offline?data="))

        val decoded = OtpUriParser.parseGoogleMigrationUri(uri)
        assertEquals(3, decoded.size)

        assertEquals("GitHub", decoded[0].issuer)
        assertEquals("alice@example.com", decoded[0].account)
        assertEquals("JBSWY3DPEHPK3PXP", decoded[0].secretBase32)
        assertEquals(OtpType.TOTP, decoded[0].type)
        assertEquals(OtpAlgorithm.SHA1, decoded[0].algorithm)
        assertEquals(6, decoded[0].digits)

        assertEquals("阿里云", decoded[1].issuer)
        assertEquals("ops@lanpinggai.top", decoded[1].account)
        assertEquals(OtpAlgorithm.SHA256, decoded[1].algorithm)
        assertEquals(8, decoded[1].digits)

        assertEquals("YubiKey", decoded[2].issuer)
        assertEquals(OtpType.HOTP, decoded[2].type)
        assertEquals(OtpAlgorithm.SHA512, decoded[2].algorithm)
        assertEquals(42L, decoded[2].counter)
    }

    @Test
    fun parseAegisAnd2FasAndLan2faJsonAndMixedText() {
        val aegisJson = """
            {
              "db": {
                "entries": [
                  {
                    "type": "totp",
                    "name": "bob@corp.io",
                    "issuer": "Cloudflare",
                    "info": { "secret": "JBSWY3DPEHPK3PXP", "algo": "SHA1", "digits": 6, "period": 30 }
                  }
                ]
              }
            }
        """.trimIndent()
        val aegisAccounts = OtpUriParser.parseAnyText(aegisJson)
        assertEquals(1, aegisAccounts.size)
        assertEquals("Cloudflare", aegisAccounts[0].issuer)
        assertEquals("bob@corp.io", aegisAccounts[0].account)

        val twoFasJson = """
            {
              "services": [
                {
                  "name": "Discord",
                  "secret": "KRSXG5CTMVRXEZLU",
                  "otp": { "account": "gamer#0001", "tokenType": "TOTP", "algorithm": "SHA1", "digits": 6, "period": 30 }
                }
              ]
            }
        """.trimIndent()
        val twoFasAccounts = OtpUriParser.parseAnyText(twoFasJson)
        assertEquals(1, twoFasAccounts.size)
        assertEquals("Discord", twoFasAccounts[0].issuer)
        assertEquals("gamer#0001", twoFasAccounts[0].account)

        val lanJson = OtpUriParser.exportVaultBundleToJson(
            accounts = aegisAccounts,
            tombstones = emptyList(),
            lockMode = SyncLockMode.SYNC_PASSWORD
        )
        val bundle = OtpUriParser.parseVaultBundleJson(lanJson)
        assertNotNull(bundle)
        assertEquals(SyncLockMode.SYNC_PASSWORD, bundle!!.lockMode)
        assertEquals(1, bundle.accounts.size)
    }
}
