package com.ipomonitor.app.data.database

import androidx.room.TypeConverter
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.domain.models.NotificationType

class Converters {
    @TypeConverter
    fun fromIpoStatus(status: IpoStatus): String = status.name

    @TypeConverter
    fun toIpoStatus(value: String): IpoStatus =
        IpoStatus.entries.firstOrNull { it.name == value } ?: IpoStatus.UPCOMING

    @TypeConverter
    fun fromNotificationType(type: NotificationType): String = type.name

    @TypeConverter
    fun toNotificationType(value: String): NotificationType =
        NotificationType.entries.firstOrNull { it.name == value } ?: NotificationType.GMP_ABOVE_THRESHOLD
}
