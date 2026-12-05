package com.lanpinggai.lan2fa.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Manages cached local & remote custom account icons inside filesDir/lan2fa/icons/.
 */
class IconRepository(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    companion object {
        private const val MAX_ICON_PX = 256
        private const val MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024
    }

    val iconsDir: File
        get() = File(File(context.filesDir, "lan2fa"), "icons").apply { if (!exists()) mkdirs() }

    fun resolveCachedFile(iconValue: String): File? {
        if (iconValue.isBlank()) return null
        if (iconValue.contains('/') || iconValue.contains('\\') || iconValue.contains("..")) return null
        val file = File(iconsDir, iconValue)
        return if (file.exists()) file else null
    }

    suspend fun saveCroppedBitmap(bitmap: Bitmap): String? = withContext(Dispatchers.IO) {
        val scaled = if (bitmap.width > MAX_ICON_PX || bitmap.height > MAX_ICON_PX) {
            val ratio = MAX_ICON_PX.toFloat() / maxOf(bitmap.width, bitmap.height)
            val nw = (bitmap.width * ratio).toInt().coerceAtLeast(1)
            val nh = (bitmap.height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, nw, nh, true)
        } else {
            bitmap
        }
        val filename = "icon_${UUID.randomUUID()}.png"
        val dest = File(iconsDir, filename)
        val ok = runCatching {
            FileOutputStream(dest).use { out ->
                scaled.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
        }.getOrDefault(false)
        if (scaled !== bitmap) scaled.recycle()
        if (ok) filename else {
            dest.delete()
            null
        }
    }

    suspend fun downloadRemoteFavicon(urlOrDomain: String): String? = withContext(Dispatchers.IO) {
        val input = urlOrDomain.trim()
        if (input.isEmpty()) return@withContext null

        val lower = input.lowercase()
        val candidates = if (lower.startsWith("https://")) {
            listOf(input)
        } else if (lower.startsWith("http://")) {
            // Upgrade to HTTPS for security
            listOf("https://" + input.removePrefix("http://").removePrefix("HTTP://"))
        } else {
            val domain = input.substringBefore('/').substringBefore('?').trim()
            if (domain.isBlank() || !domain.contains('.')) return@withContext null
            listOf(
                "https://www.google.com/s2/favicons?domain=$domain&sz=128",
                "https://$domain/favicon.ico"
            )
        }

        var downloaded: ByteArray? = null
        for (url in candidates) {
            val bytes = fetchHttpsBytes(url)
            if (bytes != null && bytes.isNotEmpty()) {
                downloaded = bytes
                break
            }
        }
        val data = downloaded ?: return@withContext null

        if (looksLikeSvg(data)) {
            val filename = "icon_${UUID.randomUUID()}.svg"
            val dest = File(iconsDir, filename)
            val ok = runCatching { dest.writeBytes(data); true }.getOrDefault(false)
            return@withContext if (ok) filename else {
                dest.delete()
                null
            }
        }

        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return@withContext null
        return@withContext try {
            saveCroppedBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    fun deleteCachedIcon(iconValue: String) {
        if (iconValue.isBlank() || iconValue.contains('/') || iconValue.contains('\\')) return
        runCatching { File(iconsDir, iconValue).delete() }
    }

    private fun fetchHttpsBytes(url: String): ByteArray? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Lan2FA-Android/1.0")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                val bytes = body.bytes()
                if (bytes.isEmpty() || bytes.size > MAX_DOWNLOAD_BYTES) null else bytes
            }
        }.getOrNull()
    }

    private fun looksLikeSvg(data: ByteArray): Boolean {
        val head = String(data, 0, minOf(data.size, 256), Charsets.UTF_8).lowercase()
        return head.contains("<svg")
    }
}
