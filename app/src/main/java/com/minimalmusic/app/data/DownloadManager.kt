package com.minimalmusic.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Writes authorized downloads only. YouTube downloading is intentionally not wired to this class,
 * because YouTube's access controls do not permit it.
 */
class DownloadManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
) {
    suspend fun saveAuthorizedAudio(
        url: String,
        headers: Map<String, String>,
        fileName: String,
        mimeType: String?,
        title: String?,
        artist: String?,
        album: String?,
        contentLengthHint: Long? = null,
        onProgress: (bytesWritten: Long, totalBytes: Long?) -> Unit = { _, _ -> },
    ): Result<Uri> =
        withContext(Dispatchers.IO) {
            val settings = settingsRepository.currentSettings()
            val safeName = sanitizeFileName(fileName)
            if (settings.downloadFolderUri != null) {
                downloadToTree(
                    treeUriString = settings.downloadFolderUri,
                    url = url,
                    headers = headers,
                    fileName = safeName,
                    mimeType = mimeType,
                    contentLengthHint = contentLengthHint,
                    onProgress = onProgress,
                )
            } else {
                downloadToMediaStore(
                    url = url,
                    headers = headers,
                    fileName = safeName,
                    mimeType = mimeType,
                    title = title,
                    artist = artist,
                    album = album,
                    contentLengthHint = contentLengthHint,
                    onProgress = onProgress,
                )
            }
        }

    private fun downloadToMediaStore(
        url: String,
        headers: Map<String, String>,
        fileName: String,
        mimeType: String?,
        title: String?,
        artist: String?,
        album: String?,
        contentLengthHint: Long?,
        onProgress: (Long, Long?) -> Unit,
    ): Result<Uri> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result.failure(IOException("Downloads to the public music folder require Android 10 or newer."))
        }
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = "${Environment.DIRECTORY_MUSIC}/MinimalMusic/"
        val uniqueName = uniqueMediaStoreName(resolver, collection, relativePath, fileName)
        val availableBytes = runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrNull()
        if (availableBytes != null && contentLengthHint != null && contentLengthHint > availableBytes) {
            return Result.failure(IOException("Not enough storage space."))
        }
        val values =
            ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, uniqueName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType ?: "audio/*")
                put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
                title?.takeIf { it.isNotBlank() }?.let { put(MediaStore.Audio.Media.TITLE, it) }
                artist?.takeIf { it.isNotBlank() }?.let { put(MediaStore.Audio.Media.ARTIST, it) }
                album?.takeIf { it.isNotBlank() }?.let { put(MediaStore.Audio.Media.ALBUM, it) }
            }
        val target = resolver.insert(collection, values) ?: return Result.failure(IOException("Unable to create the download file."))
        return try {
            val connection = openConnection(url, headers)
            try {
                if (connection.responseCode !in 200..299) {
                    return Result.failure(IOException("Download failed with HTTP ${connection.responseCode}."))
                }
                val total = connection.contentLengthLong.takeIf { it > 0L } ?: contentLengthHint
                if (availableBytes != null && total != null && total > availableBytes) {
                    return Result.failure(IOException("Not enough storage space."))
                }
                resolver.openOutputStream(target, "w")?.use { output ->
                    connection.inputStream.use { input ->
                        copyWithProgress(input, output, total, onProgress)
                    }
                } ?: return Result.failure(IOException("Unable to open the download destination."))
            } finally {
                connection.disconnect()
            }
            val completed = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
            resolver.update(target, completed, null, null)
            Result.success(target)
        } catch (error: Exception) {
            runCatching { resolver.delete(target, null, null) }
            Result.failure(error)
        }
    }

    private fun downloadToTree(
        treeUriString: String,
        url: String,
        headers: Map<String, String>,
        fileName: String,
        mimeType: String?,
        contentLengthHint: Long?,
        onProgress: (Long, Long?) -> Unit,
    ): Result<Uri> {
        val treeUri = Uri.parse(treeUriString)
        val hasWritePermission =
            context.contentResolver.persistedUriPermissions.any {
                it.uri == treeUri && it.isWritePermission
            }
        if (!hasWritePermission) return Result.failure(IOException("Download folder access was revoked."))
        val tree = DocumentFile.fromTreeUri(context, treeUri) ?: return Result.failure(IOException("Download folder is unavailable."))
        val uniqueName = uniqueTreeName(tree, fileName)
        val document = tree.createFile(mimeType ?: "audio/*", uniqueName) ?: return Result.failure(IOException("Unable to create the download file."))
        return try {
            val connection = openConnection(url, headers)
            try {
                if (connection.responseCode !in 200..299) {
                    return Result.failure(IOException("Download failed with HTTP ${connection.responseCode}."))
                }
                val total = connection.contentLengthLong.takeIf { it > 0L } ?: contentLengthHint
                context.contentResolver.openOutputStream(document.uri, "w")?.use { output ->
                    connection.inputStream.use { input ->
                        copyWithProgress(input, output, total, onProgress)
                    }
                } ?: return Result.failure(IOException("Unable to open the download destination."))
            } finally {
                connection.disconnect()
            }
            Result.success(document.uri)
        } catch (error: Exception) {
            runCatching { document.delete() }
            Result.failure(error)
        }
    }

    private fun openConnection(
        url: String,
        headers: Map<String, String>,
    ): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            headers.forEach { (key, value) -> runCatching { setRequestProperty(key, value) } }
        }

    private fun copyWithProgress(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        total: Long?,
        onProgress: (Long, Long?) -> Unit,
    ) {
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            written += count
            onProgress(written, total)
        }
        output.flush()
    }

    private fun uniqueMediaStoreName(
        resolver: android.content.ContentResolver,
        collection: Uri,
        relativePath: String,
        fileName: String,
    ): String {
        val base = fileName.substringBeforeLast('.', fileName)
        val extension = fileName.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var candidate = fileName
        var counter = 1
        while (mediaStoreNameExists(resolver, collection, relativePath, candidate)) {
            candidate = "$base ($counter)$extension"
            counter++
        }
        return candidate
    }

    private fun mediaStoreNameExists(
        resolver: android.content.ContentResolver,
        collection: Uri,
        relativePath: String,
        name: String,
    ): Boolean =
        resolver
            .query(
                collection,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ?",
                arrayOf(name, relativePath),
                null,
            )?.use { it.moveToFirst() } ?: false

    private fun uniqueTreeName(
        tree: DocumentFile,
        fileName: String,
    ): String {
        val base = fileName.substringBeforeLast('.', fileName)
        val extension = fileName.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var candidate = fileName
        var counter = 1
        while (tree.findFile(candidate) != null) {
            candidate = "$base ($counter)$extension"
            counter++
        }
        return candidate
    }

    private fun sanitizeFileName(name: String): String {
        val cleaned = name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().trim('.')
        return cleaned.ifBlank { "audio" }.take(180)
    }
}
