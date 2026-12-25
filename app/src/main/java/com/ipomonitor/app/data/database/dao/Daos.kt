package com.ipomonitor.app.data.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.GmpSourceEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.database.entities.IpoSourceLinkEntity
import com.ipomonitor.app.data.database.entities.NotificationRecordEntity
import com.ipomonitor.app.data.database.entities.RetryStateEntity
import com.ipomonitor.app.data.database.entities.SubscriptionEntity
import com.ipomonitor.app.domain.models.NotificationType
import kotlinx.coroutines.flow.Flow

data class IpoWithDetails(
    @Embedded val ipo: IpoEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "ipoId"
    )
    val gmpRecords: List<GmpRecordEntity>,
    @Relation(
        parentColumn = "id",
        entityColumn = "ipoId"
    )
    val subscription: SubscriptionEntity?,
    @Relation(
        parentColumn = "id",
        entityColumn = "ipoId"
    )
    val sourceLinks: List<IpoSourceLinkEntity>
)

@Dao
interface IpoDao {
    @Query("SELECT * FROM ipos ORDER BY closingDate ASC, ipoName ASC")
    fun observeAllIpos(): Flow<List<IpoEntity>>

    @Transaction
    @Query("SELECT * FROM ipos ORDER BY closingDate ASC, ipoName ASC")
    fun observeAllIposWithDetails(): Flow<List<IpoWithDetails>>

    @Transaction
    @Query("SELECT * FROM ipos WHERE id = :ipoId")
    fun observeIpoWithDetails(ipoId: String): Flow<IpoWithDetails?>

    @Transaction
    @Query("SELECT * FROM ipos WHERE id = :ipoId")
    suspend fun getIpoWithDetails(ipoId: String): IpoWithDetails?

    @Query("SELECT * FROM ipos")
    suspend fun getAllIpos(): List<IpoEntity>

    @Query("SELECT * FROM ipos WHERE closingDate = :dateIso")
    suspend fun getIposClosingOn(dateIso: String): List<IpoEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIpo(ipo: IpoEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIpos(ipos: List<IpoEntity>)

    @Query("SELECT * FROM ipos WHERE id = :id")
    suspend fun getIpoById(id: String): IpoEntity?
}

@Dao
interface GmpDao {
    @Query(
        """
        SELECT g.* FROM gmp_records AS g
        WHERE g.id = (
            SELECT latest.id FROM gmp_records AS latest
            WHERE latest.ipoId = g.ipoId
            ORDER BY latest.fetchedAt DESC, latest.id DESC
            LIMIT 1
        )
        """
    )
    fun observeLatestGmpForAllIpos(): Flow<List<GmpRecordEntity>>

    @Query(
        """
        SELECT record.* FROM gmp_records AS record
        WHERE record.ipoId = :ipoId AND (
            record.isManualEntry = 1 OR record.id = (
                SELECT latest.id FROM gmp_records AS latest
                WHERE latest.ipoId = record.ipoId
                  AND latest.snapshotDate = record.snapshotDate
                  AND latest.isManualEntry = 0
                ORDER BY latest.fetchedAt DESC, latest.id DESC
                LIMIT 1
            )
        )
        ORDER BY record.snapshotDate ASC, record.fetchedAt ASC
        """
    )
    fun observeGmpHistory(ipoId: String): Flow<List<GmpRecordEntity>>

    @Query("SELECT * FROM gmp_records WHERE ipoId = :ipoId ORDER BY fetchedAt DESC LIMIT 1")
    suspend fun getLatestGmpForIpo(ipoId: String): GmpRecordEntity?

    @Query(
        """
        SELECT * FROM gmp_records 
        WHERE ipoId = :ipoId AND snapshotDate = :snapshotDate AND isManualEntry = 0 
        ORDER BY fetchedAt DESC LIMIT 1
        """
    )
    suspend fun getAutoGmpForDate(ipoId: String, snapshotDate: String): GmpRecordEntity?

    @Query("SELECT * FROM gmp_records WHERE snapshotDate = :snapshotDate AND isManualEntry = 0")
    suspend fun getAutoGmpsForDate(snapshotDate: String): List<GmpRecordEntity>

    @Query("SELECT * FROM gmp_records WHERE id = :recordId")
    suspend fun getById(recordId: Long): GmpRecordEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGmpRecord(record: GmpRecordEntity): Long

    @Update
    suspend fun updateGmpRecord(record: GmpRecordEntity)

    @Query("DELETE FROM gmp_records WHERE id = :recordId AND isManualEntry = 1")
    suspend fun deleteManualGmpRecord(recordId: Long)
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions")
    suspend fun getAllSubscriptions(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE ipoId = :ipoId")
    suspend fun getForIpo(ipoId: String): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscription(subscription: SubscriptionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscriptions(subscriptions: List<SubscriptionEntity>)
}

@Dao
interface GmpSourceDao {
    @Query("SELECT * FROM gmp_sources ORDER BY priority ASC, sourceName ASC")
    fun observeSources(): Flow<List<GmpSourceEntity>>

    @Query("SELECT * FROM gmp_sources ORDER BY priority ASC, sourceName ASC")
    suspend fun getAllSources(): List<GmpSourceEntity>

    @Query("SELECT * FROM gmp_sources WHERE isEnabled = 1 ORDER BY priority ASC, sourceName ASC")
    suspend fun getEnabledSources(): List<GmpSourceEntity>

    @Query("SELECT * FROM gmp_sources WHERE id = :sourceId")
    suspend fun getSourceById(sourceId: String): GmpSourceEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(sources: List<GmpSourceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSource(source: GmpSourceEntity)

    @Update
    suspend fun updateSources(sources: List<GmpSourceEntity>)

    @Query("DELETE FROM gmp_sources WHERE id = :sourceId")
    suspend fun deleteSource(sourceId: String)
}

@Dao
interface RetryStateDao {
    @Query("SELECT * FROM retry_states WHERE ipoId = :ipoId AND monitoringDate = :dateIso LIMIT 1")
    suspend fun getRetryState(ipoId: String, dateIso: String): RetryStateEntity?

    @Query("SELECT * FROM retry_states WHERE monitoringDate = :dateIso AND monitoringActive = 1")
    suspend fun getActiveRetryStates(dateIso: String): List<RetryStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRetryState(state: RetryStateEntity): Long

    @Query("UPDATE retry_states SET monitoringActive = 0 WHERE monitoringDate < :todayIso AND monitoringActive = 1")
    suspend fun deactivateStaleStates(todayIso: String)
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY createdAt DESC")
    fun observeAllNotifications(): Flow<List<NotificationRecordEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM notifications 
        WHERE ipoId = :ipoId 
          AND notificationType = :type 
          AND createdAt >= :sinceMillis
        """
    )
    suspend fun countNotificationsSince(
        ipoId: String,
        type: NotificationType,
        sinceMillis: Long
    ): Int

    @Query(
        """
        SELECT COUNT(*) FROM notifications
        WHERE ipoId = :ipoId
          AND notificationType = :type
          AND deliverySucceeded = 1
        """
    )
    suspend fun countDeliveredNotifications(
        ipoId: String,
        type: NotificationType
    ): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertNotification(record: NotificationRecordEntity): Long
}

@Dao
interface IpoSourceLinkDao {
    @Query("SELECT * FROM ipo_source_links")
    suspend fun getAllLinks(): List<IpoSourceLinkEntity>

    @Query("SELECT * FROM ipo_source_links WHERE ipoId = :ipoId")
    suspend fun getLinksForIpo(ipoId: String): List<IpoSourceLinkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLink(link: IpoSourceLinkEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLinks(links: List<IpoSourceLinkEntity>)
}
