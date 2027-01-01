package com.minimalmusic.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalTrackDao {
    @Query("SELECT * FROM local_tracks ORDER BY title COLLATE NOCASE ASC, artist COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<LocalTrackEntity>>

    @Query("SELECT * FROM local_tracks ORDER BY title COLLATE NOCASE ASC, artist COLLATE NOCASE ASC")
    suspend fun getAll(): List<LocalTrackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tracks: List<LocalTrackEntity>)

    @Query("DELETE FROM local_tracks WHERE uri IN (:uris)")
    suspend fun deleteUris(uris: List<String>)

    @Query("DELETE FROM local_tracks")
    suspend fun clear()
}
