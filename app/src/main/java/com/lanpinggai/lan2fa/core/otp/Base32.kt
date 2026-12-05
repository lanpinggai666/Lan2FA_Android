package com.lanpinggai.lan2fa.core.otp

/**
 * RFC 4648 Base32 decoder/encoder aligned with Lan2FA Windows Core::Base32.
 */
object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch == ' ' || ch == '-' || ch == '\t' || ch == '\r' || ch == '\n' || ch == '=') {
                continue
            }
            sb.append(ch.uppercaseChar())
        }
        return sb.toString()
    }

    fun decode(input: String): ByteArray? {
        val out = ArrayList<Byte>((input.length * 5) / 8 + 1)
        var buffer = 0
        var bitsLeft = 0
        var seenPadding = false
        var validChars = 0

        for (ch in input) {
            if (ch == ' ' || ch == '-' || ch == '\t' || ch == '\r' || ch == '\n') continue
            if (ch == '=') {
                seenPadding = true
                continue
            }
            if (seenPadding) return null

            val value = charToVal(ch)
            if (value < 0) return null

            validChars++
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out.add(((buffer ushr bitsLeft) and 0xFF).toByte())
            }
        }

        if (validChars == 0 || out.isEmpty()) return null
        return ByteArray(out.size) { out[it] }
    }

    fun encode(data: ByteArray, padding: Boolean = false): String {
        if (data.isEmpty()) return ""
        val sb = StringBuilder(((data.size + 4) / 5) * 8)
        var buffer = 0
        var bitsLeft = 0

        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                sb.append(ALPHABET[(buffer ushr bitsLeft) and 0x1F])
            }
        }
        if (bitsLeft > 0) {
            sb.append(ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        }
        if (padding) {
            while (sb.length % 8 != 0) sb.append('=')
        }
        return sb.toString()
    }

    fun isValid(input: String): Boolean = decode(input) != null

    private fun charToVal(c: Char): Int = when (c) {
        in 'A'..'Z' -> c - 'A'
        in 'a'..'z' -> c - 'a'
        in '2'..'7' -> (c - '2') + 26
        else -> -1
    }
}
