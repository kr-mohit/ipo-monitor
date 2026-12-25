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
import com.ipomonitor.app.data.sources.SourceFeedResult
import com.ipomonitor.app.data.sources.SourceAdapterRegistry
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.domain.usecases.FallbackCycleResult
import com.ipomonitor.app.domain.usecases.GmpFallbackEngine
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import com.ipomonitor.app.utils.HttpsUrlValidator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withPermit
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

    fun observeHomeIpos() = ipoDao.observeAllIpos()

    fun observeLatestGmpForAllIpos() = gmpDao.observeLatestGmpForAllIpos()

    fun observeIpoWithDetails(ipoId: String): Flow<IpoWithDetails?> =
        ipoDao.observeIpoWithDetails(ipoId)

    fun observeGmpHistory(ipoId: String): Flow<List<GmpRecordEntity>> =
        gmpDao.observeGmpHistory(ipoId)

    fun observeNotifications(): Flow<List<NotificationRecordEntity>> =
        notificationDao.observeAllNotifications()

    suspend fun getIpoWithDetails(ipoId: String): IpoWithDetails? =
        ipoDao.getIpoWithDetails(ipoId)

    suspend fun getLatestGmpForIpo(ipoId: String): GmpRecordEntity? =
        gmpDao.getLatestGmpForIpo(ipoId)

    suspend fun getAutoGmpForDate(ipoId: String, snapshotDate: String): GmpRecordEntity? =
        gmpDao.getAutoGmpForDate(ipoId, snapshotDate)

    suspend fun refreshAllListingsAndGmp(resolveClosingTodayViaFallback: Boolean = true): RefreshSummary {
        return refreshMutex.withLock {
            val enabledSources = sourceManagerRepository.getEnabledSources()
            if (enabledSources.isEmpty()) {
                return@withLock RefreshSummary(0, 0, "No GMP sources enabled in Source Manager.")
            }

            val now = System.currentTimeMillis()
            val todayIso = IstTimeUtils.todayIsoIst(now)
            var anyNetworkSuccess = false
            var usefulSourceCount = 0
            var gmpUpdates = 0
            val lastErrors = mutableListOf<String>()
            val knownIpos = ipoDao.getAllIpos().toMutableList()
            val knownLinksByIpoAndSource = ipoSourceLinkDao.getAllLinks()
                .associateBy { it.ipoId to it.sourceId }
                .toMutableMap()
            val knownSubscriptionsByIpo = subscriptionDao.getAllSubscriptions()
                .associateBy { it.ipoId }
                .toMutableMap()
            val pendingLinks = mutableListOf<IpoSourceLinkEntity>()

            // Fetch feeds with bounded concurrency, then merge in priority order.
            val feedResults = coroutineScope {
                val semaphore = Semaphore(3)
                enabledSources.map { source ->
                    async {
                        val adapter = adapterRegistry.getAdapter(source.adapterIdentifier)
                            ?: return@async source to null
                        val overrideUrl = if (source.isCustom || source.sourceUrl != adapter.defaultUrl) {
                            source.sourceUrl
                        } else {
                            null
                        }
                        val result = try {
                            semaphore.withPermit { adapter.fetchFeed(overrideUrl) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            SourceFeedResult(isSuccess = false, statusMessage = e.message ?: "Unexpected parser failure")
                        }
                        source to result
                    }
                }.awaitAll()
            }

            for ((source, feedResult) in feedResults) {
                val feed = feedResult ?: continue
                if (!feed.isSuccess) {
                    lastErrors += "${source.sourceName}: ${feed.statusMessage}"
                    gmpSourceDao.upsertSource(
                        source.copy(lastError = feed.statusMessage, lastStatus = feed.statusMessage.take(64))
                    )
                    continue
                }

                anyNetworkSuccess = true
                val hasUsefulData = feed.ipos.isNotEmpty() || feed.gmps.isNotEmpty() || feed.subscriptions.isNotEmpty()
                if (hasUsefulData) {
                    usefulSourceCount++
                } else {
                    val emptyMessage = feed.statusMessage.takeIf { it != "OK" }
                        ?: "Feed parsed successfully but contained no IPO, GMP, or subscription data"
                    lastErrors += "${source.sourceName}: $emptyMessage"
                }
                gmpSourceDao.upsertSource(
                    source.copy(
                        lastSuccessfulFetch = now,
                        lastError = if (hasUsefulData) null else feed.statusMessage.takeIf { it != "OK" }
                            ?: "Feed contained no structured data",
                        lastStatus = if (hasUsefulData) feed.statusMessage.take(64)
                            else "No data: ${feed.statusMessage}".take(64)
                    )
                )

                // Merge IPO listings safely without overwriting existing non-null fields with blanks.
                val pendingIpos = mutableListOf<IpoEntity>()
                for (item in feed.ipos) {
                    val existing = findMatchingExistingIpo(item, knownIpos)
                    val merged = mergeIpoEntity(existing, item, now)
                    pendingIpos += merged
                    if (existing != null) knownIpos.removeAll { it.id == existing.id }
                    knownIpos += merged

                    item.directSourceUrl?.takeIf(HttpsUrlValidator::isValid)?.let { url ->
                        val key = merged.id to source.id
                        val matchLink = knownLinksByIpoAndSource[key]
                        val updatedLink = IpoSourceLinkEntity(
                                id = matchLink?.id ?: 0L,
                                ipoId = merged.id,
                                sourceId = source.id,
                                directUrl = url,
                                verifiedAt = now
                            )
                        pendingLinks += updatedLink
                        knownLinksByIpoAndSource[key] = updatedLink
                    }
                }
                if (pendingIpos.isNotEmpty()) ipoDao.upsertIpos(pendingIpos)

                // Merge subscription data.
                val pendingSubscriptions = mutableListOf<SubscriptionEntity>()
                for (sub in feed.subscriptions) {
                    val matchedIpo = resolveIpoByIdOrName(sub.ipoId, sub.ipoName, knownIpos) ?: continue
                    val existingSub = knownSubscriptionsByIpo[matchedIpo.id]
                    val updatedSub = SubscriptionEntity(
                        id = existingSub?.id ?: 0L,
                        ipoId = matchedIpo.id,
                        qib = sub.qib ?: existingSub?.qib,
                        nii = sub.nii ?: existingSub?.nii,
                        retail = sub.retail ?: existingSub?.retail,
                        overall = sub.overall ?: existingSub?.overall,
                        sourceName = sub.sourceName,
                        updatedAt = sub.updatedAt
                    )
                    pendingSubscriptions += updatedSub
                    knownSubscriptionsByIpo[matchedIpo.id] = updatedSub
                }
                if (pendingSubscriptions.isNotEmpty()) subscriptionDao.upsertSubscriptions(pendingSubscriptions)

                // Save feed-level valid GMPs only if no higher-priority source already provided a fresh GMP today.
                for (gmp in feed.gmps) {
                    val matchedIpo = resolveIpoByIdOrName(gmp.ipoId, gmp.ipoName, knownIpos) ?: continue
                    val issuePrice = matchedIpo.issuePrice ?: gmp.issuePriceHint
                    if (!GmpCalculator.isValidGmpRupees(gmp.gmpRupees, issuePrice)) continue

                    val existingToday = gmpDao.getAutoGmpForDate(matchedIpo.id, todayIso)
                    val existingPriority = existingToday?.let { rec ->
                        enabledSources.firstOrNull { it.sourceName.equals(rec.sourceName, true) }?.priority
                    } ?: Int.MAX_VALUE

                    if (existingToday == null || source.priority <= existingPriority) {
                        val pct = GmpCalculator.calculatePercentage(gmp.gmpRupees, issuePrice)
                        if (existingToday != null) {
                            gmpDao.updateGmpRecord(
                                existingToday.copy(
                                    gmpRupees = gmp.gmpRupees,
                                    gmpPercentage = pct,
                                    sourceName = gmp.sourceName,
                                    sourceUrl = gmp.sourceUrl,
                                    fetchedAt = now,
                                    sourceUpdatedAt = gmp.sourceUpdatedAt
                                )
                            )
                            gmpUpdates++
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

            if (pendingLinks.isNotEmpty()) ipoSourceLinkDao.upsertLinks(pendingLinks)

            // For active/closing-today IPOs, ensure priority fallback runs (e.g., InvestorGain -> IPOWatch -> ...).
            val allIpos = knownIpos
            if (resolveClosingTodayViaFallback && anyNetworkSuccess) {
                val activeTargets = allIpos.filter {
                    it.closingDate == todayIso || it.status == IpoStatus.OPEN
                }
                val haveFreshFeedGmp = gmpDao.getAutoGmpsForDate(todayIso)
                    .asSequence()
                    .filter { !GmpCalculator.isStale(it.sourceUpdatedAt ?: it.fetchedAt, now) }
                    .map { it.ipoId }
                    .toSet()
                val targetsNeedingFallback = activeTargets.filter { it.id !in haveFreshFeedGmp }.take(15)
                for (ipo in targetsNeedingFallback) {
                    if (fallbackEngine.executeSingleFallbackCycle(ipo) is FallbackCycleResult.Success) {
                        gmpUpdates++
                    }
                }
            }

            val errorMsg = when {
                !anyNetworkSuccess -> lastErrors.firstOrNull() ?: "Network unavailable. Showing saved local data."
                usefulSourceCount == 0 -> "No enabled source returned usable structured data. ${lastErrors.take(3).joinToString("; ")}".take(240)
                lastErrors.isNotEmpty() -> "Updated from $usefulSourceCount source(s); ${lastErrors.size} source(s) failed or returned no data."
                else -> null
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

    private fun findMatchingExistingIpo(item: ParsedIpoItem, knownIpos: List<IpoEntity>): IpoEntity? {
        knownIpos.firstOrNull { it.id == item.id }?.let { return it }
        return knownIpos.firstOrNull {
            GmpCalculator.ipoNamesMatch(it.companyName, item.companyName)
        }
    }

    private fun resolveIpoByIdOrName(id: String, name: String, knownIpos: List<IpoEntity>): IpoEntity? {
        knownIpos.firstOrNull { it.id == id }?.let { return it }
        return knownIpos.firstOrNull {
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
        val cleanedCompanyName = GmpCalculator.cleanIpoName(incoming.companyName)
        return existing.copy(
            // Refresh display names too, so earlier rows with site badges get corrected.
            ipoName = if (cleanedCompanyName.isNotBlank()) "$cleanedCompanyName IPO" else incoming.ipoName,
            companyName = cleanedCompanyName.ifBlank { existing.companyName },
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
