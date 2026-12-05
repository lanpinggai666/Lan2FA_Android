package com.lanpinggai.lan2fa.data.qr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Offline bundled ML Kit Barcode Scanner for decoding QR codes from Photo Picker images
 * and clipboard bitmaps with zero network dependency.
 */
class QrImageDecoder(
    private val context: Context
) {
    private val options = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .build()

    suspend fun decodeFromUri(uri: Uri): List<String> {
        val image = runCatching { InputImage.fromFilePath(context, uri) }.getOrNull()
            ?: return emptyList()
        return processImage(image)
    }

    suspend fun decodeFromBitmap(bitmap: Bitmap): List<String> {
        val image = InputImage.fromBitmap(bitmap, 0)
        return processImage(image)
    }

    private suspend fun processImage(image: InputImage): List<String> =
        suspendCancellableCoroutine { cont ->
            val scanner = BarcodeScanning.getClient(options)
            scanner.process(image)
                .addOnSuccessListener { barcodes ->
                    val values = barcodes.mapNotNull { it.rawValue?.takeIf(String::isNotBlank) }
                    scanner.close()
                    if (cont.isActive) cont.resume(values)
                }
                .addOnFailureListener {
                    scanner.close()
                    if (cont.isActive) cont.resume(emptyList())
                }
            cont.invokeOnCancellation {
                runCatching { scanner.close() }
            }
        }
}
