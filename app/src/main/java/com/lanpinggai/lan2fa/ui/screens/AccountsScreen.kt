package com.lanpinggai.lan2fa.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.ui.components.OtpCard
import com.lanpinggai.lan2fa.ui.viewmodel.RevealedCodeState
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AccountsScreen(
    accounts: List<OtpAccount>,
    allGroups: List<String>,
    selectedGroup: String?,
    favoritesOnly: Boolean,
    searchQuery: String,
    nowMillis: Long,
    hideCodes: Boolean,
    showNextCode: Boolean,
    revealedMap: Map<String, RevealedCodeState>,
    hotpCooldownUntilMs: Map<String, Long>,
    isWideScreen: Boolean,
    resolveCachedFile: (String) -> File?,
    onSelectGroup: (String?) -> Unit,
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
    Column(modifier = modifier.fillMaxSize()) {
        if (allGroups.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedGroup == null,
                    onClick = { onSelectGroup(null) },
                    label = { Text("全部分组") }
                )
                allGroups.forEach { grp ->
                    FilterChip(
                        selected = selectedGroup == grp,
                        onClick = { onSelectGroup(grp) },
                        label = { Text(grp) }
                    )
                }
            }
        }

        if (accounts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(64.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (favoritesOnly) Icons.Outlined.StarOutline else Icons.Outlined.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                    Text(
                        text = when {
                            searchQuery.isNotBlank() -> "未找到匹配的账户"
                            favoritesOnly -> "暂无已收藏的账户"
                            else -> "还没有 2FA 账户"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = when {
                            searchQuery.isNotBlank() -> "请尝试更换服务商名称、账号名或分组关键词"
                            favoritesOnly -> "点击卡片右上角的星标即可收藏"
                            else -> "快去添加账户吧～"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
            return
        }

        LazyVerticalGrid(
            columns = if (isWideScreen) GridCells.Adaptive(minSize = 330.dp) else GridCells.Fixed(1),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 96.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(accounts, key = { it.id }) { account ->
                val isRevealed = revealedMap.containsKey(account.id)
                val cooldownRem = ((hotpCooldownUntilMs[account.id] ?: 0L) - nowMillis).coerceAtLeast(0L)
                OtpCard(
                    account = account,
                    nowMillis = nowMillis,
                    hideCodes = hideCodes,
                    isTemporarilyRevealed = isRevealed,
                    showNextCode = showNextCode,
                    hotpCooldownRemainingMs = cooldownRem,
                    resolveCachedFile = resolveCachedFile,
                    onSilentCopy = onSilentCopy,
                    onTapCodeArea = onTapCodeArea,
                    onCopyNextCode = onCopyNextCode,
                    onIncrementHotp = onIncrementHotp,
                    onToggleFavorite = onToggleFavorite,
                    onShowQrCode = onShowQrCode,
                    onEdit = onEdit,
                    onDelete = onDelete,
                    modifier = Modifier.animateItem()
                )
            }
        }
    }
}
