package com.minimalmusic.app.data.local

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LocalScanner(
    private val context: Context,
) {
    private val audioExtensions =
        setOf(
            "mp3",
            "m4a",
            "aac",
            "flac",
            "ogg",
            "oga",
            "opus",
            "wav",
            "wave",
        )

    fun hasPersistedPermission(treeUri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == treeUri && permission.isReadPermission
        }

    suspend fun scan(
        treeUri: Uri,
        existing: Map<String, LocalTrackEntity>,
        onProgress: (Int) -> Unit,
    ): List<LocalTrackEntity> =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val rootId =
                try {
                    DocumentsContract.getTreeDocumentId(treeUri)
                } catch (error: SecurityException) {
                    throw error
                }
            val discovered = ArrayList<LocalTrackEntity>()
            val pending = ArrayDeque<Pair<String, Int>>()
            pending.add(rootId to 0)
            val projection =
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                )
            while (pending.isNotEmpty()) {
                val (parentId, depth) = pending.removeFirst()
                if (depth > MAX_DEPTH) continue
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
                val cursor =
                    try {
                        resolver.query(childrenUri, projection, null, null, null)
                    } catch (error: SecurityException) {
                        throw error
                    } ?: continue
                cursor.use {
                    val idIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modifiedIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (idIndex < 0 || nameIndex < 0 || mimeIndex < 0) continue
                    while (it.moveToNext()) {
                        val documentId = it.getString(idIndex) ?: continue
                        val name = it.getString(nameIndex) ?: continue
                        val mimeType = it.getString(mimeIndex)
                        val size = if (sizeIndex >= 0 && !it.isNull(sizeIndex)) it.getLong(sizeIndex) else 0L
                        val modified = if (modifiedIndex >= 0 && !it.isNull(modifiedIndex)) it.getLong(modifiedIndex) else 0L
                        if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                            pending.add(documentId to depth + 1)
                            continue
                        }
                        if (!isAudio(name, mimeType)) continue
                        val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                        val uriString = documentUri.toString()
                        val cached = existing[uriString]
                        val entity =
                            if (cached != null && cached.lastModified == modified && cached.sizeBytes == size) {
                                cached
                            } else {
                                readMetadata(
                                    uri = documentUri,
                                    uriString = uriString,
                                    fileName = name,
                                    mimeType = mimeType,
                                    sizeBytes = size,
                                    lastModified = modified,
                                )
                            }
                        discovered.add(entity)
                        onProgress(discovered.size)
                    }
                }
            }
            discovered
        }

    private fun isAudio(
        name: String,
        mimeType: String?,
    ): Boolean {
        if (mimeType?.startsWith("audio/", ignoreCase = true) == true) return true
        val extension = name.substringAfterLast('.', "").lowercase()
        return extension in audioExtensions
    }

    private fun readMetadata(
        uri: Uri,
        uriString: String,
        fileName: String,
        mimeType: String?,
        sizeBytes: Long,
        lastModified: Long,
    ): LocalTrackEntity {
        val fallbackTitle = fileName.substringBeforeLast('.').ifBlank { fileName }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val title =
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: fallbackTitle
            val artist =
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    ?: ""
            val album =
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: ""
            val duration =
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.coerceAtLeast(0L)
                    ?: 0L
            LocalTrackEntity(
                uri = uriString,
                fileName = fileName,
                title = title,
                artist = artist,
                album = album,
                durationMs = duration,
                mimeType = mimeType ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                sizeBytes = sizeBytes,
                lastModified = lastModified,
            )
        } catch (_: Exception) {
            LocalTrackEntity(
                uri = uriString,
                fileName = fileName,
                title = fallbackTitle,
                artist = "",
                album = "",
                durationMs = 0L,
                mimeType = mimeType,
                sizeBytes = sizeBytes,
                lastModified = lastModified,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {
        private const val MAX_DEPTH = 32
    }
}
