package com.lanpinggai.lan2fa.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.ProviderCatalog
import com.lanpinggai.lan2fa.ui.theme.LocalIsDarkTheme
import com.lanpinggai.lan2fa.ui.theme.ProviderIconBackingDark
import com.lanpinggai.lan2fa.ui.theme.ProviderIconBackingLight
import com.lanpinggai.lan2fa.ui.theme.parseHexColorOrDefault
import java.io.File

/**
 * Renders an account or provider icon on the exact Lan2FA M3 container:
 * - Light mode: #F6F7F9 rounded container
 * - Dark mode: Color.White.copy(alpha = 0.08f) dark translucent glass container (NEVER a glaring white box!)
 */
@Composable
fun ProviderIcon(
    account: OtpAccount,
    resolveCachedFile: (String) -> File?,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val darkTheme = LocalIsDarkTheme.current
    val backingColor = if (darkTheme) ProviderIconBackingDark else ProviderIconBackingLight
    val shape = RoundedCornerShape(size * 0.28f)

    val customFile = remember(account.iconType, account.iconValue) {
        if ((account.iconType == "local" || account.iconType == "remote") && account.iconValue.isNotBlank()) {
            resolveCachedFile(account.iconValue)
        } else null
    }
    val builtinId = remember(account.iconType, account.iconValue, account.issuer, account.account) {
        account.resolvedBuiltinProviderId()
    }

    val context = LocalContext.current

    if (customFile != null) {
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(backingColor),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(customFile)
                    .build(),
                contentDescription = account.displayTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }

    if (builtinId != null && ProviderCatalog.findById(builtinId) != null) {
        val assetUri = remember(builtinId, darkTheme) {
            ProviderCatalog.assetUri(builtinId, darkTheme)
        }
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(backingColor)
                .padding(size * 0.18f),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(assetUri)
                    .build(),
                contentDescription = account.displayTitle,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }

    // Fallback monogram badge with account brand color
    val accent = remember(account.colorHex) { parseHexColorOrDefault(account.colorHex) }
    val initial = remember(account.displayTitle) {
        account.displayTitle.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(accent.copy(alpha = if (darkTheme) 0.24f else 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            color = if (darkTheme) accent.copy(alpha = 0.95f).compositeOverLight() else accent,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.44f).sp
        )
    }
}

@Composable
fun ProviderTemplateIcon(
    providerId: String,
    contentDescription: String,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier
) {
    val darkTheme = LocalIsDarkTheme.current
    val backingColor = if (darkTheme) ProviderIconBackingDark else ProviderIconBackingLight
    val shape = RoundedCornerShape(size * 0.28f)
    val context = LocalContext.current
    val assetUri = remember(providerId, darkTheme) {
        ProviderCatalog.assetUri(providerId, darkTheme)
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(backingColor)
            .padding(size * 0.18f),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(assetUri)
                .build(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
    }
}

private fun Color.compositeOverLight(): Color {
    val r = (red * 0.72f + 0.28f).coerceIn(0f, 1f)
    val g = (green * 0.72f + 0.28f).coerceIn(0f, 1f)
    val b = (blue * 0.72f + 0.28f).coerceIn(0f, 1f)
    return Color(r, g, b, 1f)
}
