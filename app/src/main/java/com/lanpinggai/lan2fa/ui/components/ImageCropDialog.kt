package com.lanpinggai.lan2fa.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * Interactive pinch-zoom + drag square cropper for custom local account icons.
 */
@Composable
fun ImageCropDialog(
    sourceBitmap: Bitmap,
    onCropped: (Bitmap) -> Unit,
    onDismiss: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize(1, 1)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("裁剪自定义图标") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "双指缩放并拖动调整图标显示区域",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black.copy(alpha = 0.85f))
                        .onSizeChanged { boxSize = it }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newScale = (scale * zoom).coerceIn(1f, 4f)
                                val maxShiftX = (boxSize.width * (newScale - 1f)) / 2f + boxSize.width * 0.35f
                                val maxShiftY = (boxSize.height * (newScale - 1f)) / 2f + boxSize.height * 0.35f
                                scale = newScale
                                offset = Offset(
                                    x = (offset.x + pan.x).coerceIn(-maxShiftX, maxShiftX),
                                    y = (offset.y + pan.y).coerceIn(-maxShiftY, maxShiftY)
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = sourceBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y
                            )
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(
                            color = Color.White.copy(alpha = 0.7f),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val outSize = 256
                    val result = cropSquareBitmap(
                        src = sourceBitmap,
                        boxSize = boxSize,
                        scale = scale,
                        offset = offset,
                        outputSize = outSize
                    )
                    onCropped(result)
                }
            ) {
                Text("使用图标")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

private fun cropSquareBitmap(
    src: Bitmap,
    boxSize: IntSize,
    scale: Float,
    offset: Offset,
    outputSize: Int
): Bitmap {
    val out = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    val viewW = boxSize.width.coerceAtLeast(1).toFloat()
    val viewH = boxSize.height.coerceAtLeast(1).toFloat()

    // Base ContentScale.Crop scale factor from src to square box
    val baseScale = maxOf(viewW / src.width.toFloat(), viewH / src.height.toFloat())
    val totalScaleToView = baseScale * scale
    val ratioToOut = outputSize.toFloat() / viewW

    val matrix = Matrix().apply {
        postTranslate(-src.width / 2f, -src.height / 2f)
        postScale(totalScaleToView * ratioToOut, totalScaleToView * ratioToOut)
        postTranslate(
            outputSize / 2f + offset.x * ratioToOut,
            outputSize / 2f + offset.y * ratioToOut
        )
    }
    canvas.drawBitmap(src, matrix, paint)
    return out
}
