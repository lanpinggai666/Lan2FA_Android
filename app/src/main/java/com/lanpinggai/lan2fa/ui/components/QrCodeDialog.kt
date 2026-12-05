package com.lanpinggai.lan2fa.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lanpinggai.lan2fa.core.otp.OtpUriParser
import com.lanpinggai.lan2fa.data.qr.QrCodeGenerator
import com.lanpinggai.lan2fa.domain.model.OtpAccount

@Composable
fun QrCodeDialog(
    account: OtpAccount,
    onDismiss: () -> Unit
) {
    val uri = remember(account) { OtpUriParser.buildOtpAuthUri(account) }
    val bitmap = remember(uri) { QrCodeGenerator.generateBitmap(uri, 640) }

    DisposableEffect(bitmap) {
        onDispose { bitmap?.recycle() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = account.displayTitle,
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (account.displaySubtitle.isNotBlank()) {
                    Text(
                        text = account.displaySubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "账户二维码",
                            modifier = Modifier.size(220.dp)
                        )
                    } else {
                        Text("无法生成二维码", color = Color.Black)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "切勿向他人泄露此二维码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        }
    )
}
