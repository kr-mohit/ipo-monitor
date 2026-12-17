package com.ipomonitor.app.domain.usecases

import com.ipomonitor.app.data.database.dao.GmpDao
import com.ipomonitor.app.data.database.dao.GmpSourceDao
import com.ipomonitor.app.data.database.dao.IpoDao
import com.ipomonitor.app.data.database.dao.IpoSourceLinkDao
import com.ipomonitor.app.data.database.dao.SubscriptionDao
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.GmpSourceEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.database.entities.IpoSourceLinkEntity
import com.ipomonitor.app.data.database.entities.SubscriptionEntity
import com.ipomonitor.app.data.repositories.SourceManagerRepository
import com.ipomonitor.app.data.sources.ParsedGmpItem
import com.ipomonitor.app.data.sources.SingleIpoGmpResult
import com.ipomonitor.app.data.sources.SourceAdapterRegistry
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils

sealed class FallbackCycleResult {
    data class Success(
        val savedRecord: GmpRecordEntity,
        val source: GmpSourceEntity
    ) : FallbackCycleResult()

    data class AllSourcesFailed(
        val attemptedSources: List<String>,
        val errors: Map<String, String>,
        val maxRetryAfterSeconds: Long?
    ) : FallbackCycleResult()
}

class GmpFallbackEngine(
    private val sourceManagerRepository: SourceManagerRepository,
    private val gmpSourceDao: GmpSourceDao,
    private val gmpDao: GmpDao,
    private val ipoDao: IpoDao,
    private val subscriptionDao: SubscriptionDao,
    private val ipoSourceLinkDao: IpoSourceLinkDao,
    private val adapterRegistry: SourceAdapterRegistry
) {
    /**
     * Executes one complete fallback cycle through all enabled GMP sources in priority order.
     * Stops immediately as soon as a valid GMP for the IPO is retrieved.
     */
    suspend fun executeSingleFallbackCycle(ipo: IpoEntity): FallbackCycleResult {
        val enabledSources = sourceManagerRepository.getEnabledSources()
        if (enabledSources.isEmpty()) {
            return FallbackCycleResult.AllSourcesFailed(
                attemptedSources = emptyList(),
                errors = mapOf("none" to "No GMP sources are enabled"),
                maxRetryAfterSeconds = null
            )
        }

        val knownLinks = ipoSourceLinkDao.getLinksForIpo(ipo.id).associateBy { it.sourceId }
        val attempted = mutableListOf<String>()
        val errors = mutableMapOf<String, String>()
        var maxRetryAfter: Long? = null
        val now = System.currentTimeMillis()
        val todayIso = IstTimeUtils.todayIsoIst(now)

        for (source in enabledSources) {
            attempted += source.sourceName
            val adapter = adapterRegistry.getAdapter(source.adapterIdentifier)
            if (adapter == null) {
                val msg = "No parser adapter for ${source.sourceName}"
                errors[source.sourceName] = msg
                gmpSourceDao.upsertSource(
                    source.copy(lastError = msg, lastStatus = "Parser Required")
                )
                continue
            }

            val knownDirectUrl = knownLinks[source.id]?.directUrl
            val overrideUrl = if (source.isCustom || source.sourceUrl != adapter.defaultUrl) {
                source.sourceUrl
            } else {
                null
            }

            when (val result = adapter.fetchGmpForIpo(ipo, knownDirectUrl, overrideUrl)) {
                is SingleIpoGmpResult.Found -> {
                    val issuePrice = ipo.issuePrice ?: result.gmp.issuePriceHint
                    if (!GmpCalculator.isValidGmpRupees(result.gmp.gmpRupees, issuePrice)) {
                        val msg = "Invalid GMP value returned by ${source.sourceName}"
                        errors[source.sourceName] = msg
                        gmpSourceDao.upsertSource(source.copy(lastError = msg, lastStatus = "Invalid Data"))
                        continue
                    }

                    if (ipo.issuePrice == null && issuePrice != null && issuePrice > 0.0) {
                        ipoDao.upsertIpo(ipo.copy(issuePrice = issuePrice, lastFetchedAt = now))
                    }

                    val pct = GmpCalculator.calculatePercentage(result.gmp.gmpRupees, issuePrice)
                    val record = persistGmpSnapshot(
                        parsed = result.gmp,
                        ipoId = ipo.id,
                        computedPct = pct,
                        snapshotDate = result.gmp.snapshotDate ?: todayIso,
                        fetchedAt = now
                    )

                    // Persist verified historical day-wise snapshots if returned by the source.
                    for (hist in result.historicalSnapshots) {
                        val histDate = hist.snapshotDate ?: continue
                        if (!GmpCalculator.isValidGmpRupees(hist.gmpRupees, issuePrice)) continue
                        val histPct = GmpCalculator.calculatePercentage(hist.gmpRupees, issuePrice)
                        persistHistoricalSnapshotIfAbsent(
                            parsed = hist,
                            ipoId = ipo.id,
                            computedPct = histPct,
                            snapshotDate = histDate,
                            fetchedAt = now
                        )
                    }

                    // Persist subscription update if provided.
                    result.subscription?.let { sub ->
                        val existingSub = subscriptionDao.getForIpo(ipo.id)
                        subscriptionDao.upsertSubscription(
                            SubscriptionEntity(
                                id = existingSub?.id ?: 0L,
                                ipoId = ipo.id,
                                qib = sub.qib ?: existingSub?.qib,
                                nii = sub.nii ?: existingSub?.nii,
                                retail = sub.retail ?: existingSub?.retail,
                                overall = sub.overall ?: existingSub?.overall,
                                sourceName = sub.sourceName,
                                updatedAt = sub.updatedAt
                            )
                        )
                    }

                    // Persist verified direct URL for future fetches & manual shortcuts.
                    result.directUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                        val existingLink = knownLinks[source.id]
                        ipoSourceLinkDao.upsertLink(
                            IpoSourceLinkEntity(
                                id = existingLink?.id ?: 0L,
                                ipoId = ipo.id,
                                sourceId = source.id,
                                directUrl = url,
                                verifiedAt = now
                            )
                        )
                    }

                    gmpSourceDao.upsertSource(
                        source.copy(
                            lastSuccessfulFetch = now,
                            lastError = null,
                            lastStatus = "OK"
                        )
                    )
                    return FallbackCycleResult.Success(record, source)
                }

                is SingleIpoGmpResult.NotAvailable -> {
                    errors[source.sourceName] = result.reason
                    if (result.retryAfterSeconds != null) {
                        maxRetryAfter = maxOf(maxRetryAfter ?: 0L, result.retryAfterSeconds)
                    }
                    gmpSourceDao.upsertSource(
                        source.copy(
                            lastError = result.reason,
                            lastStatus = if (result.isRateLimited) {
                                "Rate Limited (HTTP 429)"
                            } else {
                                result.reason.take(64)
                            }
                        )
                    )
                }
            }
        }

        return FallbackCycleResult.AllSourcesFailed(
            attemptedSources = attempted,
            errors = errors,
            maxRetryAfterSeconds = maxRetryAfter
        )
    }

    private suspend fun persistGmpSnapshot(
        parsed: ParsedGmpItem,
        ipoId: String,
        computedPct: Double?,
        snapshotDate: String,
        fetchedAt: Long
    ): GmpRecordEntity {
        val existingToday = gmpDao.getAutoGmpForDate(ipoId, snapshotDate)
        val record = GmpRecordEntity(
            ipoId = ipoId,
            gmpRupees = parsed.gmpRupees,
            gmpPercentage = computedPct,
            sourceName = parsed.sourceName,
            sourceUrl = parsed.sourceUrl,
            sourceUpdatedAt = parsed.sourceUpdatedAt,
            fetchedAt = fetchedAt,
            snapshotDate = snapshotDate,
            isManualEntry = false
        )
        // Preserve historical snapshots across days; within the same day append only if GMP/source changed.
        if (existingToday != null &&
            existingToday.gmpRupees == record.gmpRupees &&
            existingToday.sourceName == record.sourceName &&
            existingToday.gmpPercentage == record.gmpPercentage
        ) {
            val updated = existingToday.copy(
                fetchedAt = fetchedAt,
                sourceUpdatedAt = parsed.sourceUpdatedAt ?: existingToday.sourceUpdatedAt
            )
            gmpDao.updateGmpRecord(updated)
            return updated
        }
        val rowId = gmpDao.insertGmpRecord(record)
        return record.copy(id = rowId)
    }

    private suspend fun persistHistoricalSnapshotIfAbsent(
        parsed: ParsedGmpItem,
        ipoId: String,
        computedPct: Double?,
        snapshotDate: String,
        fetchedAt: Long
    ) {
        val existing = gmpDao.getAutoGmpForDate(ipoId, snapshotDate)
        if (existing != null) return
        gmpDao.insertGmpRecord(
            GmpRecordEntity(
                ipoId = ipoId,
                gmpRupees = parsed.gmpRupees,
                gmpPercentage = computedPct,
                sourceName = parsed.sourceName,
                sourceUrl = parsed.sourceUrl,
                sourceUpdatedAt = parsed.sourceUpdatedAt,
                fetchedAt = fetchedAt,
                snapshotDate = snapshotDate,
                isManualEntry = false
            )
        )
    }
}
