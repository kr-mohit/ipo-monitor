package com.ipomonitor.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ipomonitor.app.domain.models.AppSettings
import com.ipomonitor.app.notifications.NotificationHelper
import com.ipomonitor.app.ui.navigation.IpoMonitorNavHost
import com.ipomonitor.app.ui.theme.IpoMonitorTheme

class MainActivity : ComponentActivity() {

    private var pendingDeepLinkIpoId by mutableStateOf<String?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result handled dynamically when reading state */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as IpoMonitorApplication
        pendingDeepLinkIpoId = extractDeepLinkIpoId(intent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !app.container.notificationHelper.hasNotificationPermission()
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            val settings by app.container.settingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = AppSettings())

            IpoMonitorTheme(darkModePreference = settings.darkMode) {
                IpoMonitorNavHost(
                    container = app.container,
                    pendingDeepLinkIpoId = pendingDeepLinkIpoId,
                    onDeepLinkConsumed = { pendingDeepLinkIpoId = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val ipoId = extractDeepLinkIpoId(intent)
        if (!ipoId.isNullOrBlank()) {
            pendingDeepLinkIpoId = ipoId
        }
    }

    private fun extractDeepLinkIpoId(intent: Intent?): String? {
        if (intent == null) return null
        intent.getStringExtra(NotificationHelper.EXTRA_IPO_ID)
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        val data = intent.data ?: return null
        return when {
            data.scheme.equals("https", ignoreCase = true) &&
                data.host.equals("kr-mohit.github.io", ignoreCase = true) &&
                data.path?.startsWith("/ipo-monitor") == true -> {
                data.getQueryParameter("ipo")?.takeIf { it.isNotBlank() }
            }
            data.scheme.equals("ipomonitor", ignoreCase = true) &&
                data.host.equals("ipo", ignoreCase = true) -> {
                data.lastPathSegment?.takeIf { it.isNotBlank() }
                    ?: data.getQueryParameter("ipo")?.takeIf { it.isNotBlank() }
            }
            else -> null
        }
    }
}
