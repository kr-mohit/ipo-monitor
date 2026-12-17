package com.ipomonitor.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ipomonitor.app.MainActivity
import com.ipomonitor.app.R
import com.ipomonitor.app.data.database.dao.NotificationDao
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.database.entities.NotificationRecordEntity
import com.ipomonitor.app.domain.models.NotificationType
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils

class NotificationHelper(
    private val context: Context,
    private val notificationDao: NotificationDao
) {
    companion object {
        const val CHANNEL_IPO_ALERTS = "ipo_alerts_channel"
        const val CHANNEL_GMP_STATUS = "gmp_unavailable_channel"
        const val EXTRA_IPO_ID = "extra_ipo_id"
    }

    fun createNotificationChannels() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val alertChannel = NotificationChannel(
            CHANNEL_IPO_ALERTS,
            "IPO GMP Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts when an IPO closing today has GMP above your configured threshold."
        }

        val statusChannel = NotificationChannel(
            CHANNEL_GMP_STATUS,
            "GMP Monitoring Alerts",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Alerts when GMP cannot be retrieved after 3 retry cycles."
        }

        manager.createNotificationChannel(alertChannel)
        manager.createNotificationChannel(statusChannel)
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    suspend fun sendAboveThresholdAlert(
        ipo: IpoEntity,
        gmp: GmpRecordEntity,
        notificationsEnabled: Boolean
    ): Boolean {
        val startOfToday = IstTimeUtils.startOfTodayIstMillis()
        val alreadySent = notificationDao.countNotificationsSince(
            ipoId = ipo.id,
            type = NotificationType.GMP_ABOVE_THRESHOLD,
            sinceMillis = startOfToday
        ) > 0
        if (alreadySent) return false

        val pct = gmp.gmpPercentage ?: GmpCalculator.calculatePercentage(gmp.gmpRupees, ipo.issuePrice)
        val gmpRupeesText = GmpCalculator.formatRupees(gmp.gmpRupees)
        val gmpPctText = GmpCalculator.formatPercentage(pct)
        val issuePriceText = ipo.issuePrice?.let { GmpCalculator.formatRupees(it) } ?: "TBA"
        val closingDateText = IstTimeUtils.formatClosingDateNotification(ipo.closingDate)
        val sourceText = if (gmp.isManualEntry) "Manually entered" else gmp.sourceName
        val updatedTimeText = IstTimeUtils.formatTimeDisplay(gmp.sourceUpdatedAt ?: gmp.fetchedAt)

        val message = buildString {
            appendLine("GMP: $gmpRupeesText | $gmpPctText")
            appendLine("Issue Price: $issuePriceText")
            appendLine("Closing Date: $closingDateText")
            appendLine("Source: $sourceText")
            appendLine("Last Updated: $updatedTimeText")
            append("Tap to view IPO details.")
        }

        val delivered = postSystemNotification(
            notificationId = ("alert_${ipo.id}_${IstTimeUtils.todayIsoIst()}").hashCode(),
            channelId = CHANNEL_IPO_ALERTS,
            title = "IPO MONITOR • ${ipo.ipoName}",
            shortText = "GMP $gmpRupeesText ($gmpPctText) • Closing $closingDateText",
            bigText = message,
            ipoId = ipo.id,
            notificationsEnabled = notificationsEnabled
        )

        notificationDao.insertNotification(
            NotificationRecordEntity(
                ipoId = ipo.id,
                ipoName = ipo.ipoName,
                notificationType = NotificationType.GMP_ABOVE_THRESHOLD,
                gmpPercentage = pct,
                sourceName = sourceText,
                message = message,
                createdAt = System.currentTimeMillis(),
                deliveryAttempted = notificationsEnabled,
                deliverySucceeded = delivered
            )
        )
        return delivered
    }

    suspend fun sendGmpUnavailableAlert(
        ipo: IpoEntity,
        failedCycles: Int,
        notificationsEnabled: Boolean
    ): Boolean {
        val startOfToday = IstTimeUtils.startOfTodayIstMillis()
        val alreadySent = notificationDao.countNotificationsSince(
            ipoId = ipo.id,
            type = NotificationType.GMP_UNAVAILABLE_3_CYCLES,
            sinceMillis = startOfToday
        ) > 0
        if (alreadySent) return false

        val message = "${ipo.ipoName} is closing today, but we couldn't fetch its GMP after " +
            "$failedCycles retry cycles.\n\nPlease open the app and check manually."

        val delivered = postSystemNotification(
            notificationId = ("fail_${ipo.id}_${IstTimeUtils.todayIsoIst()}").hashCode(),
            channelId = CHANNEL_GMP_STATUS,
            title = "IPO Monitor – GMP Unavailable",
            shortText = "${ipo.ipoName} closing today; GMP unavailable after $failedCycles cycles.",
            bigText = message,
            ipoId = ipo.id,
            notificationsEnabled = notificationsEnabled
        )

        notificationDao.insertNotification(
            NotificationRecordEntity(
                ipoId = ipo.id,
                ipoName = ipo.ipoName,
                notificationType = NotificationType.GMP_UNAVAILABLE_3_CYCLES,
                gmpPercentage = null,
                sourceName = null,
                message = message,
                createdAt = System.currentTimeMillis(),
                deliveryAttempted = notificationsEnabled,
                deliverySucceeded = delivered
            )
        )
        return delivered
    }

    private fun postSystemNotification(
        notificationId: Int,
        channelId: String,
        title: String,
        shortText: String,
        bigText: String,
        ipoId: String,
        notificationsEnabled: Boolean
    ): Boolean {
        if (!notificationsEnabled || !hasNotificationPermission()) return false
        createNotificationChannels()

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_IPO_ID, ipoId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            ipoId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(shortText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setPriority(
                if (channelId == CHANNEL_IPO_ALERTS) NotificationCompat.PRIORITY_HIGH
                else NotificationCompat.PRIORITY_DEFAULT
            )
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        return try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
