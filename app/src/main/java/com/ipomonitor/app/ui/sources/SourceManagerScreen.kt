package com.ipomonitor.app.ui.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ipomonitor.app.data.database.entities.GmpSourceEntity
import com.ipomonitor.app.data.repositories.SourceManagerRepository
import com.ipomonitor.app.data.sources.SourceAdapterRegistry
import com.ipomonitor.app.ui.components.ErrorBanner
import com.ipomonitor.app.ui.components.FinancialCard
import com.ipomonitor.app.ui.components.ElevatedPageHeader
import com.ipomonitor.app.ui.components.StatusPill
import com.ipomonitor.app.utils.BrokerLauncher
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SourceManagerUiState(
    val sources: List<GmpSourceEntity> = emptyList(),
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null
)

class SourceManagerViewModel(
    private val sourceManagerRepository: SourceManagerRepository,
    adapterRegistry: SourceAdapterRegistry
) : ViewModel() {

    val supportedAdapters: List<String> = adapterRegistry.allSupportedIdentifiers()
    private val isRefreshingFlow = MutableStateFlow(false)
    private val errorFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SourceManagerUiState> = combine(
        sourceManagerRepository.observeSources(),
        isRefreshingFlow,
        errorFlow
    ) { sources, refreshing, error ->
        SourceManagerUiState(sources = sources, isRefreshing = refreshing, errorMessage = error)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SourceManagerUiState()
    )

    fun refreshConnectivity() {
        if (isRefreshingFlow.value) return
        viewModelScope.launch {
            isRefreshingFlow.value = true
            errorFlow.value = null
            sourceManagerRepository.refreshConnectivityStatuses()
            isRefreshingFlow.value = false
        }
    }

    fun toggleEnabled(sourceId: String, enabled: Boolean) {
        viewModelScope.launch {
            sourceManagerRepository.setSourceEnabled(sourceId, enabled)
        }
    }

    fun movePriority(sourceId: String, direction: Int) {
        viewModelScope.launch {
            sourceManagerRepository.movePriority(sourceId, direction)
        }
    }

    fun addSource(name: String, url: String, adapterId: String) {
        viewModelScope.launch {
            val res = sourceManagerRepository.addSource(name, url, adapterId)
            res.onFailure { errorFlow.value = it.message }
                .onSuccess { errorFlow.value = null }
        }
    }

    fun removeSource(sourceId: String) {
        viewModelScope.launch {
            sourceManagerRepository.removeSource(sourceId)
        }
    }

    fun restoreDefaults() {
        viewModelScope.launch {
            sourceManagerRepository.restoreMissingBuiltInSources()
        }
    }

    class Factory(
        private val sourceManagerRepository: SourceManagerRepository,
        private val adapterRegistry: SourceAdapterRegistry
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SourceManagerViewModel(sourceManagerRepository, adapterRegistry) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceManagerScreen(
    viewModel: SourceManagerViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showAddDialog by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        topBar = {
            ElevatedPageHeader {
                TopAppBar(
                    title = { Text("GMP Source Manager") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        TextButton(onClick = { viewModel.restoreDefaults() }) {
                            Text("Restore")
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add GMP source")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            state.errorMessage?.let { ErrorBanner(it) }

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = { viewModel.refreshConnectivity() },
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(state.sources, key = { _, s -> s.id }) { index, source ->
                        FinancialCard(highlightedGreen = source.isEnabled && source.lastError == null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${index + 1}. ${source.sourceName}",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = source.sourceUrl,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                                Switch(
                                    checked = source.isEnabled,
                                    onCheckedChange = { viewModel.toggleEnabled(source.id, it) }
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPill(
                                    text = source.lastStatus,
                                    isGreen = source.lastError == null && source.lastSuccessfulFetch != null
                                )
                                Text(
                                    text = source.lastSuccessfulFetch?.let {
                                        "Last OK: ${IstTimeUtils.formatDateTimeDisplay(it)}"
                                    } ?: "Not fetched yet",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            source.lastError?.let { err ->
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Last note: $err",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row {
                                    IconButton(
                                        onClick = { viewModel.movePriority(source.id, -1) },
                                        enabled = index > 0
                                    ) {
                                        Icon(Icons.Default.ArrowUpward, contentDescription = "Move up")
                                    }
                                    IconButton(
                                        onClick = { viewModel.movePriority(source.id, 1) },
                                        enabled = index < state.sources.lastIndex
                                    ) {
                                        Icon(Icons.Default.ArrowDownward, contentDescription = "Move down")
                                    }
                                    IconButton(onClick = { viewModel.removeSource(source.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Remove source")
                                    }
                                }

                                OutlinedButton(
                                    onClick = { BrokerLauncher.openUrl(context, source.sourceUrl) }
                                ) {
                                    Text("Website")
                                    Icon(
                                        Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = "Open website",
                                        modifier = Modifier.padding(start = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddSourceDialog(
            supportedAdapters = viewModel.supportedAdapters,
            onDismiss = { showAddDialog = false },
            onAdd = { name, url, adapterId ->
                viewModel.addSource(name, url, adapterId)
                showAddDialog = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSourceDialog(
    supportedAdapters: List<String>,
    onDismiss: () -> Unit,
    onAdd: (String, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("https://") }
    var selectedAdapter by remember { mutableStateOf(supportedAdapters.firstOrNull() ?: "custom") }
    var dropdownExpanded by remember { mutableStateOf(false) }

    val adapterChoices = supportedAdapters + "custom (requires dedicated parser)"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add GMP Source") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Only supported adapters parse GMP automatically. Arbitrary new websites require a dedicated parser.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Source Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Official HTTPS URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                ExposedDropdownMenuBox(
                    expanded = dropdownExpanded,
                    onExpandedChange = { dropdownExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedAdapter,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Parser Adapter") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = dropdownExpanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    )
                    ExposedDropdownMenu(
                        expanded = dropdownExpanded,
                        onDismissRequest = { dropdownExpanded = false }
                    ) {
                        adapterChoices.forEach { choice ->
                            DropdownMenuItem(
                                text = { Text(choice) },
                                onClick = {
                                    selectedAdapter = if (choice.startsWith("custom")) "custom" else choice
                                    dropdownExpanded = false
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(name, url, selectedAdapter) }) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
