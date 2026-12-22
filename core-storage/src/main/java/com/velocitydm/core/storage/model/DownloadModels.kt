package com.velocitydm.core.storage.model

enum class DownloadStatus {
    EXTRACTING,
    QUEUED,
    ACTIVE,
    PAUSED,
    COMPLETED,
    ERROR
}

enum class DownloadSourceType {
    HTTP,
    TORRENT,
    SOCIAL_MEDIA,
    BROWSER
}
