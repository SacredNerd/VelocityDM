package com.velocitydm.core.storage.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val gid: String? = null,
    val url: String,
    val fileName: String,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val connections: Int = 16,
    val partsProgress: String? = null,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val sourceType: DownloadSourceType = DownloadSourceType.HTTP,
    val turboMerge: Boolean = true,
    val thumbnailUrl: String? = null,
    val headersJson: String? = null,
    val customSafTreeUri: String? = null,
    val stagingPath: String? = null,
    val finalUri: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)
