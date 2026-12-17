package com.ipomonitor.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ipomonitor.app.data.database.dao.IpoWithDetails
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.repositories.IpoRepository
import com.ipomonitor.app.data.repositories.SettingsRepository
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HomeTab(val title: String) {
    CLOSING_TODAY("Closing Today"),
    UPCOMING("Upcoming"),
    RECENT("Recent")
}

data class HomeIpoItem(
    val ipoId: String,
    val ipoName: String,
    val companyName: String,
    val openingDate: String?,
    val closingDate: String?,
    val issuePrice: Double?,
    val priceBand: String?,
    val latestGmp: GmpRecordEntity?,
    val computedGmpPercent: Double?,
    val isAboveThreshold: Boolean,
    val isStale: Boolean,
    val status: IpoStatus
)

data class HomeUiState(
    val selectedTab: HomeTab = HomeTab.CLOSING_TODAY,
    val closingToday: List<HomeIpoItem> = emptyList(),
    val upcoming: List<HomeIpoItem> = emptyList(),
    val recent: List<HomeIpoItem> = emptyList(),
    val thresholdPercent: Double = 20.0,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null
)

class HomeViewModel(
    private val ipoRepository: IpoRepository,
    settingsRepository: SettingsRepository,
    autoRefreshOnInit: Boolean = true
) : ViewModel() {

    private val selectedTabFlow = MutableStateFlow(HomeTab.CLOSING_TODAY)
    private val isRefreshingFlow = MutableStateFlow(false)
    private val errorMessageFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<HomeUiState> = combine(
        ipoRepository.observeAllIposWithDetails(),
        settingsRepository.settingsFlow,
        selectedTabFlow,
        isRefreshingFlow,
        errorMessageFlow
    ) { allIpos, settings, tab, refreshing, errorMsg ->
        val today = IstTimeUtils.todayIst()
        val todayIso = IstTimeUtils.toIsoDate(today)
        val now = System.currentTimeMillis()
        val threshold = settings.gmpThresholdPercent

        val mapped = allIpos.map { entry ->
            val latestGmp = entry.gmpRecords.maxByOrNull { it.fetchedAt }
            val pct = latestGmp?.let {
                it.gmpPercentage ?: GmpCalculator.calculatePercentage(it.gmpRupees, entry.ipo.issuePrice)
            }
            val refTs = latestGmp?.let { it.sourceUpdatedAt ?: it.fetchedAt }
            HomeIpoItem(
                ipoId = entry.ipo.id,
                ipoName = entry.ipo.ipoName,
                companyName = entry.ipo.companyName,
                openingDate = entry.ipo.openingDate,
                closingDate = entry.ipo.closingDate,
                issuePrice = entry.ipo.issuePrice,
                priceBand = entry.ipo.priceBand,
                latestGmp = latestGmp,
                computedGmpPercent = pct,
                isAboveThreshold = GmpCalculator.isStrictlyAboveThreshold(pct, threshold),
                isStale = latestGmp != null && GmpCalculator.isStale(refTs, now),
                status = entry.ipo.status
            )
        }

        val closingToday = mapped.filter { it.closingDate == todayIso }
            .sortedByDescending { it.computedGmpPercent ?: Double.NEGATIVE_INFINITY }

        val upcoming = mapped.filter { item ->
            if (item.closingDate == todayIso) return@filter false
            val closeDate = IstTimeUtils.parseIsoDate(item.closingDate)
            val openDate = IstTimeUtils.parseIsoDate(item.openingDate)
            when {
                item.status == IpoStatus.CLOSED || item.status == IpoStatus.LISTED -> false
                closeDate != null && closeDate.isAfter(today) -> true
                openDate != null && !openDate.isBefore(today) -> true
                else -> item.status == IpoStatus.UPCOMING || item.status == IpoStatus.OPEN
            }
        }.sortedWith(compareBy<HomeIpoItem> { it.openingDate ?: "9999-99-99" }.thenBy { it.ipoName })

        val recent = mapped.filter { item ->
            if (item.closingDate == todayIso) return@filter false
            val closeDate = IstTimeUtils.parseIsoDate(item.closingDate)
            item.status == IpoStatus.CLOSED ||
                item.status == IpoStatus.LISTED ||
                (closeDate != null && closeDate.isBefore(today))
        }.sortedByDescending { it.closingDate ?: "" }

        HomeUiState(
            selectedTab = tab,
            closingToday = closingToday,
            upcoming = upcoming,
            recent = recent,
            thresholdPercent = threshold,
            isRefreshing = refreshing,
            errorMessage = errorMsg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HomeUiState()
    )

    init {
        if (autoRefreshOnInit) {
            refresh(initial = true)
        }
    }

    fun selectTab(tab: HomeTab) {
        selectedTabFlow.value = tab
    }

    fun refresh(initial: Boolean = false) {
        if (isRefreshingFlow.value) return
        viewModelScope.launch {
            isRefreshingFlow.value = true
            if (!initial) errorMessageFlow.value = null
            try {
                val summary = ipoRepository.refreshAllListingsAndGmp(resolveClosingTodayViaFallback = true)
                errorMessageFlow.value = summary.errorMessage
            } catch (e: Exception) {
                errorMessageFlow.value = e.message ?: "Unable to refresh IPO data. Showing saved local records."
            } finally {
                isRefreshingFlow.value = false
            }
        }
    }

    class Factory(
        private val ipoRepository: IpoRepository,
        private val settingsRepository: SettingsRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(ipoRepository, settingsRepository) as T
        }
    }
}
