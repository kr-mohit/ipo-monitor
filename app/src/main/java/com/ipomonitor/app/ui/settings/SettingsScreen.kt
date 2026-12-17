package com.ipomonitor.app.ui.settings

import android.Manifest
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val sources: List<GmpSourceEntity> = emptyList(),
    val hasNotificationPermission: Boolean = true,
    val isRefreshing: Boolean = false
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val sourceManagerRepository: SourceManagerRepository,
    private val notificationHelper: NotificationHelper
) : ViewModel() {

    private val isRefreshingFlow = MutableStateFlow(false)
    private val permissionFlow = MutableStateFlow(notificationHelper.hasNotificationPermission())

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settingsFlow,
        sourceManagerRepository.observeSources(),
        permissionFlow,
        isRefreshingFlow
    ) { settings, sources, hasPerm, refreshing ->
        SettingsUiState(
            settings = settings,
            sources = sources,
            hasNotificationPermission = hasPerm,
            isRefreshing = refreshing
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
                    minuteIst = current.monitoringMinuteIst
                )
            } else {
                WorkScheduler.cancelDailyMonitoring(context)
            }
        }
    }

    class Factory(
        private val settingsRepository: SettingsRepository,
        private val sourceManagerRepository: SourceManagerRepository,
        private val notificationHelper: NotificationHelper
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(settingsRepository, sourceManagerRepository, notificationHelper) as T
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
            // GMP Threshold
            item {
                FinancialCard {
                    Text("GMP Alert Threshold", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Closing-today IPOs with GMP strictly above this percentage trigger alerts and green highlights.",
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
                        Button(
                            onClick = {
                                thresholdInput.toDoubleOrNull()?.let { viewModel.updateThreshold(it) }
                            }
                        ) {
                            Text("Save")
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
                                text = "Send GMP threshold alerts and 3-cycle unavailable alerts.",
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

            // Dark Mode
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

            // Monitoring Preferences
            item {
                FinancialCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Daily Noon Monitoring (~12 PM IST)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Uses WorkManager. Android Doze mode and battery optimization can delay exact execution time.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.settings.dailyMonitoringEnabled,
                            onCheckedChange = { viewModel.setDailyMonitoringEnabled(context, it) }
                        )
                    }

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

            // App Information
            item {
                FinancialCard {
                    Text("App Information", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    InfoKeyValueRow("Application", "IPO Monitor")
                    InfoKeyValueRow("Version", BuildConfig.VERSION_NAME)
                    InfoKeyValueRow("Storage", "Local Room Database (₹0 cost)")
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
