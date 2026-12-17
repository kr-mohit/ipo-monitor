package com.ipomonitor.app.ui.notifications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ipomonitor.app.data.database.entities.NotificationRecordEntity
import com.ipomonitor.app.data.repositories.IpoRepository
import com.ipomonitor.app.domain.models.NotificationType
import com.ipomonitor.app.ui.components.EmptyStateBox
import com.ipomonitor.app.ui.components.FinancialCard
import com.ipomonitor.app.ui.components.StatusPill
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class NotificationHistoryUiState(
    val records: List<NotificationRecordEntity> = emptyList(),
    val isRefreshing: Boolean = false
)

class NotificationHistoryViewModel(
    ipoRepository: IpoRepository
) : ViewModel() {

    private val isRefreshingFlow = MutableStateFlow(false)

    val uiState: StateFlow<NotificationHistoryUiState> = combine(
        ipoRepository.observeNotifications(),
        isRefreshingFlow
    ) { records, refreshing ->
        NotificationHistoryUiState(records = records, isRefreshing = refreshing)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NotificationHistoryUiState()
    )

    fun refresh() {
        viewModelScope.launch {
            isRefreshingFlow.value = true
            delay(250)
            isRefreshingFlow.value = false
        }
    }

    class Factory(private val ipoRepository: IpoRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return NotificationHistoryViewModel(ipoRepository) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationHistoryScreen(
    viewModel: NotificationHistoryViewModel,
    onIpoClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = { viewModel.refresh() },
        modifier = modifier.fillMaxSize()
    ) {
        if (state.records.isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp)
            ) {
                item {
                    EmptyStateBox(
                        title = "No Notifications Recorded",
                        subtitle = "GMP threshold alerts and 3-cycle failure alerts will be logged here."
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(state.records, key = { it.id }) { record ->
                    FinancialCard(
                        highlightedGreen = record.notificationType == NotificationType.GMP_ABOVE_THRESHOLD,
                        onClick = { onIpoClick(record.ipoId) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = record.ipoName,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(
                                text = record.notificationType.label,
                                isGreen = record.notificationType == NotificationType.GMP_ABOVE_THRESHOLD
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        if (record.gmpPercentage != null) {
                            Text(
                                text = "GMP: ${GmpCalculator.formatPercentage(record.gmpPercentage)}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        record.sourceName?.let { src ->
                            Text(
                                text = "Source: $src",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = record.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = IstTimeUtils.formatDateTimeDisplay(record.createdAt),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val deliveryText = when {
                                record.deliverySucceeded -> "Delivered"
                                record.deliveryAttempted -> "Attempted (Permission/OS blocked)"
                                else -> "Logged (Alerts disabled)"
                            }
                            Text(
                                text = deliveryText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
