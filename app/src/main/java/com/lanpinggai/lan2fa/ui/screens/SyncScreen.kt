package com.lanpinggai.lan2fa.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.lanpinggai.lan2fa.data.sync.SyncConfig
import com.lanpinggai.lan2fa.domain.model.AppSettings
import com.lanpinggai.lan2fa.domain.model.SyncAuthMode
import com.lanpinggai.lan2fa.domain.model.SyncLockMode
import com.lanpinggai.lan2fa.domain.model.SyncProviderMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated top-level Cloud Sync screen (1:1 aligned with Windows & Web).
 * Enforces strict 3-state lock visibility rules:
 * - NONE: shows "免密加密同步", hides Sync Password card
 * - APP_PASSWORD: shows "应用锁密码保护", hides Sync Password card
 * - SYNC_PASSWORD: shows "独立同步密码保护" AND reveals "修改同步密码" card
 */
@Composable
fun SyncScreen(
    settings: AppSettings,
    isSyncBusy: Boolean,
    isOAuthWaiting: Boolean,
    hasCachedSyncPassword: Boolean,
    syncStatusBanner: String?,
    healthCheckStatus: String?,
    onSelectProviderMode: (SyncProviderMode) -> Unit,
    onSelectAuthMode: (SyncAuthMode) -> Unit,
    onUpdateSelfHostedConfig: (String, String) -> Unit,
    onTestHealth: (String) -> Unit,
    onStartWebOAuth: () -> Unit,
    onCancelWebOAuth: () -> Unit,
    onConnectApiKey: (String, String) -> Unit,
    onSyncNow: () -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onChangeSyncPassword: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    var serverUrlInput by remember(settings.syncServerUrl) { mutableStateOf(settings.syncServerUrl) }
    var clientIdInput by remember(settings.syncOAuthClientId) { mutableStateOf(settings.syncOAuthClientId) }
    var apiKeyInput by remember { mutableStateOf("") }

    val effectiveLockMode = settings.effectiveSyncLockMode()
    val lockStatusTitle = when (effectiveLockMode) {
        SyncLockMode.NONE -> "同步"
        SyncLockMode.APP_PASSWORD -> "应用锁密码保护"
        SyncLockMode.SYNC_PASSWORD -> "同步密码保护"
    }
    val lockStatusDesc = when (effectiveLockMode) {
        SyncLockMode.NONE -> "未开启应用锁"
        SyncLockMode.APP_PASSWORD -> "已开启应用锁"
        SyncLockMode.SYNC_PASSWORD -> "已启用同步密码"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Connected status card or Not-Connected banner
        if (settings.syncEnabled) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.CloudDone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = settings.syncAccountEmail.ifBlank { "已连接云同步" },
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = if (settings.providerMode == SyncProviderMode.OFFICIAL) {
                                    "蓝屏钙的云同步服务 · ${SyncConfig.OFFICIAL_SERVER_BASE_URL}"
                                } else {
                                    "自部署服务 · ${settings.syncServerUrl}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // 3-state lock badge
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (effectiveLockMode == SyncLockMode.NONE) Icons.Outlined.Shield else Icons.Outlined.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "加密模式：$lockStatusTitle",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                text = lockStatusDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (effectiveLockMode != SyncLockMode.NONE && !hasCachedSyncPassword) {
                                Text(
                                    text = "待验证",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }

                    val lastSyncText = remember(settings.syncLastTime, settings.syncLastRevision) {
                        if (settings.syncLastTime > 0L) {
                            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                            "上次同步：${fmt.format(Date(settings.syncLastTime * 1000L))}（版本 #${settings.syncLastRevision}）"
                        } else {
                            "尚未完成首次同步"
                        }
                    }
                    Text(
                        text = lastSyncText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onSyncNow,
                            enabled = !isSyncBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isSyncBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("同步中...")
                            } else {
                                Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("立即同步")
                            }
                        }
                        OutlinedButton(
                            onClick = onDisconnect,
                            enabled = !isSyncBusy,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("退出")
                        }
                    }
                }
            }

            // Auto-sync preference card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("自动同步", style = MaterialTheme.typography.titleSmall)
                    }
                    Switch(
                        checked = settings.syncAutoEnabled,
                        onCheckedChange = onToggleAutoSync
                    )
                }
            }

            // STRICT 3-STATE RULE: ONLY show "修改同步密码" card when effectiveSyncLockMode == SYNC_PASSWORD!
            if (effectiveLockMode == SyncLockMode.SYNC_PASSWORD) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Password,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("同步密码", style = MaterialTheme.typography.titleSmall)
                        }
                        FilledTonalButton(
                            onClick = onChangeSyncPassword,
                            enabled = !isSyncBusy
                        ) {
                            Text("修改同步密码")
                        }
                    }
                }
            }
        } else {
            // Not Connected: Official Cloud vs Self-Hosted connection setup
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.CloudSync,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("云同步", style = MaterialTheme.typography.titleMedium)
                        }
                    }

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = settings.providerMode == SyncProviderMode.OFFICIAL,
                            onClick = { onSelectProviderMode(SyncProviderMode.OFFICIAL) },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                        ) {
                            Text("官方云服务")
                        }
                        SegmentedButton(
                            selected = settings.providerMode == SyncProviderMode.SELF_HOSTED,
                            onClick = { onSelectProviderMode(SyncProviderMode.SELF_HOSTED) },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                        ) {
                            Text("自部署服务")
                        }
                    }

                    if (!syncStatusBanner.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    text = syncStatusBanner,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isOAuthWaiting) {
                                    OutlinedButton(onClick = onCancelWebOAuth) { Text("取消") }
                                }
                            }
                        }
                    }

                    if (settings.providerMode == SyncProviderMode.OFFICIAL) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("蓝屏钙的云同步服务", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = SyncConfig.OFFICIAL_SERVER_BASE_URL,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Button(
                            onClick = onStartWebOAuth,
                            enabled = !isSyncBusy && !isOAuthWaiting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("登录")
                        }
                    } else {
                        // Self-hosted server configuration
                        OutlinedTextField(
                            value = serverUrlInput,
                            onValueChange = {
                                serverUrlInput = it
                                onUpdateSelfHostedConfig(it, clientIdInput)
                            },
                            label = { Text("自部署服务地址") },
                            placeholder = { Text("https://2fa.example.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = settings.authMode == SyncAuthMode.WEB_OAUTH,
                                onClick = { onSelectAuthMode(SyncAuthMode.WEB_OAUTH) },
                                label = { Text("网页 OAuth 登录") }
                            )
                            FilterChip(
                                selected = settings.authMode == SyncAuthMode.API_KEY,
                                onClick = { onSelectAuthMode(SyncAuthMode.API_KEY) },
                                label = { Text("API Key 连接") }
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            OutlinedButton(
                                onClick = { onTestHealth(serverUrlInput) },
                                enabled = serverUrlInput.isNotBlank()
                            ) {
                                Text("测试")
                            }
                        }

                        if (!healthCheckStatus.isNullOrBlank()) {
                            Text(
                                text = healthCheckStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        if (settings.authMode == SyncAuthMode.WEB_OAUTH) {
                            OutlinedTextField(
                                value = clientIdInput,
                                onValueChange = {
                                    clientIdInput = it
                                    onUpdateSelfHostedConfig(serverUrlInput, it)
                                },
                                label = { Text("OAuth Client ID（可选）") },
                                placeholder = { Text(SyncConfig.DEFAULT_SELF_HOSTED_CLIENT_ID) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    onUpdateSelfHostedConfig(serverUrlInput, clientIdInput)
                                    onStartWebOAuth()
                                },
                                enabled = serverUrlInput.isNotBlank() && !isSyncBusy && !isOAuthWaiting,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("登录")
                            }
                        } else {
                            OutlinedTextField(
                                value = apiKeyInput,
                                onValueChange = { apiKeyInput = it },
                                label = { Text("输入API Key") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    onUpdateSelfHostedConfig(serverUrlInput, clientIdInput)
                                    val key = apiKeyInput
                                    apiKeyInput = ""
                                    onConnectApiKey(serverUrlInput, key)
                                },
                                enabled = serverUrlInput.isNotBlank() && apiKeyInput.isNotBlank() && !isSyncBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("连接")
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
