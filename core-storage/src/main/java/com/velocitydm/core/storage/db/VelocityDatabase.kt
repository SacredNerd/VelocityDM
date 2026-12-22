package com.velocitydm.core.storage.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [DownloadEntity::class],
    version = 3,
    exportSchema = false
)
@TypeConverters(DownloadTypeConverters::class)
abstract class VelocityDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
}
