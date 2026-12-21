package com.ipomonitor.app.ui.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.ui.components.EmptyStateBox
import com.ipomonitor.app.ui.components.ErrorBanner
import com.ipomonitor.app.ui.components.FinancialCard
import com.ipomonitor.app.ui.components.ElevatedPageHeader
import com.ipomonitor.app.ui.components.GmpTrendChart
import com.ipomonitor.app.ui.components.InfoKeyValueRow
import com.ipomonitor.app.ui.components.StatusPill
import com.ipomonitor.app.ui.theme.WarningAmberBgDark
import com.ipomonitor.app.ui.theme.WarningAmberBgLight
import com.ipomonitor.app.ui.theme.WarningAmberDark
import com.ipomonitor.app.ui.theme.WarningAmberLight
import com.ipomonitor.app.utils.BrokerLauncher
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import com.ipomonitor.app.utils.ShareHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IpoDetailScreen(
    viewModel: IpoDetailViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showManualDialog by remember { mutableStateOf(false) }
    var editingManualRecord by remember { mutableStateOf<GmpRecordEntity?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = {
            ElevatedPageHeader {
                TopAppBar(
                    title = {
                        Text(
                            text = state.ipo?.ipoName ?: "IPO Details",
                            maxLines = 1
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val ipo = state.ipo
            if (ipo == null) {
                EmptyStateBox(
                    title = "IPO Not Found",
                    subtitle = "Pull down or return to Home to refresh IPO listings."
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("detail_list"),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    state.errorMessage?.let { msg ->
                        item { ErrorBanner(message = msg) }
                    }

                    // B. CURRENT GMP
                    item {
                        FinancialCard(highlightedGreen = state.isAboveThreshold) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Current GMP",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                TextButton(
                                    onClick = {
                                        editingManualRecord = null
                                        showManualDialog = true
                                    }
                                ) {
                                    Text("Enter Manually")
                                }
                            }

                            if (state.latestGmp == null) {
                                Text(
                                    text = "GMP Unavailable",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "No valid GMP is currently available from enabled sources.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                val gmp = state.latestGmp!!
                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = GmpCalculator.formatRupees(gmp.gmpRupees),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (state.isAboveThreshold) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                    if (state.computedGmpPercent != null) {
                                        Text(
                                            text = GmpCalculator.formatPercentage(state.computedGmpPercent),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (state.isAboveThreshold) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }

                                if (state.computedGmpPercent != null && ipo.issuePrice != null) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Calculated from retrieved GMP and ₹${ipo.issuePrice.toInt()} issue price",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (state.isGmpStale) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    val isDark = MaterialTheme.colorScheme.background.red < 0.2f
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isDark) WarningAmberBgDark else WarningAmberBgLight
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                Icons.Default.WarningAmber,
                                                contentDescription = null,
                                                tint = if (isDark) WarningAmberDark else WarningAmberLight
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Outdated GMP: last updated over 6 hours ago. Swipe down to refresh.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (isDark) WarningAmberDark else WarningAmberLight
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                Spacer(modifier = Modifier.height(8.dp))

                                val sourceLabel = if (gmp.isManualEntry) "Manually entered" else gmp.sourceName
                                val displayTs = gmp.sourceUpdatedAt ?: gmp.fetchedAt
                                Text(
                                    text = "Source: $sourceLabel",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Last updated: ${IstTimeUtils.formatDateTimeDisplay(displayTs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!gmp.isManualEntry && gmp.sourceUpdatedAt != null && gmp.sourceUpdatedAt != gmp.fetchedAt) {
                                    Text(
                                        text = "Retrieved: ${IstTimeUtils.formatDateTimeDisplay(gmp.fetchedAt)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            // Manual records management (edit/delete without affecting automated history)
                            if (state.manualRecords.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Manual Entries",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                state.manualRecords.forEach { rec ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "${GmpCalculator.formatRupees(rec.gmpRupees)} (${IstTimeUtils.formatDateDisplay(rec.snapshotDate)})",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Row {
                                            IconButton(onClick = {
                                                editingManualRecord = rec
                                                showManualDialog = true
                                            }) {
                                                Icon(Icons.Default.Edit, contentDescription = "Edit manual GMP")
                                            }
                                            IconButton(onClick = { viewModel.deleteManualGmp(rec.id) }) {
                                                Icon(Icons.Default.Delete, contentDescription = "Delete manual GMP")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // F. MANUAL GMP WEBSITE SHORTCUTS (shown whenever GMP is unavailable)
                    if (state.latestGmp == null && state.sources.isNotEmpty()) {
                        item {
                            FinancialCard {
                                Text(
                                    text = "Check GMP on other websites",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Opens the direct IPO page if verified, otherwise the website's IPO/GMP section.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(10.dp))

                                state.sources.forEach { source ->
                                    val targetUrl = state.sourceLinks[source.id]?.directUrl ?: source.sourceUrl
                                    OutlinedButton(
                                        onClick = { BrokerLauncher.openUrl(context, targetUrl) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(source.sourceName)
                                            Icon(
                                                Icons.AutoMirrored.Filled.OpenInNew,
                                                contentDescription = "Open ${source.sourceName}"
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // C. GMP TREND CHART
                    item {
                        FinancialCard {
                            Text(
                                text = "GMP Trend",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Tap a data point to inspect its date, ₹ GMP, and %.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            GmpTrendChart(
                                records = state.gmpHistory,
                                issuePrice = ipo.issuePrice
                            )
                        }
                    }

                    // D. SUBSCRIPTION INFORMATION
                    item {
                        FinancialCard {
                            Text(
                                text = "Subscription Information",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            val sub = state.subscription
                            if (sub == null || (sub.qib == null && sub.nii == null && sub.retail == null && sub.overall == null)) {
                                Text(
                                    text = "Subscription data unavailable",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                InfoKeyValueRow("QIB", sub.qib?.let { "${it}x" } ?: "Unavailable")
                                InfoKeyValueRow("NII", sub.nii?.let { "${it}x" } ?: "Unavailable")
                                InfoKeyValueRow("Retail", sub.retail?.let { "${it}x" } ?: "Unavailable")
                                InfoKeyValueRow("Overall", sub.overall?.let { "${it}x" } ?: "Unavailable")
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Updated: ${IstTimeUtils.formatDateTimeDisplay(sub.updatedAt)} • ${sub.sourceName}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // A. IPO INFORMATION
                    item {
                        FinancialCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "IPO Information",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                StatusPill(text = ipo.status.label, isGreen = state.isAboveThreshold)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            InfoKeyValueRow("IPO Name", ipo.ipoName)
                            InfoKeyValueRow("Company", ipo.companyName)
                            InfoKeyValueRow(
                                "Issue Price",
                                ipo.issuePrice?.let { GmpCalculator.formatRupees(it) } ?: ipo.priceBand ?: "TBA"
                            )
                            InfoKeyValueRow("Opening Date", IstTimeUtils.formatDateDisplay(ipo.openingDate))
                            InfoKeyValueRow("Closing Date", IstTimeUtils.formatDateDisplay(ipo.closingDate))
                            InfoKeyValueRow("Listing Date", IstTimeUtils.formatDateDisplay(ipo.listingDate))
                            InfoKeyValueRow("Lot Size", ipo.lotSize?.let { "$it shares" } ?: "TBA")
                            InfoKeyValueRow("Issue Size", ipo.issueSize ?: "Unavailable")
                            ipo.exchange?.let { InfoKeyValueRow("Exchange", it) }
                            ipo.allotmentDate?.let {
                                InfoKeyValueRow("Allotment Date", IstTimeUtils.formatDateDisplay(it))
                            }
                        }
                    }

                    // 5. BROKER SHORTCUTS ("Apply Using")
                    item {
                        BrokerShortcutsCard()
                    }

                    // 6. SHARE IPO FEATURE
                    item {
                        Button(
                            onClick = { ShareHelper.shareIpo(context, ipo, state.latestGmp) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Share IPO")
                        }
                    }
                }
            }
        }
    }

    if (showManualDialog) {
        ManualGmpEntryDialog(
            initialRecord = editingManualRecord,
            onDismiss = { showManualDialog = false },
            onSave = { rupees, notes ->
                val editRec = editingManualRecord
                if (editRec != null) {
                    viewModel.updateManualGmp(editRec.id, rupees, notes)
                } else {
                    viewModel.saveManualGmp(rupees, notes)
                }
                showManualDialog = false
            }
        )
    }
}

@Composable
private fun BrokerShortcutsCard() {
    val context = LocalContext.current
    var showOverflow by remember { mutableStateOf(false) }

    FinancialCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Apply Using",
                style = MaterialTheme.typography.titleMedium
            )
            Box {
                IconButton(onClick = { showOverflow = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More brokers")
                }
                DropdownMenu(
                    expanded = showOverflow,
                    onDismissRequest = { showOverflow = false }
                ) {
                    BrokerLauncher.overflowBrokers().forEach { broker ->
                        DropdownMenuItem(
                            text = { Text(broker.name) },
                            onClick = {
                                showOverflow = false
                                BrokerLauncher.openBrokerIpoSection(context, broker)
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BrokerLauncher.primaryBrokers().forEach { broker ->
                OutlinedButton(
                    onClick = { BrokerLauncher.openBrokerIpoSection(context, broker) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text(broker.name, maxLines = 1)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Opens the broker's official IPO section. You must complete and authorize your application manually.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ManualGmpEntryDialog(
    initialRecord: GmpRecordEntity?,
    onDismiss: () -> Unit,
    onSave: (Double, String?) -> Unit
) {
    var gmpInput by remember {
        mutableStateOf(initialRecord?.gmpRupees?.let {
            if (it % 1.0 == 0.0) it.toInt().toString() else it.toString()
        }.orEmpty())
    }
    var notesInput by remember { mutableStateOf(initialRecord?.notes.orEmpty()) }
    var inputError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialRecord == null) "Enter Manual GMP" else "Edit Manual GMP") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Manual entries are labeled \"Manually entered\" and never attributed to any website.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = gmpInput,
                    onValueChange = {
                        gmpInput = it
                        inputError = null
                    },
                    label = { Text("GMP in ₹") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = inputError != null,
                    supportingText = inputError?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notesInput,
                    onValueChange = { notesInput = it },
                    label = { Text("Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsed = gmpInput.trim().toDoubleOrNull()
                if (parsed == null || !GmpCalculator.isValidGmpRupees(parsed)) {
                    inputError = "Enter a valid numeric GMP in rupees"
                } else {
                    onSave(parsed, notesInput)
                }
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
