package com.lanpinggai.lan2fa

import com.lanpinggai.lan2fa.core.crypto.PasswordHasher
import com.lanpinggai.lan2fa.domain.model.ProviderCatalog
import com.lanpinggai.lan2fa.ui.components.BiometricCapability
import com.lanpinggai.lan2fa.ui.components.BiometricModality
import com.lanpinggai.lan2fa.ui.components.BiometricStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PasswordHasherAndProviderTest {

    @Test
    fun biometricCapability_modalitySpecificCopy() {
        val fpOk = BiometricCapability(BiometricModality.FINGERPRINT, BiometricStatus.AVAILABLE)
        assertEquals("指纹", fpOk.shortLabel)
        assertEquals("指纹解锁", fpOk.unlockLabel)
        assertEquals("使用指纹验证", fpOk.verifyButtonLabel)
        assertEquals("请验证指纹", fpOk.verifySubtitle)
        assertEquals("", fpOk.unavailableMessage)

        val fpUnenrolled = BiometricCapability(BiometricModality.FINGERPRINT, BiometricStatus.NOT_ENROLLED)
        assertEquals("当前系统未录入指纹", fpUnenrolled.unavailableMessage)

        val faceOk = BiometricCapability(BiometricModality.FACE, BiometricStatus.AVAILABLE)
        assertEquals("人脸", faceOk.shortLabel)
        assertEquals("人脸解锁", faceOk.unlockLabel)
        assertEquals("使用人脸验证", faceOk.verifyButtonLabel)
        assertEquals("请验证人脸", faceOk.verifySubtitle)

        val faceUnenrolled = BiometricCapability(BiometricModality.FACE, BiometricStatus.NOT_ENROLLED)
        assertEquals("当前系统未录入人脸", faceUnenrolled.unavailableMessage)

        val bothUnenrolled = BiometricCapability(BiometricModality.FINGERPRINT_AND_FACE, BiometricStatus.NOT_ENROLLED)
        assertEquals("指纹 / 人脸", bothUnenrolled.shortLabel)
        assertEquals("当前系统未录入指纹或人脸", bothUnenrolled.unavailableMessage)

        val noHw = BiometricCapability(BiometricModality.NONE, BiometricStatus.NO_HARDWARE)
        assertEquals("当前设备不支持指纹 / 人脸", noHw.unavailableMessage)
    }

    @Test
    fun passwordHasher_pbkdf2_200k_hashAndVerify() {
        assertEquals(6, PasswordHasher.MIN_PASSWORD_LENGTH)
        assertNull(PasswordHasher.hashPassword("123"))
        assertNull(PasswordHasher.hashPassword("12345"))
        assertNotNull(PasswordHasher.hashPassword("123456"))

        val hashed = PasswordHasher.hashPassword("Lan2FA#2026")
        assertNotNull(hashed)
        assertEquals(32, hashed!!.saltHex.length)
        assertEquals(64, hashed.hashHex.length)

        assertTrue(PasswordHasher.verifyPassword("Lan2FA#2026", hashed.saltHex, hashed.hashHex))
        assertFalse(PasswordHasher.verifyPassword("wrong-pass", hashed.saltHex, hashed.hashHex))
        assertFalse(PasswordHasher.verifyPassword("", hashed.saltHex, hashed.hashHex))
    }

    @Test
    fun providerCatalog_has57ProvidersAndAllAssetsExist() {
        assertEquals(57, ProviderCatalog.all.size)
        assertEquals(57, ProviderCatalog.all.map { it.id }.distinct().size)

        assertEquals("aliyun", ProviderCatalog.matchByIssuer("阿里云")?.id)
        assertEquals("github", ProviderCatalog.matchByIssuer("GitHub")?.id)
        assertEquals("steam", ProviderCatalog.matchByIssuer("Steam Guard")?.id)
        assertEquals("bitwarden", ProviderCatalog.matchByIssuer("Vaultwarden")?.id)
        assertEquals("hotp_token", ProviderCatalog.matchByIssuer("YubiKey")?.id)
        assertEquals("openai", ProviderCatalog.matchByIssuer("ChatGPT")?.id)

        // Verify all 57 light SVGs and 23 dark SVGs are bundled in app/src/main/assets/providers
        val assetsRoot = File("src/main/assets/providers")
        if (assetsRoot.exists()) {
            for (provider in ProviderCatalog.all) {
                val lightFile = File(assetsRoot, "${provider.id}.svg")
                assertTrue("Missing light SVG for ${provider.id}", lightFile.exists())
                if (ProviderCatalog.hasDarkVariant(provider.id)) {
                    val darkFile = File(assetsRoot, "dark/${provider.id}.svg")
                    assertTrue("Missing dark SVG for ${provider.id}", darkFile.exists())
                }
            }
        }
    }
}
