package com.lanpinggai.lan2fa.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle

/**
 * Privacy-preserving clipboard utility:
 * - On Android 13+ (API 33+), marks copied OTP codes with ClipDescription.EXTRA_IS_SENSITIVE = true
 *   so the system clipboard overlay hides the plaintext digits.
 * - Reads either text or image URI from clipboard for one-tap import.
 */
object ClipboardHelper {

    fun copySensitiveOtp(context: Context, code: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText("Lan2FA OTP", code)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        } else {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        manager.setPrimaryClip(clip)
    }

    sealed class ClipboardContent {
        data class Text(val value: String) : ClipboardContent()
        data class ImageUri(val uri: Uri) : ClipboardContent()
        data object Empty : ClipboardContent()
    }

    fun readClipboard(context: Context): ClipboardContent {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ClipboardContent.Empty
        val clip = manager.primaryClip ?: return ClipboardContent.Empty
        if (clip.itemCount == 0) return ClipboardContent.Empty
        val item = clip.getItemAt(0)
        val uri = item.uri
        if (uri != null) {
            val mime = context.contentResolver.getType(uri).orEmpty()
            if (mime.startsWith("image/")) {
                return ClipboardContent.ImageUri(uri)
            }
        }
        val text = item.coerceToText(context)?.toString()?.trim().orEmpty()
        return if (text.isNotEmpty()) ClipboardContent.Text(text) else ClipboardContent.Empty
    }
}
