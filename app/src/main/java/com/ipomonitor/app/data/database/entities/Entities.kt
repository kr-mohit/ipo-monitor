package com.ipomonitor.app.data.database.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.domain.models.NotificationType

@Entity(
    tableName = "ipos",
    indices = [
        Index(value = ["closingDate"]),
        Index(value = ["status"]),
        Index(value = ["ipoName"])
    ]
)
data class IpoEntity(
    @PrimaryKey val id: String,
    val ipoName: String,
    val companyName: String,
    val issuePrice: Double?,
    val priceBand: String?,
    val openingDate: String?,
    val closingDate: String?,
    val allotmentDate: String?,
    val listingDate: String?,
    val lotSize: Int?,
    val issueSize: String?,
    val exchange: String?,
    val status: IpoStatus,
    val actualListingPrice: Double? = null,
    val actualListingGainPercent: Double? = null,
    val lastFetchedAt: Long
)

@Entity(
    tableName = "gmp_records",
    foreignKeys = [
        ForeignKey(
            entity = IpoEntity::class,
            parentColumns = ["id"],
            childColumns = ["ipoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ipoId"]),
        Index(value = ["ipoId", "fetchedAt"]),
        Index(value = ["ipoId", "snapshotDate", "isManualEntry"])
    ]
)
data class GmpRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ipoId: String,
    val gmpRupees: Double,
    val gmpPercentage: Double?,
    val sourceName: String,
    val sourceUrl: String,
    val sourceUpdatedAt: Long?,
    val fetchedAt: Long,
    val snapshotDate: String,
    val isManualEntry: Boolean,
    val notes: String? = null
)

@Entity(
    tableName = "subscriptions",
    foreignKeys = [
        ForeignKey(
            entity = IpoEntity::class,
            parentColumns = ["id"],
            childColumns = ["ipoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ipoId"], unique = true)
    ]
)
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ipoId: String,
    val qib: Double?,
    val nii: Double?,
    val retail: Double?,
    val overall: Double?,
    val sourceName: String,
    val updatedAt: Long
)

@Entity(
    tableName = "gmp_sources",
    indices = [
        Index(value = ["priority"]),
        Index(value = ["adapterIdentifier"])
    ]
)
data class GmpSourceEntity(
    @PrimaryKey val id: String,
    val sourceName: String,
    val sourceUrl: String,
    val priority: Int,
    val isEnabled: Boolean,
    val lastSuccessfulFetch: Long?,
    val lastError: String?,
    val lastStatus: String,
    val adapterIdentifier: String,
    val isCustom: Boolean = false
)

@Entity(
    tableName = "retry_states",
    foreignKeys = [
        ForeignKey(
            entity = IpoEntity::class,
            parentColumns = ["id"],
            childColumns = ["ipoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ipoId", "monitoringDate"], unique = true),
        Index(value = ["monitoringActive"])
    ]
)
data class RetryStateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ipoId: String,
    val monitoringDate: String,
    val failedCycles: Int,
    val lastAttemptAt: Long?,
    val nextRetryAt: Long?,
    val failureNotificationSent: Boolean,
    val aboveThresholdNotificationSent: Boolean,
    val monitoringActive: Boolean,
    val lastFailureReason: String? = null
)

@Entity(
    tableName = "notifications",
    foreignKeys = [
        ForeignKey(
            entity = IpoEntity::class,
            parentColumns = ["id"],
            childColumns = ["ipoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ipoId"]),
        Index(value = ["createdAt"])
    ]
)
data class NotificationRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ipoId: String,
    val ipoName: String,
    val notificationType: NotificationType,
    val gmpPercentage: Double?,
    val sourceName: String?,
    val message: String,
    val createdAt: Long,
    val deliveryAttempted: Boolean,
    val deliverySucceeded: Boolean
)

@Entity(
    tableName = "ipo_source_links",
    foreignKeys = [
        ForeignKey(
            entity = IpoEntity::class,
            parentColumns = ["id"],
            childColumns = ["ipoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ipoId", "sourceId"], unique = true)
    ]
)
data class IpoSourceLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ipoId: String,
    val sourceId: String,
    val directUrl: String,
    val verifiedAt: Long
)
