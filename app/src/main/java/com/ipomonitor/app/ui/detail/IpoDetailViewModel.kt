package com.ipomonitor.app.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.GmpSourceEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.database.entities.IpoSourceLinkEntity
import com.ipomonitor.app.data.database.entities.SubscriptionEntity
import com.ipomonitor.app.data.repositories.IpoRepository
import com.ipomonitor.app.data.repositories.SettingsRepository
import com.ipomonitor.app.data.repositories.SourceManagerRepository
import com.ipomonitor.app.utils.GmpCalculator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class IpoDetailUiState(
    val ipo: IpoEntity? = null,
    val latestGmp: GmpRecordEntity? = null,
    val computedGmpPercent: Double? = null,
    val isGmpStale: Boolean = false,
    val isAboveThreshold: Boolean = false,
    val gmpHistory: List<GmpRecordEntity> = emptyList(),
    val manualRecords: List<GmpRecordEntity> = emptyList(),
    val subscription: SubscriptionEntity? = null,
    val sources: List<GmpSourceEntity> = emptyList(),
    val sourceLinks: Map<String, IpoSourceLinkEntity> = emptyMap(),
    val isRefreshing: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class IpoDetailViewModel(
    private val ipoId: String,
    private val ipoRepository: IpoRepository,
    sourceManagerRepository: SourceManagerRepository,
    settingsRepository: SettingsRepository
) : ViewModel() {

    private val isRefreshingFlow = MutableStateFlow(false)
    private val statusMessageFlow = MutableStateFlow<String?>(null)
    private val errorMessageFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<IpoDetailUiState> = combine(
        ipoRepository.observeIpoWithDetails(ipoId),
        ipoRepository.observeGmpHistory(ipoId),
        sourceManagerRepository.observeSources(),
        settingsRepository.settingsFlow,
        combine(isRefreshingFlow, statusMessageFlow, errorMessageFlow) { r, s, e -> Triple(r, s, e) }
    ) { details, history, sources, settings, flags ->
        val (refreshing, statusMsg, errorMsg) = flags
        val ipo = details?.ipo
        val latest = history.maxByOrNull { it.fetchedAt }
        val pct = latest?.let {
            GmpCalculator.calculatePercentage(it.gmpRupees, ipo?.issuePrice) ?: it.gmpPercentage
        }
        val refTs = latest?.let { it.sourceUpdatedAt ?: it.fetchedAt }
        val now = System.currentTimeMillis()
        IpoDetailUiState(
            ipo = ipo,
            latestGmp = latest,
            computedGmpPercent = pct,
            isGmpStale = latest != null && GmpCalculator.isStale(refTs, now),
            isAboveThreshold = GmpCalculator.isStrictlyAboveThreshold(pct, settings.gmpThresholdPercent),
            gmpHistory = history,
            manualRecords = history.filter { it.isManualEntry }.sortedByDescending { it.fetchedAt },
            subscription = details?.subscription,
            sources = sources,
            sourceLinks = details?.sourceLinks?.associateBy { it.sourceId }.orEmpty(),
            isRefreshing = refreshing,
            statusMessage = statusMsg,
            errorMessage = errorMsg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = IpoDetailUiState()
    )

    fun refresh() {
        if (isRefreshingFlow.value) return
        viewModelScope.launch {
            isRefreshingFlow.value = true
            errorMessageFlow.value = null
            statusMessageFlow.value = null
            val result = ipoRepository.refreshSingleIpo(ipoId)
            result.onSuccess { msg ->
                statusMessageFlow.value = msg
            }.onFailure { err ->
                errorMessageFlow.value = err.message ?: "Unable to refresh GMP. Showing saved data."
            }
            isRefreshingFlow.value = false
        }
    }

    fun saveManualGmp(gmpRupees: Double, notes: String?) {
        viewModelScope.launch {
            val res = ipoRepository.saveManualGmp(ipoId, gmpRupees, notes)
            res.onSuccess {
                statusMessageFlow.value = "Manual GMP saved"
                errorMessageFlow.value = null
            }.onFailure { err ->
                errorMessageFlow.value = err.message
            }
        }
    }

    fun updateManualGmp(recordId: Long, gmpRupees: Double, notes: String?) {
        viewModelScope.launch {
            val res = ipoRepository.updateManualGmp(recordId, gmpRupees, notes)
            res.onSuccess {
                statusMessageFlow.value = "Manual GMP updated"
                errorMessageFlow.value = null
            }.onFailure { err ->
                errorMessageFlow.value = err.message
            }
        }
    }

    fun deleteManualGmp(recordId: Long) {
        viewModelScope.launch {
            ipoRepository.deleteManualGmp(recordId)
            statusMessageFlow.value = "Manual GMP record deleted"
        }
    }

    class Factory(
        private val ipoId: String,
        private val ipoRepository: IpoRepository,
        private val sourceManagerRepository: SourceManagerRepository,
        private val settingsRepository: SettingsRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return IpoDetailViewModel(ipoId, ipoRepository, sourceManagerRepository, settingsRepository) as T
        }
    }
}
