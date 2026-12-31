package com.minimalmusic.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [LocalTrackEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class LocalMusicDatabase : RoomDatabase() {
    abstract fun localTrackDao(): LocalTrackDao
}
