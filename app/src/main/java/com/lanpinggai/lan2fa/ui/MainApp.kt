package com.lanpinggai.lan2fa.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lanpinggai.lan2fa.BuildConfig
import com.lanpinggai.lan2fa.core.crypto.LanpCrypto
import com.lanpinggai.lan2fa.core.crypto.PasswordHasher
import com.lanpinggai.lan2fa.ui.components.AccountEditorSheet
import com.lanpinggai.lan2fa.ui.components.BiometricHelper
import com.lanpinggai.lan2fa.ui.components.DeleteAccountDialog
import com.lanpinggai.lan2fa.ui.components.ImportPreviewSheet
import com.lanpinggai.lan2fa.ui.components.LockScreen
import com.lanpinggai.lan2fa.ui.components.PasswordPromptDialog
import com.lanpinggai.lan2fa.ui.components.QrCodeDialog
import com.lanpinggai.lan2fa.ui.components.ScannerOverlay
import com.lanpinggai.lan2fa.ui.components.UpdateDialog
import com.lanpinggai.lan2fa.ui.components.VerifyIdentityDialog
import com.lanpinggai.lan2fa.ui.screens.AccountsScreen
import com.lanpinggai.lan2fa.ui.screens.ImportScreen
import com.lanpinggai.lan2fa.ui.screens.SettingsScreen
import com.lanpinggai.lan2fa.ui.screens.SyncScreen
import com.lanpinggai.lan2fa.ui.theme.Lan2FAMotion
import com.lanpinggai.lan2fa.ui.theme.LocalReducedMotion
import com.lanpinggai.lan2fa.ui.viewmodel.ActiveDialog
import com.lanpinggai.lan2fa.ui.viewmodel.MainViewModel
import com.lanpinggai.lan2fa.ui.viewmodel.NavTab
import com.lanpinggai.lan2fa.ui.viewmodel.UiEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainApp(
    viewModel: MainViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val reducedMotion = LocalReducedMotion.current

    var showFabMenuSheet by remember { mutableStateOf(false) }

    // 60fps Canvas clock ticker active only while unlocked on account list tabs
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val shouldTick = !uiState.isLocked &&
        !uiState.isScannerOpen &&
        (uiState.selectedTab == NavTab.ALL || uiState.selectedTab == NavTab.FAVORITES)

    LaunchedEffect(shouldTick) {
        if (!shouldTick) return@LaunchedEffect
        var lastPruneMs = 0L
        while (true) {
            withFrameNanos {
                val now = System.currentTimeMillis()
                nowMillis = now
                if (now - lastPruneMs >= 200L) {
                    lastPruneMs = now
                    viewModel.pruneEphemeralTimers(now)
                }
            }
        }
    }

    // Lifecycle observer: ON_PAUSE immediately re-hides revealed codes & enforces background auto-lock
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> viewModel.onAppPaused()
                Lifecycle.Event.ON_RESUME -> viewModel.onAppResumed()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Activity Result Launchers
    val multiPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importFromImages(uris)
    }

    val backupFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) viewModel.importFromFileUri(uri)
    }

    val createLanpLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.writeEncryptedLanpToUri(uri)
        } else {
            viewModel.cancelPendingExport()
        }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.onUnknownSourcesPermissionReturned()
    }

    // One-shot UI events
    LaunchedEffect(Unit) {
        var snackbarJob: Job? = null
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.ShowSnackbar -> {
                    snackbarJob?.cancel()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarJob = launch {
                        val res = snackbarHostState.showSnackbar(
                            message = event.message,
                            actionLabel = event.actionLabel
                        )
                        if (res == SnackbarResult.ActionPerformed) {
                            event.onAction?.invoke()
                        }
                    }
                }
                is UiEvent.LaunchCustomTab -> {
                    val customTabs = CustomTabsIntent.Builder()
                        .setShowTitle(true)
                        .build()
                    runCatching {
                        customTabs.launchUrl(context, Uri.parse(event.url))
                    }.onFailure {
                        snackbarJob?.cancel()
                        snackbarJob = launch { snackbarHostState.showSnackbar("无法登录") }
                        viewModel.cancelWebOAuthLogin()
                    }
                }
                is UiEvent.LaunchCreateLanpDocument -> {
                    createLanpLauncher.launch(event.suggestedFileName)
                }
                is UiEvent.LaunchApkInstaller -> {
                    val apkFile = File(event.apkFilePath)
                    val launched = if (apkFile.isFile) {
                        runCatching {
                            val contentUri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                apkFile
                            )
                            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(contentUri, "application/vnd.android.package-archive")
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(installIntent)
                            true
                        }.getOrDefault(false)
                    } else {
                        false
                    }
                    if (!launched) {
                        snackbarJob?.cancel()
                        snackbarJob = launch {
                            val res = snackbarHostState.showSnackbar(
                                message = "无法调起系统安装器",
                                actionLabel = "浏览器下载"
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                viewModel.downloadUpdateInBrowser()
                            }
                        }
                    }
                }
                UiEvent.LaunchUnknownSourcesSettings -> {
                    val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    runCatching {
                        unknownSourcesLauncher.launch(permIntent)
                    }.onFailure {
                        snackbarJob?.cancel()
                        snackbarJob = launch { snackbarHostState.showSnackbar("无法打开安装未知应用权限设置") }
                    }
                }
                is UiEvent.OpenExternalUrl -> {
                    val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(event.url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching {
                        context.startActivity(viewIntent)
                    }.onFailure {
                        snackbarJob?.cancel()
                        snackbarJob = launch { snackbarHostState.showSnackbar("无法打开浏览器") }
                    }
                }
                UiEvent.RequestBiometricUnlock -> {
                    if (activity != null && BiometricHelper.isStrongBiometricAvailable(context)) {
                        viewModel.markExternalFlowStarted()
                        BiometricHelper.authenticate(
                            activity = activity,
                            title = "解锁 Lan2FA",
                            subtitle = "",
                            negativeButtonText = if (uiState.settings.hasAppPassword()) "使用密码" else "取消",
                            onSuccess = { viewModel.onBiometricUnlockSucceeded() },
                            onError = { viewModel.onBiometricUnlockError(it) }
                        )
                    }
                }
                UiEvent.RequestBiometricVerifyDialog -> Unit
            }
        }
    }

    // Predictive Back handling for search bar & non-home tabs
    BackHandler(enabled = uiState.searchExpanded) {
        viewModel.setSearchExpanded(false)
    }
    BackHandler(enabled = !uiState.searchExpanded && uiState.selectedTab != NavTab.ALL && !uiState.isLocked && !uiState.isScannerOpen) {
        viewModel.selectTab(NavTab.ALL)
    }

    // Full-screen Lock Screen Overlay (vault accounts & sync creds wiped from memory)
    if (uiState.isLocked) {
        val biometricCap = remember(context) { BiometricHelper.getCapability(context) }
        LockScreen(
            useBiometrics = uiState.settings.useBiometrics && biometricCap.isAvailable,
            biometricCapability = biometricCap,
            hasAppPassword = uiState.settings.hasAppPassword(),
            errorMessage = uiState.lockError,
            showForgetResetLink = uiState.settings.syncEnabled,
            showSyncReloginButton = uiState.lockCanReloginSync,
            onUnlockWithPassword = { viewModel.unlockWithPassword(it) },
            onRequestBiometricUnlock = {
                if (activity != null && biometricCap.isAvailable) {
                    viewModel.markExternalFlowStarted()
                    BiometricHelper.authenticate(
                        activity = activity,
                        title = "解锁 Lan2FA",
                        subtitle = "",
                        negativeButtonText = if (uiState.settings.hasAppPassword()) "使用密码" else "取消",
                        onSuccess = { viewModel.onBiometricUnlockSucceeded() },
                        onError = { viewModel.onBiometricUnlockError(it) }
                    )
                }
            },
            onForgetResetClick = viewModel::openForgetSyncResetPage,
            onReloginSyncClick = viewModel::startWebOAuthLogin,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        )
        return
    }

    // Full-screen CameraX + Offline ML Kit Scanner
    if (uiState.isScannerOpen) {
        ScannerOverlay(
            onQrDetected = { viewModel.onQrScannedFromCamera(it) },
            onPickFromGallery = {
                viewModel.closeScanner()
                viewModel.markExternalFlowStarted()
                multiPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onClose = { viewModel.closeScanner() }
        )
        return
    }

    val navItems = remember {
        listOf(
            NavItemSpec(NavTab.ALL, Icons.Outlined.Key, Icons.Rounded.Key),
            NavItemSpec(NavTab.FAVORITES, Icons.Outlined.StarOutline, Icons.Rounded.Star),
            NavItemSpec(NavTab.IMPORT, Icons.Outlined.Download, Icons.Rounded.Download),
            NavItemSpec(NavTab.SYNC, Icons.Outlined.CloudSync, Icons.Rounded.CloudSync),
            NavItemSpec(NavTab.SETTINGS, Icons.Outlined.Settings, Icons.Rounded.Settings)
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 600.dp
        val isListTab = uiState.selectedTab == NavTab.ALL || uiState.selectedTab == NavTab.FAVORITES

        Row(modifier = Modifier.fillMaxSize()) {
            // Tablet / Unfolded Foldable: Left M3 NavigationRail
            if (isWideScreen) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    Spacer(modifier = Modifier.height(12.dp))
                    navItems.forEach { item ->
                        val selected = uiState.selectedTab == item.tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(item.tab) },
                            icon = {
                                NavTabIcon(
                                    item = item,
                                    selected = selected,
                                    allCount = uiState.accounts.size,
                                    hasUpdateBadge = uiState.hasVisibleUpdateBadge
                                )
                            },
                            label = { Text(item.tab.label, maxLines = 1) }
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.surface,
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        title = {
                            if (isListTab && uiState.searchExpanded) {
                                TextField(
                                    value = uiState.searchQuery,
                                    onValueChange = { viewModel.updateSearchQuery(it) },
                                    placeholder = { Text("搜索服务商、账号或分组...") },
                                    singleLine = true,
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = Color.Transparent,
                                        unfocusedContainerColor = Color.Transparent,
                                        focusedIndicatorColor = Color.Transparent,
                                        unfocusedIndicatorColor = Color.Transparent
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                Text(
                                    text = if (uiState.selectedTab == NavTab.ALL) "Lan2FA" else uiState.selectedTab.label,
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }
                        },
                        navigationIcon = {
                            if (isListTab && uiState.searchExpanded) {
                                IconButton(onClick = { viewModel.setSearchExpanded(false) }) {
                                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "关闭搜索")
                                }
                            }
                        },
                        actions = {
                            if (isListTab) {
                                if (uiState.searchExpanded) {
                                    if (uiState.searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                            Icon(Icons.Outlined.Close, contentDescription = "清空搜索")
                                        }
                                    }
                                } else {
                                    IconButton(onClick = { viewModel.setSearchExpanded(true) }) {
                                        Icon(Icons.Outlined.Search, contentDescription = "搜索")
                                    }
                                }

                                // Quick privacy toggle
                                IconButton(onClick = { viewModel.toggleHideCodes() }) {
                                    Icon(
                                        imageVector = if (uiState.settings.hideCodes) {
                                            Icons.Outlined.VisibilityOff
                                        } else {
                                            Icons.Outlined.Visibility
                                        },
                                        contentDescription = if (uiState.settings.hideCodes) "显示验证码" else "隐藏验证码"
                                    )
                                }
                            }

                            // Quick manual sync action when cloud sync is connected
                            if (uiState.settings.syncEnabled) {
                                IconButton(
                                    onClick = { viewModel.syncNowManual() },
                                    enabled = !uiState.isSyncBusy
                                ) {
                                    if (uiState.isSyncBusy) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(Icons.Outlined.Sync, contentDescription = "立即同步")
                                    }
                                }
                            }
                        }
                    )
                },
                bottomBar = {
                    // Compact phone: Bottom M3 NavigationBar (5 exact entries)
                    if (!isWideScreen) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            navItems.forEach { item ->
                                val selected = uiState.selectedTab == item.tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(item.tab) },
                                    icon = {
                                        NavTabIcon(
                                            item = item,
                                            selected = selected,
                                            allCount = uiState.accounts.size,
                                            hasUpdateBadge = uiState.hasVisibleUpdateBadge
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = if (item.tab == NavTab.ALL) "全部" else item.tab.label,
                                            maxLines = 1
                                        )
                                    }
                                )
                            }
                        }
                    }
                },
                floatingActionButton = {
                    if (isListTab) {
                        FloatingActionButton(
                            onClick = { showFabMenuSheet = true },
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = "添加验证码")
                        }
                    }
                },
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
            ) { innerPadding ->
                AnimatedContent(
                    targetState = uiState.selectedTab,
                    transitionSpec = {
                        fadeIn(Lan2FAMotion.emphasizedTween(200, reducedMotion)) togetherWith
                            fadeOut(Lan2FAMotion.emphasizedTween(140, reducedMotion))
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    label = "tabTransition"
                ) { tab ->
                    when (tab) {
                        NavTab.ALL, NavTab.FAVORITES -> {
                            AccountsScreen(
                                accounts = uiState.filteredAccounts,
                                allGroups = uiState.allGroups,
                                selectedGroup = uiState.selectedGroup,
                                favoritesOnly = tab == NavTab.FAVORITES,
                                searchQuery = uiState.searchQuery,
                                nowMillis = nowMillis,
                                hideCodes = uiState.settings.hideCodes,
                                showNextCode = uiState.settings.showNextCode,
                                revealedMap = uiState.revealedMap,
                                hotpCooldownUntilMs = uiState.hotpCooldownUntilMs,
                                isWideScreen = isWideScreen,
                                resolveCachedFile = viewModel::resolveCachedIconFile,
                                onSelectGroup = viewModel::selectGroupFilter,
                                onSilentCopy = viewModel::silentCopyAccountCode,
                                onTapCodeArea = viewModel::onTapCodeArea,
                                onCopyNextCode = viewModel::copyNextAccountCode,
                                onIncrementHotp = viewModel::incrementHotpCounter,
                                onToggleFavorite = viewModel::toggleFavorite,
                                onShowQrCode = viewModel::openQrCodeDialog,
                                onEdit = viewModel::openEditAccountEditor,
                                onDelete = viewModel::requestDeleteAccount
                            )
                        }

                        NavTab.IMPORT -> {
                            ImportScreen(
                                accountCount = uiState.accounts.size,
                                onOpenScanner = { viewModel.openScanner() },
                                onPickPhotos = {
                                    viewModel.markExternalFlowStarted()
                                    multiPhotoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onImportClipboard = { viewModel.importFromClipboard() },
                                onPickBackupFile = {
                                    viewModel.markExternalFlowStarted()
                                    backupFilePicker.launch(arrayOf("*/*"))
                                },
                                onManualAdd = { viewModel.openAddAccountEditor() },
                                onParseBatchText = { viewModel.importFromRawText(it) },
                                onExportEncryptedLanp = { viewModel.startEncryptedLanpExport() }
                            )
                        }

                        NavTab.SYNC -> {
                            SyncScreen(
                                settings = uiState.settings,
                                isSyncBusy = uiState.isSyncBusy,
                                isOAuthWaiting = uiState.isOAuthWaiting,
                                hasCachedSyncPassword = uiState.hasCachedSyncPassword,
                                syncStatusBanner = uiState.syncStatusBanner,
                                healthCheckStatus = uiState.healthCheckStatus,
                                onSelectProviderMode = viewModel::setSyncProviderMode,
                                onSelectAuthMode = viewModel::setSyncAuthMode,
                                onUpdateSelfHostedConfig = viewModel::updateSelfHostedConfig,
                                onTestHealth = viewModel::testServerHealth,
                                onStartWebOAuth = viewModel::startWebOAuthLogin,
                                onCancelWebOAuth = viewModel::cancelWebOAuthLogin,
                                onConnectApiKey = viewModel::connectWithApiKey,
                                onSyncNow = viewModel::syncNowManual,
                                onToggleAutoSync = viewModel::setSyncAutoEnabled,
                                onChangeSyncPassword = viewModel::onRequestChangeSyncPassword,
                                onDisconnect = viewModel::disconnectCloudSync
                            )
                        }

                        NavTab.SETTINGS -> {
                            SettingsScreen(
                                settings = uiState.settings,
                                accountCount = uiState.accounts.size,
                                onSelectTheme = viewModel::setThemeMode,
                                onToggleDynamicColor = viewModel::setUseDynamicColor,
                                onToggleHideCodes = viewModel::setHideCodes,
                                onToggleShowNextCode = viewModel::setShowNextCode,
                                onToggleCopyWithoutSpaces = viewModel::setCopyWithoutSpaces,
                                onToggleFlagSecure = viewModel::setFlagSecure,
                                onToggleAppLockMaster = viewModel::onToggleAppLockMaster,
                                onToggleBiometrics = viewModel::onToggleBiometrics,
                                onSetOrChangePassword = viewModel::onRequestSetOrChangeAppPassword,
                                onRemovePassword = viewModel::onRequestRemoveAppPassword,
                                onSelectAutoLockPolicy = viewModel::setAutoLockPolicy,
                                onLockNow = viewModel::lockApp,
                                onExportEncryptedLanp = viewModel::startEncryptedLanpExport,
                                isCheckingUpdate = uiState.isCheckingUpdate,
                                availableUpdate = uiState.availableUpdate,
                                updateStatusNote = uiState.updateStatusNote,
                                onToggleAutoCheckUpdates = viewModel::setAutoCheckUpdates,
                                onCheckUpdates = viewModel::checkForUpdatesManually,
                                onOpenUpdateDialog = viewModel::openUpdateDialog
                            )
                        }
                    }
                }
            }
        }
    }

    // FAB Quick-Add Bottom Sheet: 扫一扫二维码 / 从相册识别 / 手动添加
    if (showFabMenuSheet) {
        ModalBottomSheet(
            onDismissRequest = { showFabMenuSheet = false },
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("添加 2FA 验证器", style = MaterialTheme.typography.titleLarge)
                QuickActionSheetRow(
                    icon = Icons.Outlined.QrCodeScanner,
                    title = "扫一扫二维码",
                    subtitle = "使用相机离线扫描 otpauth:// 与 Google 迁移码",
                    onClick = {
                        showFabMenuSheet = false
                        viewModel.openScanner()
                    }
                )
                QuickActionSheetRow(
                    icon = Icons.Outlined.PhotoLibrary,
                    title = "从相册识别",
                    subtitle = "识别多张图片",
                    onClick = {
                        showFabMenuSheet = false
                        viewModel.markExternalFlowStarted()
                        multiPhotoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                )
                QuickActionSheetRow(
                    icon = Icons.Outlined.EditNote,
                    title = "手动添加",
                    subtitle = "手动导入2FA密钥",
                    onClick = {
                        showFabMenuSheet = false
                        viewModel.openAddAccountEditor()
                    }
                )
            }
        }
    }

    // Active Dialogs / Modal Sheets driven by UDF state
    when (val dialog = uiState.activeDialog) {
        ActiveDialog.None -> Unit

        is ActiveDialog.AccountEditor -> {
            AccountEditorSheet(
                editingAccount = dialog.editing,
                resolveCachedFile = viewModel::resolveCachedIconFile,
                onSaveCroppedBitmap = viewModel::saveCroppedIcon,
                onFetchRemoteFavicon = viewModel::fetchRemoteFavicon,
                onSave = viewModel::saveAccount,
                onDismiss = viewModel::dismissDialog
            )
        }

        is ActiveDialog.ShowQrCode -> {
            QrCodeDialog(
                account = dialog.account,
                onDismiss = viewModel::dismissDialog
            )
        }

        is ActiveDialog.ConfirmDelete -> {
            DeleteAccountDialog(
                accountTitle = dialog.account.displayTitle,
                onConfirm = { viewModel.confirmDeleteAccount(dialog.account) },
                onDismiss = viewModel::dismissDialog
            )
        }

        is ActiveDialog.ImportPreview -> {
            ImportPreviewSheet(
                candidates = dialog.candidates,
                resolveCachedFile = viewModel::resolveCachedIconFile,
                onConfirmImport = viewModel::confirmBatchImport,
                onDismiss = viewModel::dismissDialog
            )
        }

        is ActiveDialog.DecryptLanpImport -> {
            PasswordPromptDialog(
                title = "输入密码",
                subtitle = "请输入导出时设置的加密密码。",
                label = "备份密码",
                requireConfirm = false,
                minLength = 1,
                externalError = dialog.error,
                confirmButtonText = "确定",
                onDismiss = viewModel::dismissDialog,
                onConfirm = { pw -> viewModel.decryptAndPreviewLanpImport(dialog.bytes, pw) }
            )
        }

        is ActiveDialog.VerifyIdentity -> {
            val biometricCap = remember(context) { BiometricHelper.getCapability(context) }
            VerifyIdentityDialog(
                subtitle = dialog.subtitle,
                useBiometrics = uiState.settings.useBiometrics && biometricCap.isAvailable,
                biometricCapability = biometricCap,
                passwordSaltHex = uiState.settings.passwordSaltHex,
                passwordHashHex = uiState.settings.passwordHashHex,
                onRequestBiometric = {
                    if (activity != null && biometricCap.isAvailable) {
                        viewModel.markExternalFlowStarted()
                        BiometricHelper.authenticate(
                            activity = activity,
                            title = "身份验证",
                            subtitle = dialog.subtitle,
                            negativeButtonText = "取消",
                            onSuccess = { viewModel.onIdentityVerified(dialog.purpose) }
                        )
                    }
                },
                onVerified = { viewModel.onIdentityVerified(dialog.purpose) },
                onForgetReset = if (uiState.settings.syncEnabled) viewModel::openForgetSyncResetPage else null,
                onDismiss = viewModel::dismissDialog
            )
        }

        is ActiveDialog.SetAppPassword -> {
            PasswordPromptDialog(
                title = if (dialog.isChange) "修改应用锁密码" else "设置应用锁密码",
                subtitle = "密码至少 ${PasswordHasher.MIN_PASSWORD_LENGTH} 位。",
                label = "应用锁密码",
                requireConfirm = true,
                minLength = PasswordHasher.MIN_PASSWORD_LENGTH,
                confirmButtonText = "保存",
                onDismiss = viewModel::dismissDialog,
                onConfirm = { pw -> viewModel.confirmSetAppPassword(pw) }
            )
        }

        is ActiveDialog.ExportLanpPassword -> {
            PasswordPromptDialog(
                title = "设置加密密码",
                subtitle = "密码至少 ${LanpCrypto.MIN_PASSWORD_LENGTH} 位。",
                label = "加密密码",
                requireConfirm = true,
                minLength = LanpCrypto.MIN_PASSWORD_LENGTH,
                externalError = dialog.error,
                confirmButtonText = "选择保存位置",
                onDismiss = viewModel::dismissDialog,
                onConfirm = { pw -> viewModel.confirmExportLanpPassword(pw) }
            )
        }

        is ActiveDialog.SyncPasswordPrompt -> {
            PasswordPromptDialog(
                title = dialog.title,
                subtitle = dialog.subtitle,
                label = dialog.label,
                requireConfirm = dialog.requireConfirm,
                externalError = dialog.error,
                verifySaltHex = dialog.verifySaltHex,
                verifyHashHex = dialog.verifyHashHex,
                onForgetReset = if (dialog.showForgetResetLink && uiState.settings.syncEnabled) {
                    viewModel::openForgetSyncResetPage
                } else null,
                confirmButtonText = "确定",
                onDismiss = viewModel::dismissDialog,
                onConfirm = dialog.onSubmitted
            )
        }

        ActiveDialog.UpdateAvailable -> {
            val release = uiState.availableUpdate
            if (release != null) {
                UpdateDialog(
                    release = release,
                    currentVersion = BuildConfig.VERSION_NAME,
                    downloadState = uiState.updateDownloadState,
                    onStartDownloadOrInstall = viewModel::startUpdateDownloadOrInstall,
                    onCancelDownload = viewModel::cancelUpdateDownload,
                    onOpenUnknownSourcesSettings = viewModel::openUnknownSourcesSettings,
                    onDownloadInBrowser = viewModel::downloadUpdateInBrowser,
                    onIgnoreVersion = viewModel::ignoreCurrentUpdate,
                    onDismiss = viewModel::dismissDialog
                )
            }
        }
    }
}

private data class NavItemSpec(
    val tab: NavTab,
    val unselectedIcon: ImageVector,
    val selectedIcon: ImageVector
)

@Composable
private fun NavTabIcon(
    item: NavItemSpec,
    selected: Boolean,
    allCount: Int,
    hasUpdateBadge: Boolean
) {
    val icon = if (selected) item.selectedIcon else item.unselectedIcon
    when {
        item.tab == NavTab.ALL && allCount > 0 -> {
            BadgedBox(
                badge = {
                    Badge {
                        Text(if (allCount > 99) "99+" else allCount.toString())
                    }
                }
            ) {
                Icon(imageVector = icon, contentDescription = item.tab.label)
            }
        }
        item.tab == NavTab.SETTINGS && hasUpdateBadge -> {
            BadgedBox(badge = { Badge() }) {
                Icon(imageVector = icon, contentDescription = item.tab.label)
            }
        }
        else -> {
            Icon(imageVector = icon, contentDescription = item.tab.label)
        }
    }
}

@Composable
private fun QuickActionSheetRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
