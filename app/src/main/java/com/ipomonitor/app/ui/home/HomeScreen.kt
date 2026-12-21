package com.ipomonitor.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.ipomonitor.app.ui.components.EmptyStateBox
import com.ipomonitor.app.ui.components.ErrorBanner
import com.ipomonitor.app.ui.components.FinancialCard
import com.ipomonitor.app.ui.components.StatusPill
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onIpoClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(pageCount = { HomeTab.entries.size })
    val scope = rememberCoroutineScope()

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                HomeTab.entries.getOrNull(page)?.let { tab ->
                    if (tab != state.selectedTab) viewModel.selectTab(tab)
                }
            }
    }
    LaunchedEffect(state.selectedTab) {
        if (pagerState.currentPage != state.selectedTab.ordinal) {
            pagerState.animateScrollToPage(state.selectedTab.ordinal)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        TabRow(
            selectedTabIndex = state.selectedTab.ordinal,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            HomeTab.entries.forEach { tab ->
                val count = when (tab) {
                    HomeTab.CLOSING_TODAY -> state.closingToday.size
                    HomeTab.UPCOMING -> state.upcoming.size
                    HomeTab.RECENT -> state.recent.size
                }
                Tab(
                    selected = state.selectedTab == tab,
                    onClick = { scope.launch { pagerState.animateScrollToPage(tab.ordinal) } },
                    text = {
                        Text(
                            text = if (count > 0) "${tab.title} ($count)" else tab.title,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }
                )
            }
        }

        state.errorMessage?.let { msg ->
            ErrorBanner(message = msg)
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val tab = HomeTab.entries[page]
            val listState = rememberLazyListState()
            val activeList = when (tab) {
                HomeTab.CLOSING_TODAY -> state.closingToday
                HomeTab.UPCOMING -> state.upcoming
                HomeTab.RECENT -> state.recent
            }

            LaunchedEffect(tab) { listState.scrollToItem(0) }
            LaunchedEffect(state.isRefreshing) {
                if (!state.isRefreshing) listState.animateScrollToItem(0)
            }

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = { viewModel.refresh(initial = false) },
                modifier = Modifier.fillMaxSize()
            ) {
                if (activeList.isEmpty()) {
                    val (title, subtitle) = when (tab) {
                        HomeTab.CLOSING_TODAY ->
                            "No IPOs Closing Today" to "Swipe down to refresh live IPO schedules and GMP."
                        HomeTab.UPCOMING ->
                            "No Upcoming IPOs Found" to "Swipe down to fetch upcoming mainboard and SME IPOs."
                        HomeTab.RECENT ->
                            "No Recent IPOs Recorded" to "Recently closed IPOs will appear here once loaded."
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
                        contentPadding = PaddingValues(16.dp)
                    ) {
                        item { EmptyStateBox(title = title, subtitle = subtitle) }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(activeList, key = { it.ipoId }) { item ->
                            when (tab) {
                                HomeTab.CLOSING_TODAY -> ClosingTodayCard(
                                    item = item,
                                    thresholdPercent = state.thresholdPercent,
                                    onClick = { onIpoClick(item.ipoId) }
                                )
                                HomeTab.UPCOMING -> UpcomingIpoCard(
                                    item = item,
                                    onClick = { onIpoClick(item.ipoId) }
                                )
                                HomeTab.RECENT -> RecentIpoCard(
                                    item = item,
                                    onClick = { onIpoClick(item.ipoId) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClosingTodayCard(
    item: HomeIpoItem,
    thresholdPercent: Double,
    onClick: () -> Unit
) {
    val thresholdLabel = if (thresholdPercent % 1.0 == 0.0) {
        "${thresholdPercent.toInt()}%"
    } else {
        "$thresholdPercent%"
    }

    FinancialCard(
        highlightedGreen = item.isAboveThreshold,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.ipoName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.companyName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (item.latestGmp == null) {
                StatusPill(text = "GMP Unavailable", isGreen = false)
            } else if (item.computedGmpPercent != null) {
                StatusPill(
                    text = if (item.isAboveThreshold) {
                        "GMP > $thresholdLabel"
                    } else {
                        "GMP ≤ $thresholdLabel"
                    },
                    isGreen = item.isAboveThreshold
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Current GMP %",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = when {
                        item.latestGmp == null -> "GMP Unavailable"
                        item.computedGmpPercent != null ->
                            "${GmpCalculator.formatPercentage(item.computedGmpPercent)} (${GmpCalculator.formatRupees(item.latestGmp.gmpRupees)})"
                        else -> GmpCalculator.formatRupees(item.latestGmp.gmpRupees)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.isAboveThreshold) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "Closing Date",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = IstTimeUtils.formatDateDisplay(item.closingDate),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun UpcomingIpoCard(
    item: HomeIpoItem,
    onClick: () -> Unit
) {
    FinancialCard(
        highlightedGreen = item.isAboveThreshold,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.ipoName,
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.companyName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusPill(
                text = item.status.label,
                isGreen = item.isAboveThreshold
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("Opening Date", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(IstTimeUtils.formatDateDisplay(item.openingDate), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
            Column {
                Text("Closing Date", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(IstTimeUtils.formatDateDisplay(item.closingDate), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Issue Price", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    text = item.issuePrice?.let { GmpCalculator.formatRupees(it) } ?: item.priceBand ?: "TBA",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (item.latestGmp != null) {
            Spacer(modifier = Modifier.height(10.dp))
            val pctText = item.computedGmpPercent?.let { " (${GmpCalculator.formatPercentage(it)})" }.orEmpty()
            Text(
                text = "Current GMP: ${GmpCalculator.formatRupees(item.latestGmp.gmpRupees)}$pctText",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = if (item.isAboveThreshold) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun RecentIpoCard(
    item: HomeIpoItem,
    onClick: () -> Unit
) {
    FinancialCard(highlightedGreen = item.isAboveThreshold, onClick = onClick) {
        Text(
            text = item.ipoName,
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = item.companyName,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("Closing Date", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(IstTimeUtils.formatDateDisplay(item.closingDate), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Last Recorded GMP", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (item.latestGmp != null) {
                    val pctText = item.computedGmpPercent?.let { " (${GmpCalculator.formatPercentage(it)})" }.orEmpty()
                    Text(
                        text = "${GmpCalculator.formatRupees(item.latestGmp.gmpRupees)}$pctText",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    Text(
                        text = "GMP Unavailable",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (item.latestGmp != null) {
            Spacer(modifier = Modifier.height(6.dp))
            val ts = item.latestGmp.sourceUpdatedAt ?: item.latestGmp.fetchedAt
            Text(
                text = "GMP updated: ${IstTimeUtils.formatDateTimeDisplay(ts)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
