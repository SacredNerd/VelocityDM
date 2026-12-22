package com.velocitydm.core.storage.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.TypeConverter
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import kotlinx.coroutines.flow.Flow

class DownloadTypeConverters {
    @TypeConverter
    fun fromStatus(status: DownloadStatus): String = status.name

    @TypeConverter
    fun toStatus(value: String): DownloadStatus =
        runCatching { DownloadStatus.valueOf(value) }.getOrDefault(DownloadStatus.ERROR)

    @TypeConverter
    fun fromSourceType(type: DownloadSourceType): String = type.name

    @TypeConverter
    fun toSourceType(value: String): DownloadSourceType =
        runCatching { DownloadSourceType.valueOf(value) }.getOrDefault(DownloadSourceType.HTTP)
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status IN (:statuses) ORDER BY createdAt DESC")
    fun observeByStatuses(statuses: List<DownloadStatus>): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE gid = :gid LIMIT 1")
    suspend fun getByGid(gid: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE status IN ('ACTIVE', 'EXTRACTING')")
    suspend fun getActiveOrExtracting(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE LOWER(fileName) = LOWER(:fileName) ORDER BY createdAt DESC LIMIT 1")
    suspend fun findByFileName(fileName: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED' ORDER BY createdAt DESC")
    suspend fun getCompleted(): List<DownloadEntity>

    @Query("UPDATE downloads SET finalUri = :newUri WHERE finalUri = :oldUri")
    suspend fun updateFinalUri(oldUri: String, newUri: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DownloadEntity)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: String)
}
