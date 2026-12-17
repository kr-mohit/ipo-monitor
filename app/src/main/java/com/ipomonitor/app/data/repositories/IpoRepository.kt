package com.ipomonitor.app.data.repositories

import com.ipomonitor.app.data.database.dao.GmpDao
import com.ipomonitor.app.data.database.dao.GmpSourceDao
import com.ipomonitor.app.data.database.dao.IpoDao
import com.ipomonitor.app.data.database.dao.IpoSourceLinkDao
import com.ipomonitor.app.data.database.dao.IpoWithDetails
import com.ipomonitor.app.data.database.dao.NotificationDao
import com.ipomonitor.app.data.database.dao.SubscriptionDao
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.database.entities.IpoSourceLinkEntity
import com.ipomonitor.app.data.database.entities.NotificationRecordEntity
import com.ipomonitor.app.data.database.entities.SubscriptionEntity
import com.ipomonitor.app.data.sources.ParsedIpoItem
import com.ipomonitor.app.data.sources.SourceAdapterRegistry
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.domain.usecases.FallbackCycleResult
import com.ipomonitor.app.domain.usecases.GmpFallbackEngine
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class RefreshSummary(
    val ipoCount: Int,
    val gmpUpdatedCount: Int,
    val errorMessage: String? = null
)

class IpoRepository(
    private val ipoDao: IpoDao,
    private val gmpDao: GmpDao,
    private val subscriptionDao: SubscriptionDao,
    private val gmpSourceDao: GmpSourceDao,
    private val ipoSourceLinkDao: IpoSourceLinkDao,
    private val notificationDao: NotificationDao,
    private val sourceManagerRepository: SourceManagerRepository,
    private val adapterRegistry: SourceAdapterRegistry,
    private val fallbackEngine: GmpFallbackEngine
) {
    private val refreshMutex = Mutex()

    fun observeAllIposWithDetails(): Flow<List<IpoWithDetails>> =
        ipoDao.observeAllIposWithDetails()

    fun observeIpoWithDetails(ipoId: String): Flow<IpoWithDetails?> =
        ipoDao.observeIpoWithDetails(ipoId)

    fun observeGmpHistory(ipoId: String): Flow<List<GmpRecordEntity>> =
        gmpDao.observeGmpHistory(ipoId)

    fun observeNotifications(): Flow<List<NotificationRecordEntity>> =
        notificationDao.observeAllNotifications()

    suspend fun getIpoWithDetails(ipoId: String): IpoWithDetails? =
        ipoDao.getIpoWithDetails(ipoId)

    suspend fun refreshAllListingsAndGmp(resolveClosingTodayViaFallback: Boolean = true): RefreshSummary {
        return refreshMutex.withLock {
            val enabledSources = sourceManagerRepository.getEnabledSources()
            if (enabledSources.isEmpty()) {
                return@withLock RefreshSummary(0, 0, "No GMP sources enabled in Source Manager.")
            }

            val now = System.currentTimeMillis()
            val todayIso = IstTimeUtils.todayIsoIst(now)
            var anyNetworkSuccess = false
            var gmpUpdates = 0
            val lastErrors = mutableListOf<String>()

            // Fetch feeds from enabled sources that expose structured IPO/GMP/subscription feeds.
            for (source in enabledSources) {
                val adapter = adapterRegistry.getAdapter(source.adapterIdentifier) ?: continue
                val overrideUrl = if (source.isCustom || source.sourceUrl != adapter.defaultUrl) {
                    source.sourceUrl
                } else {
                    null
                }
                val feed = adapter.fetchFeed(overrideUrl)
                if (!feed.isSuccess) {
                    lastErrors += "${source.sourceName}: ${feed.statusMessage}"
                    gmpSourceDao.upsertSource(
                        source.copy(lastError = feed.statusMessage, lastStatus = feed.statusMessage.take(64))
                    )
                    continue
                }

                anyNetworkSuccess = true
                gmpSourceDao.upsertSource(
                    source.copy(
                        lastSuccessfulFetch = now,
                        lastError = null,
                        lastStatus = feed.statusMessage.take(64)
                    )
                )

                // Merge IPO listings safely without overwriting existing non-null fields with blanks.
                for (item in feed.ipos) {
                    val existing = findMatchingExistingIpo(item)
                    val merged = mergeIpoEntity(existing, item, now)
                    ipoDao.upsertIpo(merged)

                    item.directSourceUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                        val existingLinks = ipoSourceLinkDao.getLinksForIpo(merged.id)
                        val matchLink = existingLinks.firstOrNull { it.sourceId == source.id }
                        ipoSourceLinkDao.upsertLink(
                            IpoSourceLinkEntity(
                                id = matchLink?.id ?: 0L,
                                ipoId = merged.id,
                                sourceId = source.id,
                                directUrl = url,
                                verifiedAt = now
                            )
                        )
                    }
                }

                // Merge subscription data.
                for (sub in feed.subscriptions) {
                    val matchedIpo = resolveIpoByIdOrName(sub.ipoId, sub.ipoName) ?: continue
                    val existingSub = subscriptionDao.getForIpo(matchedIpo.id)
                    subscriptionDao.upsertSubscription(
                        SubscriptionEntity(
                            id = existingSub?.id ?: 0L,
                            ipoId = matchedIpo.id,
                            qib = sub.qib ?: existingSub?.qib,
                            nii = sub.nii ?: existingSub?.nii,
                            retail = sub.retail ?: existingSub?.retail,
                            overall = sub.overall ?: existingSub?.overall,
                            sourceName = sub.sourceName,
                            updatedAt = sub.updatedAt
                        )
                    )
                }

                // Save feed-level valid GMPs only if no higher-priority source already provided a fresh GMP today.
                for (gmp in feed.gmps) {
                    val matchedIpo = resolveIpoByIdOrName(gmp.ipoId, gmp.ipoName) ?: continue
                    val issuePrice = matchedIpo.issuePrice ?: gmp.issuePriceHint
                    if (!GmpCalculator.isValidGmpRupees(gmp.gmpRupees, issuePrice)) continue

                    val existingToday = gmpDao.getAutoGmpForDate(matchedIpo.id, todayIso)
                    val existingPriority = existingToday?.let { rec ->
                        enabledSources.firstOrNull { it.sourceName.equals(rec.sourceName, true) }?.priority
                    } ?: Int.MAX_VALUE

                    if (existingToday == null || source.priority <= existingPriority) {
                        val pct = GmpCalculator.calculatePercentage(gmp.gmpRupees, issuePrice)
                        if (existingToday != null &&
                            existingToday.gmpRupees == gmp.gmpRupees &&
                            existingToday.sourceName == gmp.sourceName
                        ) {
                            gmpDao.updateGmpRecord(
                                existingToday.copy(
                                    fetchedAt = now,
                                    sourceUpdatedAt = gmp.sourceUpdatedAt ?: existingToday.sourceUpdatedAt
                                )
                            )
                        } else {
                            gmpDao.insertGmpRecord(
                                GmpRecordEntity(
                                    ipoId = matchedIpo.id,
                                    gmpRupees = gmp.gmpRupees,
                                    gmpPercentage = pct,
                                    sourceName = gmp.sourceName,
                                    sourceUrl = gmp.sourceUrl,
                                    sourceUpdatedAt = gmp.sourceUpdatedAt,
                                    fetchedAt = now,
                                    snapshotDate = todayIso,
                                    isManualEntry = false
                                )
                            )
                            gmpUpdates++
                        }
                    }
                }
            }

            // For active/closing-today IPOs, ensure priority fallback runs (e.g., InvestorGain -> IPOWatch -> ...).
            val allIpos = ipoDao.getAllIpos()
            if (resolveClosingTodayViaFallback && anyNetworkSuccess) {
                val activeTargets = allIpos.filter {
                    it.closingDate == todayIso || it.status == IpoStatus.OPEN
                }.take(15)
                for (ipo in activeTargets) {
                    if (fallbackEngine.executeSingleFallbackCycle(ipo) is FallbackCycleResult.Success) {
                        gmpUpdates++
                    }
                }
            }

            val errorMsg = if (!anyNetworkSuccess) {
                lastErrors.firstOrNull() ?: "Network unavailable. Showing saved local data."
            } else {
                null
            }
            RefreshSummary(allIpos.size, gmpUpdates, errorMsg)
        }
    }

    suspend fun refreshSingleIpo(ipoId: String): Result<String> {
        val ipo = ipoDao.getIpoById(ipoId)
            ?: return Result.failure(IllegalArgumentException("IPO not found"))
        return when (val cycle = fallbackEngine.executeSingleFallbackCycle(ipo)) {
            is FallbackCycleResult.Success -> Result.success(
                "Updated from ${cycle.source.sourceName}"
            )
            is FallbackCycleResult.AllSourcesFailed -> {
                val summary = cycle.errors.values.firstOrNull() ?: "All enabled sources failed"
                Result.failure(IllegalStateException(summary))
            }
        }
    }

    suspend fun saveManualGmp(ipoId: String, gmpRupees: Double, notes: String?): Result<GmpRecordEntity> {
        val ipo = ipoDao.getIpoById(ipoId)
            ?: return Result.failure(IllegalArgumentException("IPO not found"))
        if (!GmpCalculator.isValidGmpRupees(gmpRupees, ipo.issuePrice)) {
            return Result.failure(IllegalArgumentException("Enter a valid GMP amount"))
        }
        val now = System.currentTimeMillis()
        val pct = GmpCalculator.calculatePercentage(gmpRupees, ipo.issuePrice)
        val record = GmpRecordEntity(
            ipoId = ipoId,
            gmpRupees = gmpRupees,
            gmpPercentage = pct,
            sourceName = "Manually entered",
            sourceUrl = "",
            sourceUpdatedAt = now,
            fetchedAt = now,
            snapshotDate = IstTimeUtils.todayIsoIst(now),
            isManualEntry = true,
            notes = notes?.trim()?.takeIf { it.isNotBlank() }
        )
        val id = gmpDao.insertGmpRecord(record)
        return Result.success(record.copy(id = id))
    }

    suspend fun updateManualGmp(recordId: Long, gmpRupees: Double, notes: String?): Result<GmpRecordEntity> {
        val existing = gmpDao.getById(recordId)
            ?: return Result.failure(IllegalArgumentException("Record not found"))
        if (!existing.isManualEntry) {
            return Result.failure(IllegalStateException("Only manual records can be edited"))
        }
        val ipo = ipoDao.getIpoById(existing.ipoId)
        if (!GmpCalculator.isValidGmpRupees(gmpRupees, ipo?.issuePrice)) {
            return Result.failure(IllegalArgumentException("Enter a valid GMP amount"))
        }
        val now = System.currentTimeMillis()
        val updated = existing.copy(
            gmpRupees = gmpRupees,
            gmpPercentage = GmpCalculator.calculatePercentage(gmpRupees, ipo?.issuePrice),
            sourceName = "Manually entered",
            sourceUpdatedAt = now,
            fetchedAt = now,
            notes = notes?.trim()?.takeIf { it.isNotBlank() }
        )
        gmpDao.updateGmpRecord(updated)
        return Result.success(updated)
    }

    suspend fun deleteManualGmp(recordId: Long) {
        gmpDao.deleteManualGmpRecord(recordId)
    }

    private suspend fun findMatchingExistingIpo(item: ParsedIpoItem): IpoEntity? {
        ipoDao.getIpoById(item.id)?.let { return it }
        return ipoDao.getAllIpos().firstOrNull {
            GmpCalculator.ipoNamesMatch(it.companyName, item.companyName)
        }
    }

    private suspend fun resolveIpoByIdOrName(id: String, name: String): IpoEntity? {
        ipoDao.getIpoById(id)?.let { return it }
        return ipoDao.getAllIpos().firstOrNull {
            GmpCalculator.ipoNamesMatch(it.companyName, name) ||
                GmpCalculator.ipoNamesMatch(it.ipoName, name)
        }
    }

    private fun mergeIpoEntity(
        existing: IpoEntity?,
        incoming: ParsedIpoItem,
        now: Long
    ): IpoEntity {
        if (existing == null) {
            return IpoEntity(
                id = incoming.id,
                ipoName = incoming.ipoName,
                companyName = incoming.companyName,
                issuePrice = incoming.issuePrice,
                priceBand = incoming.priceBand,
                openingDate = incoming.openingDate,
                closingDate = incoming.closingDate,
                allotmentDate = incoming.allotmentDate,
                listingDate = incoming.listingDate,
                lotSize = incoming.lotSize,
                issueSize = incoming.issueSize,
                exchange = incoming.exchange,
                status = incoming.status,
                actualListingPrice = incoming.actualListingPrice,
                actualListingGainPercent = incoming.actualListingGainPercent,
                lastFetchedAt = now
            )
        }
        return existing.copy(
            ipoName = if (existing.ipoName.isBlank()) incoming.ipoName else existing.ipoName,
            companyName = if (existing.companyName.isBlank()) incoming.companyName else existing.companyName,
            issuePrice = incoming.issuePrice ?: existing.issuePrice,
            priceBand = incoming.priceBand ?: existing.priceBand,
            openingDate = incoming.openingDate ?: existing.openingDate,
            closingDate = incoming.closingDate ?: existing.closingDate,
            allotmentDate = incoming.allotmentDate ?: existing.allotmentDate,
            listingDate = incoming.listingDate ?: existing.listingDate,
            lotSize = incoming.lotSize ?: existing.lotSize,
            issueSize = incoming.issueSize ?: existing.issueSize,
            exchange = incoming.exchange ?: existing.exchange,
            status = when {
                incoming.actualListingPrice != null -> IpoStatus.LISTED
                existing.status == IpoStatus.LISTED -> IpoStatus.LISTED
                else -> incoming.status
            },
            actualListingPrice = incoming.actualListingPrice ?: existing.actualListingPrice,
            actualListingGainPercent = incoming.actualListingGainPercent ?: existing.actualListingGainPercent,
            lastFetchedAt = now
        )
    }
}
