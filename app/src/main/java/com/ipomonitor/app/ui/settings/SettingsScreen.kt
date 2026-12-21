package com.ipomonitor.app.ui.settings

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ipomonitor.app.BuildConfig
import com.ipomonitor.app.data.update.GithubReleaseApk
import com.ipomonitor.app.data.update.GithubUpdateCheck
import com.ipomonitor.app.data.update.GithubUpdateClient
import com.ipomonitor.app.data.database.entities.GmpSourceEntity
import com.ipomonitor.app.data.repositories.SettingsRepository
import com.ipomonitor.app.data.repositories.SourceManagerRepository
import com.ipomonitor.app.domain.models.AppSettings
import com.ipomonitor.app.domain.models.DarkModePreference
import com.ipomonitor.app.notifications.NotificationHelper
import com.ipomonitor.app.ui.components.FinancialCard
import com.ipomonitor.app.ui.components.InfoKeyValueRow
import com.ipomonitor.app.utils.IstTimeUtils
import com.ipomonitor.app.workers.WorkScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val sources: List<GmpSourceEntity> = emptyList(),
    val hasNotificationPermission: Boolean = true,
    val isRefreshing: Boolean = false,
    val appUpdateState: AppUpdateState = AppUpdateState.Idle
)

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val latestVersion: String) : AppUpdateState
    data class Available(val release: GithubReleaseApk) : AppUpdateState
    data class Downloading(val release: GithubReleaseApk, val progress: Float) : AppUpdateState
    data class ReadyToInstall(val release: GithubReleaseApk, val apkFile: File) : AppUpdateState
    data class NeedsPermission(val release: GithubReleaseApk, val apkFile: File) : AppUpdateState
    data class Error(val message: String) : AppUpdateState
}

private fun formatTime(hour: Int, minute: Int): String = LocalTime.of(
    hour.coerceIn(0, 23),
    minute.coerceIn(0, 59)
).format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val sourceManagerRepository: SourceManagerRepository,
    private val notificationHelper: NotificationHelper,
    private val githubUpdateClient: GithubUpdateClient
) : ViewModel() {

    private val isRefreshingFlow = MutableStateFlow(false)
    private val permissionFlow = MutableStateFlow(notificationHelper.hasNotificationPermission())
    private val appUpdateFlow = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settingsFlow,
        sourceManagerRepository.observeSources(),
        permissionFlow,
        isRefreshingFlow,
        appUpdateFlow
    ) { settings, sources, hasPerm, refreshing, appUpdate ->
        SettingsUiState(
            settings = settings,
            sources = sources,
            hasNotificationPermission = hasPerm,
            isRefreshing = refreshing,
            appUpdateState = appUpdate
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState()
    )

    fun refresh() {
        if (isRefreshingFlow.value) return
        viewModelScope.launch {
            isRefreshingFlow.value = true
            permissionFlow.value = notificationHelper.hasNotificationPermission()
            sourceManagerRepository.refreshConnectivityStatuses()
            isRefreshingFlow.value = false
        }
    }

    fun recheckPermission() {
        permissionFlow.value = notificationHelper.hasNotificationPermission()
    }

    fun checkForAppUpdates() {
        if (appUpdateFlow.value is AppUpdateState.Checking || appUpdateFlow.value is AppUpdateState.Downloading) return
        viewModelScope.launch {
            appUpdateFlow.value = AppUpdateState.Checking
            try {
                when (val result = githubUpdateClient.checkForUpdate(BuildConfig.VERSION_NAME)) {
                    is GithubUpdateCheck.UpToDate -> appUpdateFlow.value = AppUpdateState.UpToDate(result.latestVersion)
                    is GithubUpdateCheck.Available -> appUpdateFlow.value = AppUpdateState.Available(result.release)
                }
            } catch (e: Exception) {
                appUpdateFlow.value = AppUpdateState.Error(e.message ?: "Unable to check GitHub for updates")
            }
        }
    }

    fun downloadAppUpdate() {
        val release = (appUpdateFlow.value as? AppUpdateState.Available)?.release ?: return
        viewModelScope.launch {
            appUpdateFlow.value = AppUpdateState.Downloading(release, 0f)
            try {
                val file = githubUpdateClient.downloadAndValidate(release) { progress ->
                    appUpdateFlow.value = AppUpdateState.Downloading(release, progress)
                }
                appUpdateFlow.value = AppUpdateState.ReadyToInstall(release, file)
            } catch (e: Exception) {
                appUpdateFlow.value = AppUpdateState.Error(e.message ?: "Unable to download the update")
            }
        }
    }

    fun installDownloadedUpdate(context: Context) {
        val (release, apkFile) = when (val current = appUpdateFlow.value) {
            is AppUpdateState.ReadyToInstall -> current.release to current.apkFile
            is AppUpdateState.NeedsPermission -> current.release to current.apkFile
            else -> return
        }
        if (!githubUpdateClient.canRequestPackageInstalls()) {
            appUpdateFlow.value = AppUpdateState.NeedsPermission(release, apkFile)
            return
        }
        try {
            context.startActivity(githubUpdateClient.installerIntent(apkFile))
        } catch (e: Exception) {
            appUpdateFlow.value = AppUpdateState.Error(e.message ?: "Unable to open Android's installer")
        }
    }

    fun installPermissionSettingsIntent() = githubUpdateClient.installPermissionSettingsIntent()

    fun updateThreshold(value: Double) {
        viewModelScope.launch {
            settingsRepository.setGmpThresholdPercent(value)
        }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setNotificationsEnabled(enabled)
        }
    }

    fun setDarkMode(mode: DarkModePreference) {
        viewModelScope.launch {
            settingsRepository.setDarkMode(mode)
        }
    }

    fun setDailyMonitoringEnabled(context: android.content.Context, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDailyMonitoringEnabled(enabled)
            val current = settingsRepository.getSettings()
            if (enabled) {
                WorkScheduler.scheduleDailyMonitoring(
                    context = context,
                    hourIst = current.monitoringHourIst,
                    minuteIst = current.monitoringMinuteIst,
                    notificationHourIst = current.notificationHourIst,
                    notificationMinuteIst = current.notificationMinuteIst
                )
            } else {
                WorkScheduler.cancelDailyMonitoring(context)
            }
        }
    }

    fun setMonitoringTime(context: Context, hour: Int, minute: Int) {
        viewModelScope.launch {
            settingsRepository.setMonitoringTimeIst(hour, minute)
            val current = settingsRepository.getSettings()
            if (current.dailyMonitoringEnabled) {
                WorkScheduler.scheduleDailyMonitoring(
                    context,
                    current.monitoringHourIst,
                    current.monitoringMinuteIst,
                    current.notificationHourIst,
                    current.notificationMinuteIst
                )
            }
        }
    }

    fun setNotificationTime(context: Context, hour: Int, minute: Int) {
        viewModelScope.launch {
            settingsRepository.setNotificationTimeIst(hour, minute)
            val current = settingsRepository.getSettings()
            if (current.dailyMonitoringEnabled) {
                WorkScheduler.scheduleThresholdNotification(
                    context,
                    current.notificationHourIst,
                    current.notificationMinuteIst
                )
            }
        }
    }

    class Factory(
        private val settingsRepository: SettingsRepository,
        private val sourceManagerRepository: SourceManagerRepository,
        private val notificationHelper: NotificationHelper,
        private val githubUpdateClient: GithubUpdateClient
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(
                settingsRepository,
                sourceManagerRepository,
                notificationHelper,
                githubUpdateClient
            ) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenSourceManager: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var thresholdInput by remember(state.settings.gmpThresholdPercent) {
        val v = state.settings.gmpThresholdPercent
        mutableStateOf(if (v % 1.0 == 0.0) v.toInt().toString() else v.toString())
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.recheckPermission()
    }
    val installPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.installDownloadedUpdate(context)
    }

    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = { viewModel.refresh() },
        modifier = modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("settings_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Appearance
            item {
                FinancialCard {
                    Text("Appearance", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DarkModePreference.entries.forEach { mode ->
                            FilterChip(
                                selected = state.settings.darkMode == mode,
                                onClick = { viewModel.setDarkMode(mode) },
                                label = { Text(mode.label, maxLines = 1) }
                            )
                        }
                    }
                }
            }

            // Notifications
            item {
                FinancialCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Notifications", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "IPO closing alerts and GMP availability updates.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.settings.notificationsEnabled,
                            onCheckedChange = { viewModel.setNotificationsEnabled(it) }
                        )
                    }

                    if (!state.hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Grant Notification Permission")
                        }
                    }
                }
            }

            // GMP Alert Threshold
            item {
                FinancialCard {
                    Text("GMP Alert Threshold", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Closing-today IPOs above this percentage are highlighted and can trigger an alert.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = thresholdInput,
                            onValueChange = { thresholdInput = it },
                            label = { Text("Threshold (%)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            thresholdInput.toDoubleOrNull()?.let { viewModel.updateThreshold(it) }
                        }) { Text("Save") }
                    }
                }
            }

            // Monitoring time
            item {
                FinancialCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Monitoring Time", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Choose when IPO data is checked and when qualifying alerts are sent. Device conditions can delay background activity.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.settings.dailyMonitoringEnabled,
                            onCheckedChange = { viewModel.setDailyMonitoringEnabled(context, it) }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Daily check", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = {
                            TimePickerDialog(
                                context,
                                { _, hour, minute -> viewModel.setMonitoringTime(context, hour, minute) },
                                state.settings.monitoringHourIst,
                                state.settings.monitoringMinuteIst,
                                false
                            ).show()
                        }) {
                            Text(formatTime(state.settings.monitoringHourIst, state.settings.monitoringMinuteIst))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Alert time", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = {
                            TimePickerDialog(
                                context,
                                { _, hour, minute -> viewModel.setNotificationTime(context, hour, minute) },
                                state.settings.notificationHourIst,
                                state.settings.notificationMinuteIst,
                                false
                            ).show()
                        }) {
                            Text(formatTime(state.settings.notificationHourIst, state.settings.notificationMinuteIst))
                        }
                    }
                    Text("All times are IST.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Spacer(modifier = Modifier.height(10.dp))
                    state.settings.lastDailyRunAt?.let { lastAt ->
                        InfoKeyValueRow("Last Monitoring Run", IstTimeUtils.formatDateTimeDisplay(lastAt))
                    }
                    state.settings.lastDailyRunSummary?.let { summary ->
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    OutlinedButton(
                        onClick = { WorkScheduler.triggerImmediateMonitoringRun(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Run Monitoring Check Now")
                    }
                }
            }

            // GMP Source Manager shortcut + summary
            item {
                FinancialCard(onClick = onOpenSourceManager) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("GMP Source Manager", style = MaterialTheme.typography.titleMedium)
                            val enabledCount = state.sources.count { it.isEnabled }
                            Text(
                                text = "$enabledCount of ${state.sources.size} sources enabled • Configure priority & status",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Open Source Manager"
                        )
                    }
                }
            }

            // App Information
            item {
                FinancialCard {
                    Text("App Information", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    InfoKeyValueRow("Application", "IPO Monitor")
                    InfoKeyValueRow("Version", BuildConfig.VERSION_NAME)
                    Spacer(modifier = Modifier.height(4.dp))
                    when (val updateState = state.appUpdateState) {
                        AppUpdateState.Idle -> Unit
                        AppUpdateState.Checking -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.height(20.dp), strokeWidth = 2.dp)
                            Text("Checking for updates…", style = MaterialTheme.typography.bodyMedium)
                        }
                        is AppUpdateState.UpToDate -> Text(
                            "You’re up to date (version ${updateState.latestVersion}).",
                            style = MaterialTheme.typography.bodySmall
                        )
                        is AppUpdateState.Available -> {
                            Text("Version ${updateState.release.versionName} is available.")
                            Spacer(modifier = Modifier.height(6.dp))
                            Button(onClick = viewModel::downloadAppUpdate, modifier = Modifier.fillMaxWidth()) {
                                Text("Download update")
                            }
                        }
                        is AppUpdateState.Downloading -> {
                            Text("Downloading version ${updateState.release.versionName}…")
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { updateState.progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("${(updateState.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                        }
                        is AppUpdateState.ReadyToInstall -> {
                            Text("Version ${updateState.release.versionName} is downloaded and verified.")
                            Spacer(modifier = Modifier.height(6.dp))
                            Button(
                                onClick = { viewModel.installDownloadedUpdate(context) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Install update") }
                        }
                        is AppUpdateState.NeedsPermission -> {
                            Text("Allow IPO Monitor to install updates. Android will ask you to confirm installation.")
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = {
                                    installPermissionLauncher.launch(viewModel.installPermissionSettingsIntent())
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Allow app installs") }
                        }
                        is AppUpdateState.Error -> Text(
                            updateState.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (state.appUpdateState !is AppUpdateState.Checking &&
                        state.appUpdateState !is AppUpdateState.Downloading
                    ) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = viewModel::checkForAppUpdates,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Check for updates") }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "GMP is unofficial, unregulated market sentiment and is not a guarantee of listing gains.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
