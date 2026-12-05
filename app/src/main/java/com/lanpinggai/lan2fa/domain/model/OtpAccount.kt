package com.lanpinggai.lan2fa.domain.model

import com.lanpinggai.lan2fa.core.otp.Base32
import kotlinx.serialization.Serializable
import java.util.UUID

enum class OtpType(val wireOrdinal: Int, val wireName: String) {
    TOTP(0, "totp"),
    HOTP(1, "hotp");

    companion object {
        fun fromWire(value: String?): OtpType =
            if (value.equals("hotp", ignoreCase = true)) HOTP else TOTP
    }
}

enum class OtpAlgorithm(val wireOrdinal: Int, val wireName: String) {
    SHA1(0, "SHA1"),
    SHA256(1, "SHA256"),
    SHA512(2, "SHA512");

    companion object {
        fun fromWire(value: String?): OtpAlgorithm {
            val clean = value.orEmpty()
                .filter { it != '-' && it != '_' && it != ' ' }
                .uppercase()
            return when (clean) {
                "SHA256" -> SHA256
                "SHA512" -> SHA512
                else -> SHA1
            }
        }
    }
}

data class OtpAccount(
    val id: String = UUID.randomUUID().toString(),
    val issuer: String = "",
    val account: String = "",
    val secretBase32: String = "",
    val type: OtpType = OtpType.TOTP,
    val algorithm: OtpAlgorithm = OtpAlgorithm.SHA1,
    val digits: Int = 6,
    val period: Int = 30,
    val counter: Long = 0L,
    val isSteam: Boolean = false,
    val isFavorite: Boolean = false,
    val group: String = "",
    val colorHex: String = "#0078D4",
    val iconType: String = "",       // "", "builtin", "local", "remote"
    val iconValue: String = "",      // builtin provider id or cached icon filename
    val iconSourceUrl: String = "",  // optional original remote URL/domain
    val createdAt: Long = System.currentTimeMillis() / 1000L,
    val updatedAt: Long = createdAt
) {
    val displayTitle: String
        get() = issuer.ifBlank { account.ifBlank { "未命名" } }

    val displaySubtitle: String
        get() = if (issuer.isNotBlank() && account.isNotBlank()) account else ""

    val effectiveUpdatedAt: Long
        get() = if (updatedAt > 0L) updatedAt else createdAt

    /**
     * Exact DedupKey aligned with Windows OtpAccount::DedupKey() and Web deduplication:
     * normalizedSecret|typeOrdinal|algoOrdinal|digits|period|isSteam(1/0)
     */
    fun dedupKey(): String {
        val normSecret = Base32.normalize(secretBase32)
        return "$normSecret|${type.wireOrdinal}|${algorithm.wireOrdinal}|$digits|$period|${if (isSteam) "1" else "0"}"
    }

    /**
     * Resolves the effective built-in provider id either explicitly configured or matched by issuer/title.
     */
    fun resolvedBuiltinProviderId(): String? {
        if (iconType == "builtin" && iconValue.isNotBlank()) return iconValue.lowercase()
        if (iconType == "local" || iconType == "remote") return null
        return ProviderCatalog.matchByIssuer(issuer.ifBlank { account })?.id
    }
}

@Serializable
data class DeletedAccountTombstone(
    val id: String,
    val deletedAt: Long
)

object AccentColorPicker {
    private val palette = listOf(
        "#0078D4", // Lan2FA Blue
        "#008272", // Teal
        "#5C2D91", // Purple
        "#C239B3", // Magenta
        "#CA5010", // Orange
        "#107C10", // Green
        "#038387", // Cyan
        "#8764B8", // Iris
        "#D13438", // Crimson
        "#4F6BED"  // Indigo
    )

    fun pickDefaultAccentHex(seed: String): String {
        ProviderCatalog.matchByIssuer(seed)?.let { provider ->
            if (provider.brandColorHex.isNotBlank()) return provider.brandColorHex
        }
        val lower = seed.lowercase()
        var hash = 2166136261u
        for (b in lower.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toUInt() and 0xFFu)
            hash *= 16777619u
        }
        val index = (hash % palette.size.toUInt()).toInt()
        return palette[index]
    }
}
