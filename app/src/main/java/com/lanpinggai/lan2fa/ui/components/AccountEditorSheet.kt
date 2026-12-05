package com.lanpinggai.lan2fa.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lanpinggai.lan2fa.core.otp.Base32
import com.lanpinggai.lan2fa.domain.model.AccentColorPicker
import com.lanpinggai.lan2fa.domain.model.OtpAccount
import com.lanpinggai.lan2fa.domain.model.OtpAlgorithm
import com.lanpinggai.lan2fa.domain.model.OtpType
import com.lanpinggai.lan2fa.domain.model.ProviderCatalog
import com.lanpinggai.lan2fa.domain.model.ProviderTemplate
import com.lanpinggai.lan2fa.ui.theme.parseHexColorOrDefault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private val PRESET_COLOR_HEXES = listOf(
    "#0078D4", "#008272", "#5C2D91", "#C239B3", "#CA5010",
    "#107C10", "#038387", "#8764B8", "#D13438", "#24292F"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountEditorSheet(
    editingAccount: OtpAccount?,
    resolveCachedFile: (String) -> File?,
    onSaveCroppedBitmap: suspend (Bitmap) -> String?,
    onFetchRemoteFavicon: suspend (String) -> String?,
    onSave: (OtpAccount) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var issuer by remember(editingAccount) { mutableStateOf(editingAccount?.issuer.orEmpty()) }
    var accountName by remember(editingAccount) { mutableStateOf(editingAccount?.account.orEmpty()) }
    var secret by remember(editingAccount) { mutableStateOf(editingAccount?.secretBase32.orEmpty()) }
    var otpType by remember(editingAccount) { mutableStateOf(editingAccount?.type ?: OtpType.TOTP) }
    var isSteam by remember(editingAccount) { mutableStateOf(editingAccount?.isSteam ?: false) }
    var algorithm by remember(editingAccount) { mutableStateOf(editingAccount?.algorithm ?: OtpAlgorithm.SHA1) }
    var digits by remember(editingAccount) { mutableIntStateOf(editingAccount?.digits ?: 6) }
    var periodText by remember(editingAccount) { mutableStateOf((editingAccount?.period ?: 30).toString()) }
    var counterText by remember(editingAccount) { mutableStateOf((editingAccount?.counter ?: 0L).toString()) }
    var group by remember(editingAccount) { mutableStateOf(editingAccount?.group.orEmpty()) }
    var colorHex by remember(editingAccount) {
        mutableStateOf(editingAccount?.colorHex?.ifBlank { "#0078D4" } ?: "#0078D4")
    }
    var iconType by remember(editingAccount) { mutableStateOf(editingAccount?.iconType.orEmpty()) }
    var iconValue by remember(editingAccount) { mutableStateOf(editingAccount?.iconValue.orEmpty()) }
    var iconSourceUrl by remember(editingAccount) { mutableStateOf(editingAccount?.iconSourceUrl.orEmpty()) }

    var errorText by remember { mutableStateOf<String?>(null) }
    var showProviderPicker by remember { mutableStateOf(false) }
    var showRemoteIconDialog by remember { mutableStateOf(false) }
    var pendingCropBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var fetchingFavicon by remember { mutableStateOf(false) }

    val previewAccount = OtpAccount(
        id = editingAccount?.id ?: "preview",
        issuer = issuer,
        account = accountName,
        secretBase32 = secret,
        type = otpType,
        algorithm = algorithm,
        digits = if (isSteam) 5 else digits,
        period = periodText.toIntOrNull() ?: 30,
        counter = counterText.toLongOrNull() ?: 0L,
        isSteam = isSteam,
        group = group,
        colorHex = colorHex,
        iconType = iconType,
        iconValue = iconValue,
        iconSourceUrl = iconSourceUrl
    )

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            BitmapFactory.decodeStream(stream)
                        }
                    }.getOrNull()
                }
                if (bmp != null) {
                    pendingCropBitmap = bmp
                } else {
                    errorText = "无法读取所选图片"
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (editingAccount == null) "手动添加账户" else "编辑账户",
                style = MaterialTheme.typography.headlineSmall
            )

            // Icon preview + quick picker actions
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ProviderIcon(
                        account = previewAccount,
                        resolveCachedFile = resolveCachedFile,
                        size = 52.dp
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "服务商模板",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            OutlinedButton(onClick = { showProviderPicker = true }) {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("模板")
                            }
                            OutlinedButton(onClick = {
                                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }) {
                                Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("相册")
                            }
                            OutlinedButton(onClick = { showRemoteIconDialog = true }) {
                                Icon(Icons.Outlined.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("下载图标")
                            }
                        }
                    }
                }
            }

            if (!errorText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            OutlinedTextField(
                value = issuer,
                onValueChange = {
                    issuer = it
                    errorText = null
                    if (iconType.isEmpty()) {
                        ProviderCatalog.matchByIssuer(it)?.let { prov ->
                            colorHex = prov.brandColorHex
                        }
                    }
                },
                label = { Text("服务商名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = accountName,
                onValueChange = { accountName = it },
                label = { Text("账号名 / 邮箱（选填）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = secret,
                onValueChange = {
                    secret = it
                    errorText = null
                },
                label = { Text("密钥 *") },
                placeholder = { Text("例如 JBSWY3DPEHPK3PXP") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = group,
                onValueChange = { group = it },
                label = { Text("标签（选填）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Type selector: TOTP / HOTP / Steam Guard
            Text("验证模式", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = otpType == OtpType.TOTP && !isSteam,
                    onClick = {
                        otpType = OtpType.TOTP
                        isSteam = false
                        if (digits == 5) digits = 6
                    },
                    label = { Text("TOTP (时间)") }
                )
                FilterChip(
                    selected = otpType == OtpType.HOTP && !isSteam,
                    onClick = {
                        otpType = OtpType.HOTP
                        isSteam = false
                        if (digits == 5) digits = 6
                    },
                    label = { Text("HOTP (计数)") }
                )
                FilterChip(
                    selected = isSteam,
                    onClick = {
                        otpType = OtpType.TOTP
                        isSteam = true
                        digits = 5
                        algorithm = OtpAlgorithm.SHA1
                        periodText = "30"
                    },
                    label = { Text("Steam Guard") }
                )
            }

            if (!isSteam) {
                Text("哈希算法", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OtpAlgorithm.entries.forEach { algo ->
                        FilterChip(
                            selected = algorithm == algo,
                            onClick = { algorithm = algo },
                            label = { Text(algo.wireName) }
                        )
                    }
                }

                Text("验证码位数", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 6, 7, 8).forEach { d ->
                        FilterChip(
                            selected = digits == d,
                            onClick = { digits = d },
                            label = { Text("${d}位") }
                        )
                    }
                }

                if (otpType == OtpType.TOTP) {
                    OutlinedTextField(
                        value = periodText,
                        onValueChange = { periodText = it.filter(Char::isDigit) },
                        label = { Text("刷新周期（秒）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = counterText,
                        onValueChange = { counterText = it.filter(Char::isDigit) },
                        label = { Text("初始计数器 (Counter)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Brand color swatch selector
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                PRESET_COLOR_HEXES.forEach { hex ->
                    val swatchColor = parseHexColorOrDefault(hex)
                    val selected = colorHex.equals(hex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                shape = CircleShape
                            )
                            .clickable { colorHex = hex }
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        val normSecret = Base32.normalize(secret)
                        if (!Base32.isValid(normSecret)) {
                            errorText = "请输入有效的 Base32 密钥（仅支持 A-Z 与 2-7）"
                            return@Button
                        }
                        if (issuer.isBlank() && accountName.isBlank()) {
                            errorText = "请至少填写服务商名称或账号名"
                            return@Button
                        }
                        val parsedPeriod = periodText.toIntOrNull()?.coerceIn(5, 3600) ?: 30
                        val parsedCounter = counterText.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                        val now = System.currentTimeMillis() / 1000L
                        val finalTitle = issuer.trim().ifBlank { accountName.trim() }
                        val finalColor = colorHex.ifBlank { AccentColorPicker.pickDefaultAccentHex(finalTitle) }

                        val saved = OtpAccount(
                            id = editingAccount?.id ?: UUID.randomUUID().toString(),
                            issuer = issuer.trim(),
                            account = accountName.trim(),
                            secretBase32 = normSecret,
                            type = otpType,
                            algorithm = if (isSteam) OtpAlgorithm.SHA1 else algorithm,
                            digits = if (isSteam) 5 else digits.coerceIn(4, 10),
                            period = parsedPeriod,
                            counter = parsedCounter,
                            isSteam = isSteam,
                            isFavorite = editingAccount?.isFavorite ?: false,
                            group = group.trim(),
                            colorHex = finalColor,
                            iconType = iconType,
                            iconValue = iconValue,
                            iconSourceUrl = iconSourceUrl,
                            createdAt = editingAccount?.createdAt ?: now,
                            updatedAt = now
                        )
                        onSave(saved)
                    }
                ) {
                    Text(if (editingAccount == null) "添加账户" else "保存修改")
                }
            }
        }
    }

    if (showProviderPicker) {
        ProviderTemplatePickerDialog(
            onSelect = { template ->
                issuer = template.displayName
                otpType = template.defaultType
                algorithm = template.defaultAlgorithm
                digits = template.defaultDigits
                periodText = template.defaultPeriod.toString()
                isSteam = template.isSteam
                if (group.isBlank()) group = template.defaultGroup
                colorHex = template.brandColorHex
                iconType = "builtin"
                iconValue = template.id
                iconSourceUrl = ""
                showProviderPicker = false
            },
            onDismiss = { showProviderPicker = false }
        )
    }

    pendingCropBitmap?.let { srcBmp ->
        ImageCropDialog(
            sourceBitmap = srcBmp,
            onCropped = { cropped ->
                pendingCropBitmap = null
                srcBmp.recycle()
                scope.launch {
                    val savedFile = onSaveCroppedBitmap(cropped)
                    cropped.recycle()
                    if (savedFile != null) {
                        iconType = "local"
                        iconValue = savedFile
                        iconSourceUrl = ""
                    } else {
                        errorText = "保存图标失败"
                    }
                }
            },
            onDismiss = {
                pendingCropBitmap = null
                srcBmp.recycle()
            }
        )
    }

    if (showRemoteIconDialog) {
        var domainInput by remember { mutableStateOf(iconSourceUrl) }
        var fetchErr by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { if (!fetchingFavicon) showRemoteIconDialog = false },
            title = { Text("远程图标") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "输入图标地址",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = domainInput,
                        onValueChange = {
                            domainInput = it
                            fetchErr = null
                        },
                        label = { Text("https://") },
                        placeholder = { Text("github.com") },
                        singleLine = true,
                        enabled = !fetchingFavicon,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!fetchErr.isNullOrBlank()) {
                        Text(
                            text = fetchErr!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (fetchingFavicon) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("正在下载图标...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !fetchingFavicon && domainInput.isNotBlank(),
                    onClick = {
                        fetchingFavicon = true
                        fetchErr = null
                        scope.launch {
                            val file = onFetchRemoteFavicon(domainInput.trim())
                            fetchingFavicon = false
                            if (file != null) {
                                iconType = "remote"
                                iconValue = file
                                iconSourceUrl = domainInput.trim()
                                showRemoteIconDialog = false
                            } else {
                                fetchErr = "下载图标失败，请检查网址或网络"
                            }
                        }
                    }
                ) {
                    Text("下载")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !fetchingFavicon,
                    onClick = { showRemoteIconDialog = false }
                ) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun ProviderTemplatePickerDialog(
    onSelect: (ProviderTemplate) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) ProviderCatalog.all
        else ProviderCatalog.all.filter { p ->
            p.displayName.lowercase().contains(q) ||
                p.id.contains(q) ||
                p.aliases.lowercase().contains(q) ||
                p.defaultGroup.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索服务商") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 84.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.id }) { prov ->
                        Surface(
                            onClick = { onSelect(prov) },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ProviderTemplateIcon(
                                    providerId = prov.id,
                                    contentDescription = prov.displayName,
                                    size = 36.dp
                                )
                                Text(
                                    text = prov.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}
