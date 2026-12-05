package com.lanpinggai.lan2fa

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lanpinggai.lan2fa.ui.MainApp
import com.lanpinggai.lan2fa.ui.theme.Lan2FATheme
import com.lanpinggai.lan2fa.ui.viewmodel.MainViewModel
import dagger.hilt.android.AndroidEntryPoint

/**
 * Main Activity extends FragmentActivity (required for androidx.biometric.BiometricPrompt)
 * with full Edge-to-Edge, dynamic FLAG_SECURE protection, and OAuth Deep Link handling.
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        handleIncomingOAuthIntent(intent)

        setContent {
            val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(uiState.settings.flagSecureEnabled) {
                if (uiState.settings.flagSecureEnabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            Lan2FATheme(
                themeMode = uiState.settings.themeMode,
                dynamicColor = uiState.settings.useDynamicColor
            ) {
                MainApp(viewModel = mainViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingOAuthIntent(intent)
    }

    private fun handleIncomingOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme.equals("lan2fa", ignoreCase = true) &&
            data.host.equals("oauth", ignoreCase = true) &&
            data.path == "/callback"
        ) {
            mainViewModel.handleOAuthCallbackUri(data)
        }
    }
}
