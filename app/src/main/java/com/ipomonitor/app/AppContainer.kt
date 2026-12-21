package com.ipomonitor.app

import android.content.Context
import com.ipomonitor.app.data.database.AppDatabase
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.data.update.GithubUpdateClient
import com.ipomonitor.app.data.repositories.IpoRepository
import com.ipomonitor.app.data.repositories.SettingsRepository
import com.ipomonitor.app.data.repositories.SourceManagerRepository
import com.ipomonitor.app.data.sources.SourceAdapterRegistry
import com.ipomonitor.app.domain.usecases.GmpFallbackEngine
import com.ipomonitor.app.notifications.NotificationHelper
import com.ipomonitor.app.workers.MonitoringOrchestrator

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: AppDatabase by lazy { AppDatabase.create(appContext) }
    val networkClient: NetworkClient by lazy { NetworkClient() }
    val githubUpdateClient: GithubUpdateClient by lazy { GithubUpdateClient(appContext) }
    val adapterRegistry: SourceAdapterRegistry by lazy { SourceAdapterRegistry(networkClient) }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }

    val sourceManagerRepository: SourceManagerRepository by lazy {
        SourceManagerRepository(
            gmpSourceDao = database.gmpSourceDao(),
            adapterRegistry = adapterRegistry,
            context = appContext
        )
    }

    val notificationHelper: NotificationHelper by lazy {
        NotificationHelper(
            context = appContext,
            notificationDao = database.notificationDao()
        )
    }

    val fallbackEngine: GmpFallbackEngine by lazy {
        GmpFallbackEngine(
            sourceManagerRepository = sourceManagerRepository,
            gmpSourceDao = database.gmpSourceDao(),
            gmpDao = database.gmpDao(),
            ipoDao = database.ipoDao(),
            subscriptionDao = database.subscriptionDao(),
            ipoSourceLinkDao = database.ipoSourceLinkDao(),
            adapterRegistry = adapterRegistry
        )
    }

    val ipoRepository: IpoRepository by lazy {
        IpoRepository(
            ipoDao = database.ipoDao(),
            gmpDao = database.gmpDao(),
            subscriptionDao = database.subscriptionDao(),
            gmpSourceDao = database.gmpSourceDao(),
            ipoSourceLinkDao = database.ipoSourceLinkDao(),
            notificationDao = database.notificationDao(),
            sourceManagerRepository = sourceManagerRepository,
            adapterRegistry = adapterRegistry,
            fallbackEngine = fallbackEngine
        )
    }

    val monitoringOrchestrator: MonitoringOrchestrator by lazy {
        MonitoringOrchestrator(
            ipoRepository = ipoRepository,
            ipoDao = database.ipoDao(),
            retryStateDao = database.retryStateDao(),
            fallbackEngine = fallbackEngine,
            settingsRepository = settingsRepository,
            notificationHelper = notificationHelper
        )
    }
}
