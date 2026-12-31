package com.minimalmusic.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "local_tracks")
data class LocalTrackEntity(
    @PrimaryKey val uri: String,
    val fileName: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val mimeType: String?,
    val sizeBytes: Long,
    val lastModified: Long,
)
