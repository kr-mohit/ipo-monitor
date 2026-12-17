package com.ipomonitor.app.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ipomonitor.app.data.database.dao.GmpDao
import com.ipomonitor.app.data.database.dao.GmpSourceDao
import com.ipomonitor.app.data.database.dao.IpoDao
import com.ipomonitor.app.data.database.dao.IpoSourceLinkDao
import com.ipomonitor.app.data.database.dao.NotificationDao
import com.ipomonitor.app.data.database.dao.RetryStateDao
import com.ipomonitor.app.data.database.dao.SubscriptionDao
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.GmpSourceEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.database.entities.IpoSourceLinkEntity
import com.ipomonitor.app.data.database.entities.NotificationRecordEntity
import com.ipomonitor.app.data.database.entities.RetryStateEntity
import com.ipomonitor.app.data.database.entities.SubscriptionEntity

@Database(
    entities = [
        IpoEntity::class,
        GmpRecordEntity::class,
        SubscriptionEntity::class,
        GmpSourceEntity::class,
        RetryStateEntity::class,
        NotificationRecordEntity::class,
        IpoSourceLinkEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ipoDao(): IpoDao
    abstract fun gmpDao(): GmpDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun gmpSourceDao(): GmpSourceDao
    abstract fun retryStateDao(): RetryStateDao
    abstract fun notificationDao(): NotificationDao
    abstract fun ipoSourceLinkDao(): IpoSourceLinkDao

    companion object {
        const val DATABASE_NAME = "ipo_monitor.db"

        /**
         * Example forward migration template preserved for future schema additions without destructive fallback.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Reserved for future schema migrations.
            }
        }

        fun create(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                DATABASE_NAME
            ).build()
        }
    }
}
