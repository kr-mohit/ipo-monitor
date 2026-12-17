package com.ipomonitor.app.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.repositories.IpoRepository
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.ui.components.EmptyStateBox
import com.ipomonitor.app.ui.components.ErrorBanner
import com.ipomonitor.app.ui.components.FinancialCard
import com.ipomonitor.app.ui.components.GmpTrendChart
import com.ipomonitor.app.ui.components.InfoKeyValueRow
import com.ipomonitor.app.ui.components.StatusPill
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HistoryIpoItem(
    val ipoId: String,
    val ipoName: String,
    val companyName: String,
    val issuePrice: Double?,
    val closingDate: String?,
    val lastGmp: GmpRecordEntity?,
    val lastGmpPercent: Double?,
    val gmpHistory: List<GmpRecordEntity>,
    val actualListingPrice: Double?,
    val actualListingGainPercent: Double?,
    val status: IpoStatus
)

data class HistoryUiState(
    val items: List<HistoryIpoItem> = emptyList(),
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null
)

class HistoryViewModel(
    private val ipoRepository: IpoRepository
) : ViewModel() {

    private val isRefreshingFlow = MutableStateFlow(false)
    private val errorMessageFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<HistoryUiState> = combine(
        ipoRepository.observeAllIposWithDetails(),
        isRefreshingFlow,
        errorMessageFlow
    ) { all, refreshing, err ->
        val today = IstTimeUtils.todayIst()
        val closedItems = all.filter { entry ->
            val close = IstTimeUtils.parseIsoDate(entry.ipo.closingDate)
            entry.ipo.status == IpoStatus.CLOSED ||
                entry.ipo.status == IpoStatus.LISTED ||
                (close != null && close.isBefore(today))
        }.map { entry ->
            val latest = entry.gmpRecords.maxByOrNull { it.fetchedAt }
            val pct = latest?.let {
                it.gmpPercentage ?: GmpCalculator.calculatePercentage(it.gmpRupees, entry.ipo.issuePrice)
            }
            HistoryIpoItem(
                ipoId = entry.ipo.id,
                ipoName = entry.ipo.ipoName,
                companyName = entry.ipo.companyName,
                issuePrice = entry.ipo.issuePrice,
                closingDate = entry.ipo.closingDate,
                lastGmp = latest,
                lastGmpPercent = pct,
                gmpHistory = entry.gmpRecords,
                actualListingPrice = entry.ipo.actualListingPrice,
                actualListingGainPercent = entry.ipo.actualListingGainPercent,
                status = entry.ipo.status
            )
        }.sortedByDescending { it.closingDate ?: "" }

        HistoryUiState(
            items = closedItems,
            isRefreshing = refreshing,
            errorMessage = err
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HistoryUiState()
    )

    fun refresh() {
        if (isRefreshingFlow.value) return
        viewModelScope.launch {
            isRefreshingFlow.value = true
            errorMessageFlow.value = null
            try {
                val summary = ipoRepository.refreshAllListingsAndGmp(resolveClosingTodayViaFallback = false)
                errorMessageFlow.value = summary.errorMessage
            } catch (e: Exception) {
                errorMessageFlow.value = e.message ?: "Unable to refresh history."
            } finally {
                isRefreshingFlow.value = false
            }
        }
    }

    class Factory(private val ipoRepository: IpoRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HistoryViewModel(ipoRepository) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    onIpoClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(modifier = modifier.fillMaxSize()) {
        state.errorMessage?.let { ErrorBanner(it) }

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier.fillMaxSize()
        ) {
            if (state.items.isEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp)
                ) {
                    item {
                        EmptyStateBox(
                            title = "No Historical IPOs Yet",
                            subtitle = "Closed and listed IPOs along with saved GMP snapshots and actual listing results will appear here."
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.items, key = { it.ipoId }) { item ->
                        FinancialCard(onClick = { onIpoClick(item.ipoId) }) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.ipoName, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        item.companyName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    text = item.status.label,
                                    isGreen = (item.actualListingGainPercent ?: 0.0) > 0.0
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            InfoKeyValueRow(
                                "Issue Price",
                                item.issuePrice?.let { GmpCalculator.formatRupees(it) } ?: "Unavailable"
                            )
                            InfoKeyValueRow("Closing Date", IstTimeUtils.formatDateDisplay(item.closingDate))
                            InfoKeyValueRow(
                                "Estimated GMP (Last Recorded)",
                                if (item.lastGmp != null) {
                                    val pct = item.lastGmpPercent?.let { " (${GmpCalculator.formatPercentage(it)})" }.orEmpty()
                                    "${GmpCalculator.formatRupees(item.lastGmp.gmpRupees)}$pct"
                                } else {
                                    "GMP Unavailable"
                                }
                            )

                            if (item.actualListingPrice != null || item.actualListingGainPercent != null) {
                                HorizontalDivider(
                                    modifier = Modifier.height(1.dp),
                                    color = MaterialTheme.colorScheme.outline
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Actual Exchange Listing Result",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                item.actualListingPrice?.let {
                                    InfoKeyValueRow("Actual Listing Price", GmpCalculator.formatRupees(it))
                                }
                                item.actualListingGainPercent?.let { gain ->
                                    val sign = if (gain > 0) "+" else ""
                                    InfoKeyValueRow(
                                        "Actual Listing Gain / Loss",
                                        "$sign${GmpCalculator.formatPercentage(gain)}"
                                    )
                                }
                            }

                            if (item.gmpHistory.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                GmpTrendChart(
                                    records = item.gmpHistory,
                                    issuePrice = item.issuePrice
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
