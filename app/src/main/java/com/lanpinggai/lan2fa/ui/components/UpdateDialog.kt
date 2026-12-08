package com.lanpinggai.lan2fa.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lanpinggai.lan2fa.domain.model.AppUpdateRelease
import com.lanpinggai.lan2fa.domain.model.UpdateDownloadState
import java.util.Locale

@Composable
fun UpdateDialog(
    release: AppUpdateRelease,
    currentVersion: String,
    downloadState: UpdateDownloadState,
    onStartDownloadOrInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenUnknownSourcesSettings: () -> Unit,
    onDownloadInBrowser: () -> Unit,
    onIgnoreVersion: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDownloadingOrVerifying =
        downloadState is UpdateDownloadState.Downloading || downloadState is UpdateDownloadState.Verifying

    AlertDialog(
        onDismissRequest = {
            if (!isDownloadingOrVerifying) onDismiss()
        },
        icon = {
            Icon(
                imageVector = Icons.Outlined.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "发现新版本 v${release.versionName}",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val sizeLabel = formatBytes(release.apkSizeBytes)
                Text(
                    text = if (sizeLabel.isNotEmpty()) {
                        "当前 v$currentVersion → v${release.versionName} · $sizeLabel"
                    } else {
                        "当前 v$currentVersion → v${release.versionName}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (release.releaseNotes.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            Text(
                                text = release.releaseNotes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                when (downloadState) {
                    UpdateDownloadState.Idle -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = onIgnoreVersion) {
                                Text("忽略此版本")
                            }
                            TextButton(onClick = onDownloadInBrowser) {
                                Icon(
                                    imageVector = Icons.Outlined.OpenInBrowser,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("浏览器下载")
                            }
                        }
                    }

                    is UpdateDownloadState.Downloading -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val total = downloadState.totalBytes
                            val downloaded = downloadState.downloadedBytes
                            if (total > 0L) {
                                val progress = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                val pct = (progress * 100f).toInt().coerceIn(0, 100)
                                Text(
                                    text = "正在下载 ${formatBytes(downloaded)} / ${formatBytes(total)} ($pct%)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = "正在下载 ${formatBytes(downloaded)}...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    UpdateDownloadState.Verifying -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "正在校验安装包 SHA-256...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    is UpdateDownloadState.ReadyToInstall -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (downloadState.requiresUnknownSourcesPermission) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Security,
                                    contentDescription = null,
                                    tint = if (downloadState.requiresUnknownSourcesPermission) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (downloadState.requiresUnknownSourcesPermission) {
                                        "安装包校验完成，请先授予「安装未知应用」权限。"
                                    } else {
                                        "安装包已校验完成，点击立即安装。"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (downloadState.requiresUnknownSourcesPermission) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    }
                                )
                            }
                        }
                    }

                    is UpdateDownloadState.Error -> {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = downloadState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                        TextButton(onClick = onDownloadInBrowser) {
                            Icon(
                                imageVector = Icons.Outlined.OpenInBrowser,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("浏览器下载")
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (downloadState) {
                UpdateDownloadState.Idle -> {
                    Button(onClick = onStartDownloadOrInstall) {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("立即更新")
                    }
                }
                is UpdateDownloadState.Downloading, UpdateDownloadState.Verifying -> {
                    Button(onClick = {}, enabled = false) {
                        Text(if (downloadState is UpdateDownloadState.Verifying) "校验中..." else "下载中...")
                    }
                }
                is UpdateDownloadState.ReadyToInstall -> {
                    if (downloadState.requiresUnknownSourcesPermission) {
                        Button(onClick = onOpenUnknownSourcesSettings) {
                            Text("去授权")
                        }
                    } else {
                        Button(onClick = onStartDownloadOrInstall) {
                            Text("立即安装")
                        }
                    }
                }
                is UpdateDownloadState.Error -> {
                    Button(onClick = onStartDownloadOrInstall) {
                        Text("重试")
                    }
                }
            }
        },
        dismissButton = {
            if (isDownloadingOrVerifying) {
                TextButton(onClick = onCancelDownload) {
                    Text("取消下载")
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("稍后")
                }
            }
        }
    )
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = 1024.0
    val mb = kb * 1024.0
    return when {
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}
