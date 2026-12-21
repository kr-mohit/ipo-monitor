package com.ipomonitor.app.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ipomonitor.app.AppContainer
import com.ipomonitor.app.ui.detail.IpoDetailScreen
import com.ipomonitor.app.ui.detail.IpoDetailViewModel
import com.ipomonitor.app.ui.history.HistoryScreen
import com.ipomonitor.app.ui.history.HistoryViewModel
import com.ipomonitor.app.ui.home.HomeScreen
import com.ipomonitor.app.ui.home.HomeViewModel
import com.ipomonitor.app.ui.notifications.NotificationHistoryScreen
import com.ipomonitor.app.ui.notifications.NotificationHistoryViewModel
import com.ipomonitor.app.ui.components.ElevatedPageHeader
import com.ipomonitor.app.ui.settings.SettingsScreen
import com.ipomonitor.app.ui.settings.SettingsViewModel
import com.ipomonitor.app.ui.sources.SourceManagerScreen
import com.ipomonitor.app.ui.sources.SourceManagerViewModel

sealed class AppRoute(val route: String, val label: String, val icon: ImageVector? = null) {
    data object Home : AppRoute("home", "IPO Monitor", Icons.AutoMirrored.Filled.TrendingUp)
    data object History : AppRoute("history", "History", Icons.Default.History)
    data object Notifications : AppRoute("notifications", "Alerts", Icons.Default.Notifications)
    data object Settings : AppRoute("settings", "Settings", Icons.Default.Settings)
    data object SourceManager : AppRoute("source_manager", "GMP Source Manager")
    data object IpoDetail : AppRoute("ipo_detail/{ipoId}", "IPO Detail") {
        fun buildRoute(ipoId: String): String = "ipo_detail/${Uri.encode(ipoId)}"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IpoMonitorNavHost(
    container: AppContainer,
    pendingDeepLinkIpoId: String?,
    onDeepLinkConsumed: () -> Unit
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val topLevelTabs = listOf(
        AppRoute.Home,
        AppRoute.History,
        AppRoute.Notifications,
        AppRoute.Settings
    )
    val isTopLevel = topLevelTabs.any { it.route == currentRoute }

    LaunchedEffect(pendingDeepLinkIpoId) {
        if (!pendingDeepLinkIpoId.isNullOrBlank()) {
            navController.navigate(AppRoute.IpoDetail.buildRoute(pendingDeepLinkIpoId)) {
                launchSingleTop = true
            }
            onDeepLinkConsumed()
        }
    }

    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.Factory(container.ipoRepository, container.settingsRepository)
    )
    val historyViewModel: HistoryViewModel = viewModel(
        factory = HistoryViewModel.Factory(container.ipoRepository)
    )
    val notificationViewModel: NotificationHistoryViewModel = viewModel(
        factory = NotificationHistoryViewModel.Factory(container.ipoRepository)
    )
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.Factory(
            container.settingsRepository,
            container.sourceManagerRepository,
            container.notificationHelper,
            container.githubUpdateClient
        )
    )

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (isTopLevel) {
                val title = when (currentRoute) {
                    AppRoute.Home.route -> "IPO Monitor"
                    AppRoute.History.route -> "IPO History"
                    AppRoute.Notifications.route -> "Notification History"
                    AppRoute.Settings.route -> "Settings"
                    else -> "IPO Monitor"
                }
                ElevatedPageHeader {
                    TopAppBar(title = { Text(title) })
                }
            }
        },
        bottomBar = {
            if (isTopLevel) {
                NavigationBar {
                    topLevelTabs.forEach { tab ->
                        val selected = currentRoute == tab.route
                        val navLabel = when (tab) {
                            AppRoute.Home -> "Home"
                            else -> tab.label
                        }
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                tab.icon?.let { Icon(it, contentDescription = navLabel) }
                            },
                            label = { Text(navLabel) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = AppRoute.Home.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(AppRoute.Home.route) {
                HomeScreen(
                    viewModel = homeViewModel,
                    onIpoClick = { ipoId ->
                        navController.navigate(AppRoute.IpoDetail.buildRoute(ipoId))
                    }
                )
            }

            composable(AppRoute.History.route) {
                HistoryScreen(
                    viewModel = historyViewModel,
                    onIpoClick = { ipoId ->
                        navController.navigate(AppRoute.IpoDetail.buildRoute(ipoId))
                    }
                )
            }

            composable(AppRoute.Notifications.route) {
                NotificationHistoryScreen(
                    viewModel = notificationViewModel,
                    onIpoClick = { ipoId ->
                        navController.navigate(AppRoute.IpoDetail.buildRoute(ipoId))
                    }
                )
            }

            composable(AppRoute.Settings.route) {
                SettingsScreen(
                    viewModel = settingsViewModel,
                    onOpenSourceManager = {
                        navController.navigate(AppRoute.SourceManager.route)
                    }
                )
            }

            composable(AppRoute.SourceManager.route) {
                val sourceVm: SourceManagerViewModel = viewModel(
                    factory = SourceManagerViewModel.Factory(
                        container.sourceManagerRepository,
                        container.adapterRegistry
                    )
                )
                SourceManagerScreen(
                    viewModel = sourceVm,
                    onBack = { navController.popBackStack() }
                )
            }

            composable(
                route = AppRoute.IpoDetail.route,
                arguments = listOf(navArgument("ipoId") { type = NavType.StringType })
            ) { entry ->
                val ipoId = entry.arguments?.getString("ipoId") ?: return@composable
                val detailVm: IpoDetailViewModel = viewModel(
                    key = "detail_$ipoId",
                    factory = IpoDetailViewModel.Factory(
                        ipoId = ipoId,
                        ipoRepository = container.ipoRepository,
                        sourceManagerRepository = container.sourceManagerRepository,
                        settingsRepository = container.settingsRepository
                    )
                )
                IpoDetailScreen(
                    viewModel = detailVm,
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
}
