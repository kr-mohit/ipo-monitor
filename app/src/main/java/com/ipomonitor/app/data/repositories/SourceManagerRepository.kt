package com.ipomonitor.app.data.repositories

import android.content.Context
import com.ipomonitor.app.data.database.dao.GmpSourceDao
import com.ipomonitor.app.data.database.entities.GmpSourceEntity
import com.ipomonitor.app.data.sources.SourceAdapterRegistry
import com.ipomonitor.app.data.sources.SourceCatalog
import com.ipomonitor.app.utils.HttpsUrlValidator
import kotlinx.coroutines.flow.Flow

class SourceManagerRepository(
    private val gmpSourceDao: GmpSourceDao,
    private val adapterRegistry: SourceAdapterRegistry,
    private val context: Context? = null
) {
    fun observeSources(): Flow<List<GmpSourceEntity>> = gmpSourceDao.observeSources()

    suspend fun ensureDefaultSourcesSeeded() {
        val existing = gmpSourceDao.getAllSources()
        if (existing.isEmpty()) {
            gmpSourceDao.insertIgnore(SourceCatalog.defaultSources)
            context?.getSharedPreferences("source_catalog_migrations", Context.MODE_PRIVATE)
                ?.edit()?.putBoolean("ipoguide_added_v1", true)?.apply()
            return
        }

        val migrationPreferences = context?.getSharedPreferences("source_catalog_migrations", Context.MODE_PRIVATE)
        if (migrationPreferences != null && !migrationPreferences.getBoolean("ipoguide_added_v1", false)) {
            val ipoguide = SourceCatalog.defaultSources.first { it.id == "ipoguide" }
            if (existing.none { it.id == ipoguide.id }) {
                val nextPriority = (existing.maxOfOrNull { it.priority } ?: 0) + 1
                gmpSourceDao.insertIgnore(listOf(ipoguide.copy(priority = nextPriority)))
            }
            migrationPreferences.edit().putBoolean("ipoguide_added_v1", true).apply()
        }
    }

    suspend fun getAllSources(): List<GmpSourceEntity> {
        ensureDefaultSourcesSeeded()
        return gmpSourceDao.getAllSources()
    }

    suspend fun getEnabledSources(): List<GmpSourceEntity> {
        ensureDefaultSourcesSeeded()
        return gmpSourceDao.getEnabledSources()
    }

    suspend fun setSourceEnabled(sourceId: String, enabled: Boolean) {
        val existing = gmpSourceDao.getSourceById(sourceId) ?: return
        gmpSourceDao.upsertSource(existing.copy(isEnabled = enabled))
    }

    suspend fun movePriority(sourceId: String, direction: Int) {
        val list = gmpSourceDao.getAllSources().toMutableList()
        val index = list.indexOfFirst { it.id == sourceId }
        if (index < 0) return
        val targetIndex = (index + direction).coerceIn(0, list.lastIndex)
        if (targetIndex == index) return

        val item = list.removeAt(index)
        list.add(targetIndex, item)
        val reindexed = list.mapIndexed { idx, source -> source.copy(priority = idx + 1) }
        gmpSourceDao.updateSources(reindexed)
    }

    suspend fun addSource(
        sourceName: String,
        sourceUrl: String,
        adapterIdentifier: String
    ): Result<GmpSourceEntity> {
        val cleanName = sourceName.trim()
        val cleanUrl = sourceUrl.trim()
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Source name cannot be empty"))
        }
        if (!HttpsUrlValidator.isValid(cleanUrl)) {
            return Result.failure(IllegalArgumentException("Enter a valid HTTPS URL with a hostname"))
        }

        val current = getAllSources()
        val nextPriority = (current.maxOfOrNull { it.priority } ?: 0) + 1
        val normalizedId = cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            .ifBlank { "custom_${System.currentTimeMillis()}" }
        val uniqueId = if (current.any { it.id == normalizedId }) {
            "${normalizedId}_${System.currentTimeMillis() % 10000}"
        } else {
            normalizedId
        }

        val hasBuiltInParser = adapterRegistry.getAdapter(adapterIdentifier) != null
        val entity = GmpSourceEntity(
            id = uniqueId,
            sourceName = cleanName,
            sourceUrl = cleanUrl,
            priority = nextPriority,
            isEnabled = hasBuiltInParser,
            lastSuccessfulFetch = null,
            lastError = if (hasBuiltInParser) null else "Custom URL requires a dedicated parser adapter",
            lastStatus = if (hasBuiltInParser) "Ready" else "Parser Required",
            adapterIdentifier = adapterIdentifier,
            isCustom = true
        )
        gmpSourceDao.upsertSource(entity)
        return Result.success(entity)
    }

    suspend fun removeSource(sourceId: String) {
        gmpSourceDao.deleteSource(sourceId)
        val remaining = gmpSourceDao.getAllSources()
            .mapIndexed { idx, source -> source.copy(priority = idx + 1) }
        gmpSourceDao.updateSources(remaining)
    }

    suspend fun restoreMissingBuiltInSources() {
        val existingIds = gmpSourceDao.getAllSources().map { it.id }.toSet()
        val missing = SourceCatalog.defaultSources.filter { it.id !in existingIds }
        if (missing.isNotEmpty()) {
            val currentMax = gmpSourceDao.getAllSources().maxOfOrNull { it.priority } ?: 0
            val renumbered = missing.mapIndexed { idx, s -> s.copy(priority = currentMax + idx + 1) }
            gmpSourceDao.insertIgnore(renumbered)
        }
        context?.getSharedPreferences("source_catalog_migrations", Context.MODE_PRIVATE)
            ?.edit()?.putBoolean("ipoguide_added_v1", true)?.apply()
    }

    suspend fun refreshConnectivityStatuses() {
        val sources = getAllSources()
        val now = System.currentTimeMillis()
        for (source in sources) {
            val adapter = adapterRegistry.getAdapter(source.adapterIdentifier)
            if (adapter == null) {
                gmpSourceDao.upsertSource(
                    source.copy(
                        lastStatus = "No Parser Adapter",
                        lastError = "Dedicated parser required for ${source.sourceUrl}"
                    )
                )
                continue
            }
            val result = adapter.fetchFeed(baseUrlOverride = source.sourceUrl)
            if (result.isSuccess) {
                gmpSourceDao.upsertSource(
                    source.copy(
                        lastSuccessfulFetch = now,
                        lastError = null,
                        lastStatus = result.statusMessage.take(64)
                    )
                )
            } else {
                gmpSourceDao.upsertSource(
                    source.copy(
                        lastError = result.statusMessage,
                        lastStatus = result.statusMessage.take(64)
                    )
                )
            }
        }
    }
}
