package com.minimalmusic.app.data.local

import android.net.Uri
import androidx.room.withTransaction
import com.minimalmusic.app.model.Track
import com.minimalmusic.app.model.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

sealed interface ScanOutcome {
    data class Success(val count: Int) : ScanOutcome

    data object PermissionRevoked : ScanOutcome

    data class Failure(val cause: Throwable? = null) : ScanOutcome
}

class LocalMusicRepository(
    private val database: LocalMusicDatabase,
    private val scanner: LocalScanner,
) {
    private val dao = database.localTrackDao()

    val tracks: Flow<List<Track>> =
        dao.observeAll().map { entities -> entities.map { it.toTrack() } }

    fun hasPermission(treeUriString: String): Boolean =
        runCatching { scanner.hasPersistedPermission(Uri.parse(treeUriString)) }.getOrDefault(false)

    suspend fun getAll(): List<Track> =
        withContext(Dispatchers.IO) { dao.getAll().map { it.toTrack() } }

    suspend fun clear() {
        withContext(Dispatchers.IO) { dao.clear() }
    }

    suspend fun scan(
        treeUri: Uri,
        onProgress: (Int) -> Unit = {},
    ): ScanOutcome =
        withContext(Dispatchers.IO) {
            if (!scanner.hasPersistedPermission(treeUri)) return@withContext ScanOutcome.PermissionRevoked
            val existing = dao.getAll().associateBy { it.uri }
            val discovered =
                try {
                    scanner.scan(treeUri, existing, onProgress)
                } catch (_: SecurityException) {
                    return@withContext ScanOutcome.PermissionRevoked
                } catch (error: Exception) {
                    return@withContext ScanOutcome.Failure(error)
                }
            val discoveredUris = discovered.mapTo(HashSet()) { it.uri }
            val removed = existing.keys.filterNot { it in discoveredUris }
            val changed = discovered.filter { existing[it.uri] != it }
            try {
                database.withTransaction {
                    removed.chunked(SQLITE_CHUNK).forEach { chunk -> dao.deleteUris(chunk) }
                    changed.chunked(SQLITE_CHUNK).forEach { chunk -> dao.upsertAll(chunk) }
                }
            } catch (error: Exception) {
                return@withContext ScanOutcome.Failure(error)
            }
            ScanOutcome.Success(discovered.size)
        }

    companion object {
        private const val SQLITE_CHUNK = 400
    }
}

private fun LocalTrackEntity.toTrack(): Track =
    Track(
        source = TrackSource.LOCAL,
        id = uri,
        title = title,
        artist = artist,
        album = album.takeIf { it.isNotBlank() },
        durationMs = durationMs,
        contentUri = uri,
    )
