package com.lanpinggai.lan2fa.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EnhancedEncryption
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lanpinggai.lan2fa.BuildConfig
import com.lanpinggai.lan2fa.domain.model.AppSettings
import com.lanpinggai.lan2fa.domain.model.AutoLockPolicy
import com.lanpinggai.lan2fa.domain.model.ThemeMode
import com.lanpinggai.lan2fa.ui.components.BiometricHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    accountCount: Int,
    onSelectTheme: (ThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onToggleHideCodes: (Boolean) -> Unit,
    onToggleShowNextCode: (Boolean) -> Unit,
    onToggleCopyWithoutSpaces: (Boolean) -> Unit,
    onToggleFlagSecure: (Boolean) -> Unit,
    onToggleAppLockMaster: (Boolean) -> Unit,
    onToggleBiometrics: (Boolean, Boolean) -> Unit,
    onSetOrChangePassword: () -> Unit,
    onRemovePassword: () -> Unit,
    onSelectAutoLockPolicy: (AutoLockPolicy) -> Unit,
    onLockNow: () -> Unit,
    onExportEncryptedLanp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var biometricCapability by remember(context) {
        mutableStateOf(BiometricHelper.getCapability(context))
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                biometricCapability = BiometricHelper.getCapability(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Appearance (Material You / Theme)
        SettingsSectionCard(
            title = "外观",
            icon = Icons.Outlined.Palette
        ) {
            Text(
                text = "主题模式",
                style = MaterialTheme.typography.labelLarge
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val modes = listOf(
                    ThemeMode.SYSTEM to "跟随系统",
                    ThemeMode.LIGHT to "浅色",
                    ThemeMode.DARK to "深色"
                )
                modes.forEachIndexed { idx, (mode, label) ->
                    SegmentedButton(
                        selected = settings.themeMode == mode,
                        onClick = { onSelectTheme(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size)
                    ) {
                        Text(label)
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingsSwitchRow(
                    title = "壁纸动态取色 (Dynamic Color)",
                    subtitle = "",
                    checked = settings.useDynamicColor,
                    onCheckedChange = onToggleDynamicColor
                )
            }
        }

        // 2. Privacy & Display
        SettingsSectionCard(
            title = "安全",
            icon = Icons.Outlined.PrivacyTip
        ) {
            SettingsSwitchRow(
                title = "隐藏验证码",
                subtitle = "启动应用时隐藏验证码",
                checked = settings.hideCodes,
                onCheckedChange = onToggleHideCodes
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsSwitchRow(
                title = "阻止截屏与后台模糊",
                subtitle = "禁止截屏，后台预览不可用",
                checked = settings.flagSecureEnabled,
                onCheckedChange = onToggleFlagSecure
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsSwitchRow(
                title = "显示下一组验证码预览",
                subtitle = "倒计时还剩5秒时显示下一组验证码",
                checked = settings.showNextCode,
                onCheckedChange = onToggleShowNextCode
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SettingsSwitchRow(
                title = "复制时去除空格",
                subtitle = "",
                checked = settings.copyWithoutSpaces,
                onCheckedChange = onToggleCopyWithoutSpaces
            )
        }

        // 3. Optional Security / App Lock
        SettingsSectionCard(
            title = "应用锁",
            icon = Icons.Outlined.Security
        ) {
            SettingsSwitchRow(
                title = "启用应用锁",
                subtitle = "",
                checked = settings.isSecurityActive(),
                onCheckedChange = onToggleAppLockMaster
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            SettingsSwitchRow(
                title = biometricCapability.shortLabel,
                subtitle = biometricCapability.unavailableMessage,
                checked = settings.useBiometrics,
                enabled = biometricCapability.isAvailable || settings.useBiometrics,
                onCheckedChange = { onToggleBiometrics(it, biometricCapability.isAvailable) }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onSetOrChangePassword,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Password, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (settings.hasAppPassword()) "修改应用密码" else "设置应用密码")
                }
                if (settings.hasAppPassword()) {
                    OutlinedButton(onClick = onRemovePassword) {
                        Text("移除密码")
                    }
                }
            }

            if (settings.isSecurityActive()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Text("自动锁定", style = MaterialTheme.typography.labelLarge)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(AutoLockPolicy.LAUNCH_ONLY, AutoLockPolicy.ON_BACKGROUND).forEach { policy ->
                            FilterChip(
                                selected = settings.autoLockPolicy == policy,
                                onClick = { onSelectAutoLockPolicy(policy) },
                                label = { Text(policy.label) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            AutoLockPolicy.ONE_MINUTE,
                            AutoLockPolicy.FIVE_MINUTES,
                            AutoLockPolicy.FIFTEEN_MINUTES
                        ).forEach { policy ->
                            FilterChip(
                                selected = settings.autoLockPolicy == policy,
                                onClick = { onSelectAutoLockPolicy(policy) },
                                label = { Text(policy.label) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onLockNow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Lock, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("立即锁定")
                }
            }
        }

        // 4. Encrypted Backup
        SettingsSectionCard(
            title = "备份",
            icon = Icons.Outlined.EnhancedEncryption
        ) {
            FilledTonalButton(
                onClick = onExportEncryptedLanp,
                enabled = accountCount > 0,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("导出备份")
            }
        }

        // 5. About
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Lan2FA for Android", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "版本 ${BuildConfig.VERSION_NAME} · Android Keystore (StrongBox/TEE) 硬件加密 · .lanp v1 E2EE",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}
