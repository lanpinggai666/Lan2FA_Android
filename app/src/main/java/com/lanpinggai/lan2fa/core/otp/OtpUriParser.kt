package com.lanpinggai.lan2fa.core.otp

import com.lanpinggai.lan2fa.domain.model.AccentColorPicker
import com.lanpinggai.lan2fa.domain.model.DeletedAccountTombstone
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.OtpAlgorithm
import com.lanpinggai.lan2fa.domain.model.OtpType
import com.lanpinggai.lan2fa.domain.model.SyncLockMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID

data class VaultBundle(
    val accounts: List<OtpAccount>,
    val tombstones: List<DeletedAccountTombstone>,
    val lockMode: SyncLockMode
)

/**
 * Full URI, Google Authenticator Protobuf migration, multi-format JSON (Lan2FA / Aegis / 2FAS),
 * and canonical Lan2FA vault bundle serializer/parser.
 * 100% compatible with Lan2FA Windows OtpUriParser.cpp and Lan2FA Web.
 */
object OtpUriParser {
    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun urlDecode(input: String, plusAsSpace: Boolean = false): String {
        val sb = StringBuilder(input.length)
        var i = 0
        val bytes = ByteArrayOutputStream()
        fun flushBytes() {
            if (bytes.size() > 0) {
                sb.append(String(bytes.toByteArray(), Charsets.UTF_8))
                bytes.reset()
            }
        }
        while (i < input.length) {
            val c = input[i]
            if (c == '%' && i + 2 < input.length) {
                val h1 = hexVal(input[i + 1])
                val h2 = hexVal(input[i + 2])
                if (h1 >= 0 && h2 >= 0) {
                    bytes.write((h1 shl 4) or h2)
                    i += 3
                    continue
                }
            }
            flushBytes()
            sb.append(if (c == '+' && plusAsSpace) ' ' else c)
            i++
        }
        flushBytes()
        return sb.toString()
    }

    fun urlEncode(input: String): String {
        return URLEncoder.encode(input, "UTF-8")
            .replace("+", "%20")
            .replace("%7E", "~")
    }

    fun base64DecodeFlexible(input: String): ByteArray? {
        val cleaned = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                '=', '\r', '\n', '\t' -> continue
                ' ', '-' -> cleaned.append('+')
                '_' -> cleaned.append('/')
                else -> cleaned.append(ch)
            }
        }
        while (cleaned.length % 4 != 0) cleaned.append('=')
        return try {
            Base64.getDecoder().decode(cleaned.toString())
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun parseOtpAuthUri(rawUri: String): OtpAccount? {
        val uri = rawUri.trim()
        val lower = uri.lowercase()

        // Handle steam://SECRET shorthand
        if (lower.startsWith("steam://")) {
            val secret = uri.substring(8)
            if (!Base32.isValid(secret)) return null
            val now = System.currentTimeMillis() / 1000L
            return OtpAccount(
                id = UUID.randomUUID().toString(),
                issuer = "Steam",
                account = "Steam Guard",
                secretBase32 = Base32.normalize(secret),
                type = OtpType.TOTP,
                algorithm = OtpAlgorithm.SHA1,
                digits = 5,
                period = 30,
                isSteam = true,
                colorHex = AccentColorPicker.pickDefaultAccentHex("Steam"),
                createdAt = now,
                updatedAt = now
            )
        }

        if (!lower.startsWith("otpauth://")) return null

        val restStart = 10
        val slashPos = uri.indexOf('/', restStart)
        if (slashPos < 0) return null

        val typeToken = uri.substring(restStart, slashPos).lowercase()
        val otpType: OtpType
        var isSteam = false
        when (typeToken) {
            "totp" -> otpType = OtpType.TOTP
            "hotp" -> otpType = OtpType.HOTP
            "steam" -> {
                otpType = OtpType.TOTP
                isSteam = true
            }
            else -> return null
        }

        val qPos = uri.indexOf('?', slashPos + 1)
        val rawLabel = if (qPos < 0) uri.substring(slashPos + 1) else uri.substring(slashPos + 1, qPos)
        val query = if (qPos < 0) "" else uri.substring(qPos + 1)

        val decodedLabel = urlDecode(rawLabel, plusAsSpace = false)
        var labelIssuer = ""
        var labelName = decodedLabel
        val colonPos = decodedLabel.indexOf(':')
        if (colonPos >= 0) {
            labelIssuer = decodedLabel.substring(0, colonPos).trim()
            labelName = decodedLabel.substring(colonPos + 1).trim()
        }

        val params = LinkedHashMap<String, String>()
        if (query.isNotEmpty()) {
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val k = urlDecode(pair.substring(0, eq), plusAsSpace = true).lowercase()
                    val v = urlDecode(pair.substring(eq + 1), plusAsSpace = true)
                    params[k] = v
                }
            }
        }

        val secretRaw = params["secret"] ?: return null
        if (!Base32.isValid(secretRaw)) return null

        if (params["encoder"]?.equals("steam", ignoreCase = true) == true) {
            isSteam = true
        }

        val algorithm = OtpAlgorithm.fromWire(params["algorithm"])
        val digits = if (isSteam) {
            5
        } else {
            params["digits"]?.toIntOrNull()?.takeIf { it in 4..10 } ?: 6
        }
        val period = params["period"]?.toIntOrNull()?.takeIf { it in 1..3600 } ?: 30
        val counter = params["counter"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

        val issuerParam = params["issuer"]?.trim().orEmpty()
        var issuer = issuerParam.ifEmpty { labelIssuer }
        if (issuer.isEmpty() && isSteam) issuer = "Steam"

        val now = System.currentTimeMillis() / 1000L
        val title = issuer.ifBlank { labelName.ifBlank { "未命名" } }
        return OtpAccount(
            id = UUID.randomUUID().toString(),
            issuer = issuer,
            account = labelName,
            secretBase32 = Base32.normalize(secretRaw),
            type = otpType,
            algorithm = algorithm,
            digits = digits,
            period = period,
            counter = counter,
            isSteam = isSteam,
            colorHex = AccentColorPicker.pickDefaultAccentHex(title),
            createdAt = now,
            updatedAt = now
        )
    }

    fun buildOtpAuthUri(acc: OtpAccount): String {
        val typeStr = if (acc.type == OtpType.HOTP) "hotp" else "totp"
        val label = when {
            acc.issuer.isNotBlank() && acc.account.isNotBlank() ->
                "${urlEncode(acc.issuer)}:${urlEncode(acc.account)}"
            acc.issuer.isNotBlank() -> urlEncode(acc.issuer)
            else -> urlEncode(acc.account.ifBlank { "Account" })
        }

        val sb = StringBuilder()
        sb.append("otpauth://").append(typeStr).append("/").append(label)
        sb.append("?secret=").append(Base32.normalize(acc.secretBase32))
        if (acc.issuer.isNotBlank()) sb.append("&issuer=").append(urlEncode(acc.issuer))
        if (acc.algorithm != OtpAlgorithm.SHA1) sb.append("&algorithm=").append(acc.algorithm.wireName)
        if (acc.isSteam) {
            sb.append("&digits=5&encoder=steam")
        } else if (acc.digits != 6) {
            sb.append("&digits=").append(acc.digits)
        }
        if (acc.type == OtpType.TOTP && acc.period != 30) {
            sb.append("&period=").append(acc.period)
        }
        if (acc.type == OtpType.HOTP) {
            sb.append("&counter=").append(acc.counter)
        }
        return sb.toString()
    }

    /**
     * Decodes Google Authenticator `otpauth-migration://offline?data=...` Protobuf payload.
     */
    fun parseGoogleMigrationUri(rawUri: String): List<OtpAccount> {
        val uri = rawUri.trim()
        if (!uri.lowercase().startsWith("otpauth-migration://")) return emptyList()

        val qPos = uri.indexOf('?')
        if (qPos < 0) return emptyList()

        var encodedData = ""
        for (pair in uri.substring(qPos + 1).split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0 && pair.substring(0, eq).equals("data", ignoreCase = true)) {
                encodedData = urlDecode(pair.substring(eq + 1), plusAsSpace = false)
                break
            }
        }
        if (encodedData.isEmpty()) return emptyList()

        val payloadBytes = base64DecodeFlexible(encodedData) ?: return emptyList()
        if (payloadBytes.isEmpty()) return emptyList()

        val results = mutableListOf<OtpAccount>()
        val root = ProtoReader(payloadBytes)
        val now = System.currentTimeMillis() / 1000L

        while (!root.eof) {
            val tag = root.readVarint() ?: break
            val fieldNum = (tag ushr 3).toInt()
            val wireType = (tag and 0x07L).toInt()

            if (fieldNum == 1 && wireType == 2) {
                val msgBytes = root.readLengthDelimited() ?: break
                val sub = ProtoReader(msgBytes)
                var secretBytes: ByteArray? = null
                var name = ""
                var issuer = ""
                var algorithm = OtpAlgorithm.SHA1
                var digits = 6
                var type = OtpType.TOTP
                var counter = 0L

                while (!sub.eof) {
                    val subTag = sub.readVarint() ?: break
                    val sf = (subTag ushr 3).toInt()
                    val sw = (subTag and 0x07L).toInt()
                    when {
                        sf == 1 && sw == 2 -> secretBytes = sub.readLengthDelimited() ?: break
                        sf == 2 && sw == 2 -> name = String(sub.readLengthDelimited() ?: break, Charsets.UTF_8)
                        sf == 3 && sw == 2 -> issuer = String(sub.readLengthDelimited() ?: break, Charsets.UTF_8)
                        sf == 4 && sw == 0 -> {
                            algorithm = when (sub.readVarint() ?: break) {
                                2L -> OtpAlgorithm.SHA256
                                3L -> OtpAlgorithm.SHA512
                                else -> OtpAlgorithm.SHA1
                            }
                        }
                        sf == 5 && sw == 0 -> {
                            digits = if ((sub.readVarint() ?: break) == 2L) 8 else 6
                        }
                        sf == 6 && sw == 0 -> {
                            type = if ((sub.readVarint() ?: break) == 1L) OtpType.HOTP else OtpType.TOTP
                        }
                        sf == 7 && sw == 0 -> {
                            counter = sub.readVarint() ?: break
                        }
                        else -> if (!sub.skipField(sw)) break
                    }
                }

                if (secretBytes != null && secretBytes.isNotEmpty()) {
                    val secretB32 = Base32.encode(secretBytes, padding = false)
                    secretBytes.fill(0)
                    if (issuer.isEmpty()) {
                        val colon = name.indexOf(':')
                        if (colon >= 0) {
                            issuer = name.substring(0, colon).trim()
                            name = name.substring(colon + 1).trim()
                        }
                    }
                    val title = issuer.ifBlank { name.ifBlank { "未命名" } }
                    results.add(
                        OtpAccount(
                            id = UUID.randomUUID().toString(),
                            issuer = issuer,
                            account = name,
                            secretBase32 = secretB32,
                            type = type,
                            algorithm = algorithm,
                            digits = digits,
                            period = 30,
                            counter = counter,
                            isSteam = false,
                            colorHex = AccentColorPicker.pickDefaultAccentHex(title),
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                }
            } else {
                if (!root.skipField(wireType)) break
            }
        }
        return results
    }

    /**
     * Encodes accounts into Google Authenticator `otpauth-migration://offline?data=...` Protobuf URI.
     */
    fun buildGoogleMigrationUri(accounts: List<OtpAccount>): String {
        val root = ByteArrayOutputStream()
        for (acc in accounts) {
            val secret = Base32.decode(acc.secretBase32) ?: continue
            val entry = ByteArrayOutputStream()
            writeBytesField(entry, 1, secret)
            secret.fill(0)
            if (acc.account.isNotEmpty()) {
                writeBytesField(entry, 2, acc.account.toByteArray(Charsets.UTF_8))
            }
            if (acc.issuer.isNotEmpty()) {
                writeBytesField(entry, 3, acc.issuer.toByteArray(Charsets.UTF_8))
            }
            val algoVal = when (acc.algorithm) {
                OtpAlgorithm.SHA256 -> 2L
                OtpAlgorithm.SHA512 -> 3L
                OtpAlgorithm.SHA1 -> 1L
            }
            writeTag(entry, 4, 0)
            writeVarint(entry, algoVal)

            val digitVal = if (acc.digits == 8) 2L else 1L
            writeTag(entry, 5, 0)
            writeVarint(entry, digitVal)

            val typeVal = if (acc.type == OtpType.HOTP) 1L else 2L
            writeTag(entry, 6, 0)
            writeVarint(entry, typeVal)

            if (acc.type == OtpType.HOTP && acc.counter > 0L) {
                writeTag(entry, 7, 0)
                writeVarint(entry, acc.counter)
            }

            writeBytesField(root, 1, entry.toByteArray())
        }

        // version = 1, batch_size = 1, batch_index = 0
        writeTag(root, 2, 0); writeVarint(root, 1L)
        writeTag(root, 3, 0); writeVarint(root, 1L)
        writeTag(root, 4, 0); writeVarint(root, 0L)

        val b64 = Base64.getEncoder().encodeToString(root.toByteArray())
        return "otpauth-migration://offline?data=${urlEncode(b64)}"
    }

    /**
     * Parses Lan2FA, Aegis (db.entries / info), 2FAS (services / otp), Bitwarden/Ente uri JSON, or flat arrays.
     */
    fun parseJsonAccounts(jsonText: String): List<OtpAccount> {
        val root = try {
            lenientJson.parseToJsonElement(jsonText)
        } catch (_: Exception) {
            return emptyList()
        }

        val entries: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                (root["accounts"] as? JsonArray)
                    ?: (root["services"] as? JsonArray)
                    ?: (root["entries"] as? JsonArray)
                    ?: ((root["db"] as? JsonObject)?.get("entries") as? JsonArray)
                    ?: return emptyList()
            }
            else -> return emptyList()
        }

        return entries.mapNotNull { accountFromJsonEntry(it) }
    }

    /**
     * Parses any pasted text: JSON, multi-line otpauth://, steam://, otpauth-migration://, or mixed text.
     */
    fun parseAnyText(text: String): List<OtpAccount> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()

        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val fromJson = parseJsonAccounts(trimmed)
            if (fromJson.isNotEmpty()) return fromJson
        }

        val results = mutableListOf<OtpAccount>()
        for (rawLine in trimmed.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            var searchPos = 0
            while (searchPos < line.length) {
                val lowerRem = line.substring(searchPos).lowercase()
                val posMig = lowerRem.indexOf("otpauth-migration://")
                val posOtp = lowerRem.indexOf("otpauth://")
                val posSteam = lowerRem.indexOf("steam://")

                val candidates = listOf(posMig, posOtp, posSteam).filter { it >= 0 }
                if (candidates.isEmpty()) break
                val best = candidates.min()

                val absStart = searchPos + best
                var absEnd = absStart
                while (absEnd < line.length &&
                    !line[absEnd].isWhitespace() &&
                    line[absEnd] != '"' && line[absEnd] != '\'' &&
                    line[absEnd] != '<' && line[absEnd] != '>'
                ) {
                    absEnd++
                }

                val token = line.substring(absStart, absEnd)
                if (best == posMig) {
                    results.addAll(parseGoogleMigrationUri(token))
                } else {
                    parseOtpAuthUri(token)?.let { results.add(it) }
                }
                searchPos = absEnd
            }
        }
        return results
    }

    /**
     * Serializes canonical Lan2FA v1 vault bundle JSON (byte-compatible with Windows & Web).
     */
    fun exportVaultBundleToJson(
        accounts: List<OtpAccount>,
        tombstones: List<DeletedAccountTombstone>,
        lockMode: SyncLockMode = SyncLockMode.NONE
    ): String {
        val sb = StringBuilder(accounts.size * 256 + 128)
        sb.append("{\n")
        sb.append("  \"format\": \"Lan2FA\",\n")
        sb.append("  \"version\": 1,\n")
        sb.append("  \"lockMode\": ").append(escapeJsonString(lockMode.wireValue)).append(",\n")
        sb.append("  \"lockEnabled\": ").append(if (lockMode != SyncLockMode.NONE) "true" else "false").append(",\n")
        sb.append("  \"accounts\": [\n")

        accounts.forEachIndexed { i, a ->
            val upd = if (a.updatedAt > 0L) a.updatedAt else a.createdAt
            sb.append("    {\n")
            sb.append("      \"id\": ").append(escapeJsonString(a.id)).append(",\n")
            sb.append("      \"issuer\": ").append(escapeJsonString(a.issuer)).append(",\n")
            sb.append("      \"account\": ").append(escapeJsonString(a.account)).append(",\n")
            sb.append("      \"secret\": ").append(escapeJsonString(a.secretBase32)).append(",\n")
            sb.append("      \"type\": ").append(escapeJsonString(a.type.wireName)).append(",\n")
            sb.append("      \"algorithm\": ").append(escapeJsonString(a.algorithm.wireName)).append(",\n")
            sb.append("      \"digits\": ").append(a.digits).append(",\n")
            sb.append("      \"period\": ").append(a.period).append(",\n")
            sb.append("      \"counter\": ").append(a.counter).append(",\n")
            sb.append("      \"isSteam\": ").append(if (a.isSteam) "true" else "false").append(",\n")
            sb.append("      \"isFavorite\": ").append(if (a.isFavorite) "true" else "false").append(",\n")
            sb.append("      \"group\": ").append(escapeJsonString(a.group)).append(",\n")
            sb.append("      \"colorHex\": ").append(escapeJsonString(a.colorHex)).append(",\n")
            if (a.iconType.isNotEmpty()) {
                sb.append("      \"iconType\": ").append(escapeJsonString(a.iconType)).append(",\n")
            }
            if (a.iconValue.isNotEmpty()) {
                sb.append("      \"iconValue\": ").append(escapeJsonString(a.iconValue)).append(",\n")
            }
            if (a.iconSourceUrl.isNotEmpty()) {
                sb.append("      \"iconSourceUrl\": ").append(escapeJsonString(a.iconSourceUrl)).append(",\n")
            }
            sb.append("      \"createdAt\": ").append(a.createdAt).append(",\n")
            sb.append("      \"updatedAt\": ").append(upd).append("\n")
            sb.append("    }").append(if (i + 1 < accounts.size) "," else "").append("\n")
        }

        sb.append("  ],\n  \"tombstones\": [\n")
        tombstones.forEachIndexed { i, t ->
            sb.append("    { \"id\": ").append(escapeJsonString(t.id))
                .append(", \"deletedAt\": ").append(t.deletedAt).append(" }")
                .append(if (i + 1 < tombstones.size) "," else "").append("\n")
        }
        sb.append("  ]\n}\n")
        return sb.toString()
    }

    fun parseVaultBundleJson(jsonText: String): VaultBundle? {
        val root = try {
            lenientJson.parseToJsonElement(jsonText)
        } catch (_: Exception) {
            return null
        }

        var lockMode = SyncLockMode.NONE
        val tombstones = mutableListOf<DeletedAccountTombstone>()

        if (root is JsonObject) {
            val lockEnabled = root.getBool("lockEnabled", false)
            val lockModeStr = root.getStr("lockMode")
            lockMode = SyncLockMode.fromWire(lockModeStr, lockEnabled)

            val tombsArr = root["tombstones"] as? JsonArray
            if (tombsArr != null) {
                for (item in tombsArr) {
                    val obj = item as? JsonObject ?: continue
                    val id = obj.getStr("id")
                    val deletedAt = obj.getLong("deletedAt", 0L)
                    if (id.isNotBlank() && deletedAt > 0L) {
                        tombstones.add(DeletedAccountTombstone(id, deletedAt))
                    }
                }
            }
        }

        val accounts = parseJsonAccounts(jsonText)
        return VaultBundle(accounts = accounts, tombstones = tombstones, lockMode = lockMode)
    }

    private fun accountFromJsonEntry(element: JsonElement): OtpAccount? {
        val entry = element as? JsonObject ?: return null
        val subInfo = entry["info"] as? JsonObject
        val subOtp = entry["otp"] as? JsonObject
        val primary = subInfo ?: subOtp ?: entry

        val uriField = entry.getStr("uri").ifEmpty {
            if (primary !== entry) primary.getStr("uri") else ""
        }
        if (uriField.isNotEmpty()) {
            val parsed = parseOtpAuthUri(uriField)
            if (parsed != null) {
                val grp = parsed.group.ifEmpty { entry.getStr("group") }
                val fav = if (entry.containsKey("isFavorite")) entry.getBool("isFavorite", false) else parsed.isFavorite
                return parsed.copy(group = grp, isFavorite = fav)
            }
        }

        val secret = primary.getStr("secret")
            .ifEmpty { entry.getStr("secret") }
            .ifEmpty { entry.getStr("secretBase32") }
        if (!Base32.isValid(secret)) return null

        val id = entry.getStr("id").ifBlank { UUID.randomUUID().toString() }
        var issuer = entry.getStr("issuer")
        if (issuer.isEmpty() && primary !== entry) issuer = primary.getStr("issuer")
        if (issuer.isEmpty()) issuer = entry.getStr("name") // 2FAS

        var accountName = entry.getStr("account")
        if (accountName.isEmpty() && primary !== entry) accountName = primary.getStr("account")
        if (accountName.isEmpty()) accountName = entry.getStr("label")
        if (accountName.isEmpty() && entry.getStr("issuer").isNotEmpty()) {
            accountName = entry.getStr("name")
        }

        var typeStr = entry.getStr("type").lowercase()
        if (typeStr.isEmpty() && primary !== entry) typeStr = primary.getStr("tokenType").lowercase()
        val otpType = if (typeStr == "hotp") OtpType.HOTP else OtpType.TOTP

        val isSteam = typeStr == "steam" ||
            entry.getBool("isSteam", false) ||
            primary.getStr("encoder").equals("steam", ignoreCase = true)

        val algoStr = primary.getStr("algo")
            .ifEmpty { primary.getStr("algorithm") }
            .ifEmpty { entry.getStr("algorithm") }
        val algorithm = OtpAlgorithm.fromWire(algoStr)

        val defaultDigits = if (isSteam) 5L else 6L
        val rawDigits = primary.getLong("digits", entry.getLong("digits", defaultDigits))
        val digits = if (isSteam) 5 else rawDigits.toInt().coerceIn(4, 10)

        val rawPeriod = primary.getLong("period", entry.getLong("period", 30L))
        val period = if (rawPeriod > 0L) rawPeriod.toInt() else 30

        val counter = primary.getLong("counter", entry.getLong("counter", 0L)).coerceAtLeast(0L)
        val isFavorite = entry.getBool("isFavorite", entry.getBool("favorite", false))
        val group = entry.getStr("group")
        val title = issuer.ifBlank { accountName.ifBlank { "未命名" } }
        val colorHex = entry.getStr("colorHex").ifBlank { AccentColorPicker.pickDefaultAccentHex(title) }
        val iconType = entry.getStr("iconType")
        val iconValue = entry.getStr("iconValue")
        val iconSourceUrl = entry.getStr("iconSourceUrl")

        val now = System.currentTimeMillis() / 1000L
        val createdAt = entry.getLong("createdAt", now)
        val updatedAt = entry.getLong("updatedAt", createdAt)

        return OtpAccount(
            id = id,
            issuer = issuer,
            account = accountName,
            secretBase32 = Base32.normalize(secret),
            type = otpType,
            algorithm = algorithm,
            digits = digits,
            period = period,
            counter = counter,
            isSteam = isSteam,
            isFavorite = isFavorite,
            group = group,
            colorHex = colorHex,
            iconType = iconType,
            iconValue = iconValue,
            iconSourceUrl = iconSourceUrl,
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }

    private fun JsonObject.getStr(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()

    private fun JsonObject.getLong(key: String, default: Long): Long {
        val prim = this[key] as? JsonPrimitive ?: return default
        return prim.longOrNull ?: prim.contentOrNull?.toLongOrNull() ?: default
    }

    private fun JsonObject.getBool(key: String, default: Boolean): Boolean {
        val prim = this[key] as? JsonPrimitive ?: return default
        return prim.booleanOrNull ?: default
    }

    private fun escapeJsonString(s: String): String {
        val sb = StringBuilder(s.length + 8)
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (c.code < 0x20) {
                        sb.append(String.format("\\u%04x", c.code))
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun hexVal(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private class ProtoReader(private val data: ByteArray) {
        private var pos = 0
        val eof: Boolean get() = pos >= data.size

        fun readVarint(): Long? {
            var out = 0L
            var shift = 0
            while (pos < data.size && shift < 64) {
                val b = data[pos++].toInt() and 0xFF
                out = out or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return out
                shift += 7
            }
            return null
        }

        fun readLengthDelimited(): ByteArray? {
            val len = readVarint() ?: return null
            if (len < 0L || len > (data.size - pos).toLong()) return null
            val slice = data.copyOfRange(pos, pos + len.toInt())
            pos += len.toInt()
            return slice
        }

        fun skipField(wireType: Int): Boolean = when (wireType) {
            0 -> readVarint() != null
            1 -> if (data.size - pos >= 8) { pos += 8; true } else false
            2 -> readLengthDelimited() != null
            5 -> if (data.size - pos >= 4) { pos += 4; true } else false
            else -> false
        }
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while ((v and 0x7FL.inv()) != 0L) {
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
        out.write((v and 0x7FL).toInt())
    }

    private fun writeTag(out: ByteArrayOutputStream, fieldNum: Int, wireType: Int) {
        writeVarint(out, ((fieldNum.toLong()) shl 3) or wireType.toLong())
    }

    private fun writeBytesField(out: ByteArrayOutputStream, fieldNum: Int, bytes: ByteArray) {
        writeTag(out, fieldNum, 2)
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }
}
