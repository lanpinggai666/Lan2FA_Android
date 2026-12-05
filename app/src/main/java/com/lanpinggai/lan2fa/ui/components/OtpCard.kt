package com.lanpinggai.lan2fa.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanpinggai.lan2fa.core.otp.OtpEngine
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.OtpType
import com.lanpinggai.lan2fa.ui.theme.Lan2FAMotion
import com.lanpinggai.lan2fa.ui.theme.LocalIsDarkTheme
import com.lanpinggai.lan2fa.ui.theme.LocalReducedMotion
import com.lanpinggai.lan2fa.ui.theme.OtpCodeTextStyle
import com.lanpinggai.lan2fa.ui.theme.OtpNextCodeTextStyle
import com.lanpinggai.lan2fa.ui.theme.WarningAmberDark
import com.lanpinggai.lan2fa.ui.theme.WarningAmberLight
import java.io.File
import kotlin.math.ceil

/**
 * Material Design 3 2FA OTP Card:
 * - Smooth 60fps Canvas countdown progress ring (amber <= 7s, M3 error <= 3s)
 * - Next code capsule smoothly revealed at <= 5s (tap to copy next code)
 * - HOTP increment button with 5s anti-misclick cooldown
 * - Strict privacy interaction:
 *   * Right copy button: silently copies without revealing digits
 *   * Digits area tap: temporarily reveals plaintext for 5s and copies (or immediately re-hides if already revealed)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OtpCard(
    account: OtpAccount,
    nowMillis: Long,
    hideCodes: Boolean,
    isTemporarilyRevealed: Boolean,
    showNextCode: Boolean,
    hotpCooldownRemainingMs: Long,
    resolveCachedFile: (String) -> File?,
    onSilentCopy: (OtpAccount) -> Unit,
    onTapCodeArea: (OtpAccount) -> Unit,
    onCopyNextCode: (OtpAccount) -> Unit,
    onIncrementHotp: (OtpAccount) -> Unit,
    onToggleFavorite: (OtpAccount) -> Unit,
    onShowQrCode: (OtpAccount) -> Unit,
    onEdit: (OtpAccount) -> Unit,
    onDelete: (OtpAccount) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val darkTheme = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotion.current

    var menuExpanded by remember { mutableStateOf(false) }

    val unixSec = nowMillis / 1000L
    val period = if (account.period > 0) account.period else 30
    val stepKey = if (account.type == OtpType.HOTP) account.counter else Math.floorDiv(unixSec, period.toLong())

    val rawCode = remember(account.id, account.secretBase32, account.algorithm, account.digits, account.isSteam, account.type, stepKey) {
        OtpEngine.generateCode(account, unixSec)
    }
    val nextRawCode = remember(account.id, account.secretBase32, account.algorithm, account.digits, account.isSteam, account.type, stepKey) {
        OtpEngine.generateNextCode(account, unixSec)
    }

    val isCodeVisible = !hideCodes || isTemporarilyRevealed
    val displayCode = remember(rawCode, isCodeVisible, account.digits, account.isSteam) {
        if (isCodeVisible) {
            OtpEngine.formatCodeForDisplay(rawCode, account.isSteam)
        } else {
            OtpEngine.formatMaskedCode(account.digits, account.isSteam)
        }
    }

    val remainingSec = if (account.type == OtpType.TOTP) {
        OtpEngine.getRemainingSeconds(period, nowMillis)
    } else 0.0
    val progress = if (account.type == OtpType.TOTP) {
        (remainingSec / period.toDouble()).toFloat().coerceIn(0f, 1f)
    } else 1f
    val remainingInt = ceil(remainingSec).toInt().coerceIn(1, period)

    val warningColor = if (darkTheme) WarningAmberDark else WarningAmberLight
    val ringColor = when {
        account.type == OtpType.HOTP -> MaterialTheme.colorScheme.primary
        remainingSec <= 3.0 -> MaterialTheme.colorScheme.error
        remainingSec <= 7.0 -> warningColor
        else -> MaterialTheme.colorScheme.primary
    }

    val codeColor = when {
        !isCodeVisible -> MaterialTheme.colorScheme.onSurfaceVariant
        account.type == OtpType.TOTP && remainingSec <= 3.0 -> MaterialTheme.colorScheme.error
        account.type == OtpType.TOTP && remainingSec <= 7.0 -> warningColor
        else -> MaterialTheme.colorScheme.onSurface
    }

    val starScale by animateFloatAsState(
        targetValue = if (account.isFavorite) 1.08f else 1f,
        animationSpec = Lan2FAMotion.expressiveSpring(reducedMotion),
        label = "starScale"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTapCodeArea(account)
                },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuExpanded = true
                }
            ),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            // Header row: Icon + Title/Account + Badges + Favorite + More menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProviderIcon(
                    account = account,
                    resolveCachedFile = resolveCachedFile,
                    size = 42.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = account.displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (account.group.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = account.group,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (account.isSteam) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer
                            ) {
                                Text(
                                    text = "Steam",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        } else if (account.type == OtpType.HOTP) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "HOTP",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    if (account.displaySubtitle.isNotBlank()) {
                        Text(
                            text = account.displaySubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleFavorite(account)
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (account.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                        contentDescription = if (account.isFavorite) "取消收藏" else "收藏",
                        tint = if (account.isFavorite) warningColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(20.dp)
                            .scale(starScale)
                    )
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "更多操作",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("展示二维码") },
                            leadingIcon = { Icon(Icons.Outlined.QrCode2, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onShowQrCode(account)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("编辑账户") },
                            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEdit(account)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (account.isFavorite) "取消收藏" else "加入收藏") },
                            leadingIcon = {
                                Icon(
                                    if (account.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleFavorite(account)
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "删除账户",
                                    color = MaterialTheme.colorScheme.error
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete(account)
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Code + Next-Code Pill + Countdown Ring / HOTP Increment + Silent Copy button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayCode,
                        style = OtpCodeTextStyle,
                        color = codeColor,
                        maxLines = 1
                    )

                    val showNextCapsule = showNextCode &&
                        account.type == OtpType.TOTP &&
                        remainingSec <= 5.0 &&
                        nextRawCode.isNotEmpty()

                    AnimatedVisibility(
                        visible = showNextCapsule,
                        enter = fadeIn(Lan2FAMotion.emphasizedTween(180, reducedMotion)) +
                            expandHorizontally(Lan2FAMotion.emphasizedTween(220, reducedMotion)),
                        exit = fadeOut(Lan2FAMotion.emphasizedTween(150, reducedMotion)) +
                            shrinkHorizontally(Lan2FAMotion.emphasizedTween(180, reducedMotion))
                    ) {
                        val nextDisplay = if (isCodeVisible) {
                            OtpEngine.formatCodeForDisplay(nextRawCode, account.isSteam)
                        } else {
                            OtpEngine.formatMaskedCode(account.digits, account.isSteam)
                        }
                        Surface(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onCopyNextCode(account)
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                            modifier = Modifier.padding(top = 6.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = "下一组",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = nextDisplay,
                                    style = OtpNextCodeTextStyle,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                if (account.type == OtpType.TOTP) {
                    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    Box(
                        modifier = Modifier.size(38.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.size(36.dp)) {
                            val stroke = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                            drawArc(
                                color = trackColor,
                                startAngle = -90f,
                                sweepAngle = 360f,
                                useCenter = false,
                                style = stroke
                            )
                            drawArc(
                                color = ringColor,
                                startAngle = -90f,
                                sweepAngle = 360f * progress,
                                useCenter = false,
                                style = stroke
                            )
                        }
                        Text(
                            text = remainingInt.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                fontFeatureSettings = "tnum"
                            ),
                            color = ringColor
                        )
                    }
                } else {
                    val inCooldown = hotpCooldownRemainingMs > 0L
                    val cooldownSec = ceil(hotpCooldownRemainingMs / 1000.0).toInt().coerceAtLeast(1)
                    FilledTonalIconButton(
                        onClick = {
                            if (!inCooldown) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onIncrementHotp(account)
                            }
                        },
                        enabled = !inCooldown,
                        modifier = Modifier.size(38.dp)
                    ) {
                        if (inCooldown) {
                            Text(
                                text = "${cooldownSec}s",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "生成下一组 HOTP",
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Silent copy button: NEVER reveals hidden digits
                FilledTonalIconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSilentCopy(account)
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = "复制验证码",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
