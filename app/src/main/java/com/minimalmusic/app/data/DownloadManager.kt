package com.minimalmusic.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.minimalmusic.app.data.youtube.YouTubeRepository
import com.minimalmusic.app.model.Track
import com.minimalmusic.app.model.TrackSource
import com.metrolist.innertubex.extraction.ExtractedStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

sealed interface DownloadState {
    data class Running(val fraction: Float? = null) : DownloadState

    data object Completed : DownloadState

    data class Failed(val message: String) : DownloadState
}

/**
 * Downloads audio-only YouTube Music streams.
 *
 * googlevideo paces long continuous GETs down to roughly playback speed, so the
 * audio is fetched sequentially in bounded 2 MB byte ranges. The fetch is
 * dressed in the headers that minted the URL and, if the URL is stood down
 * mid-download, it is re-resolved once and the length is checked before
 * resuming.
 */
class DownloadManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val youTubeRepository: YouTubeRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val states: StateFlow<Map<String, DownloadState>> = _states.asStateFlow()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun download(track: Track) {
        if (track.source != TrackSource.YOUTUBE) return
        val key = track.mediaKey
        if (_states.value[key] == DownloadState.Completed) return
        if (!inFlight.add(key)) return
        setState(key, DownloadState.Running(null))
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    performDownload(track) { written, total ->
                        val fraction =
                            if (total != null && total > 0L) {
                                (written.toFloat() / total).coerceIn(0f, 1f)
                            } else {
                                null
                            }
                        setState(key, DownloadState.Running(fraction))
                    }
                }
                setState(key, DownloadState.Completed)
            } catch (cancelled: CancellationException) {
                setState(key, DownloadState.Failed("Cancelled"))
                throw cancelled
            } catch (error: Throwable) {
                setState(key, DownloadState.Failed(error.friendlyMessage()))
            } finally {
                inFlight.remove(key)
            }
        }
    }

    private fun setState(
        key: String,
        state: DownloadState,
    ) {
        _states.update { it + (key to state) }
    }

    private suspend fun performDownload(
        track: Track,
        onProgress: (Long, Long?) -> Unit,
    ): Uri {
        val initial = youTubeRepository.resolveDownloadStream(track.id)
        val format = formatFor(initial)
        val fileName = buildFileName(track, format.extension)
        val settings = settingsRepository.currentSettings()
        val destination =
            createDestination(
                treeUriString = settings.downloadFolderUri,
                fileName = fileName,
                format = format,
                track = track,
                contentLengthHint = contentLengthOf(initial),
            )
        try {
            destination.open().use { sink ->
                fetchRanges(
                    initial = initial,
                    sink = sink,
                    onProgress = onProgress,
                    reResolve = { youTubeRepository.resolveDownloadStream(track.id) },
                )
            }
            return destination.commit()
        } catch (error: Throwable) {
            runCatching { destination.abort() }
            throw error
        }
    }

    private suspend fun fetchRanges(
        initial: ExtractedStream,
        sink: OutputStream,
        onProgress: (Long, Long?) -> Unit,
        reResolve: suspend () -> ExtractedStream,
    ) {
        var stream = initial
        val total = contentLengthOf(stream)
        if (total == null) {
            fetchWhole(stream, sink, onProgress)
            return
        }
        var position = 0L
        var reresolved = false
        val buffer = ByteArray(BUFFER_BYTES)

        while (position < total) {
            currentCoroutineContext().ensureActive()
            val start = position
            val end = minOf(start + CHUNK_BYTES, total) - 1L
            val connection = openRange(stream, start, end)
            val code = connection.responseCode
            if (code in REFUSAL_CODES) {
                runCatching { connection.errorStream?.close() }
                connection.disconnect()
                if (reresolved) throw IOException("Download refused (HTTP $code).")
                reresolved = true
                val refreshed = reResolve()
                val refreshedTotal = contentLengthOf(refreshed)
                if (refreshedTotal != null && refreshedTotal != total) {
                    throw IOException("The stream changed mid-download. Try again.")
                }
                stream = refreshed
                continue
            }
            if (code !in 200..299) {
                runCatching { connection.errorStream?.close() }
                connection.disconnect()
                throw IOException("Download failed (HTTP $code).")
            }
            var readThisChunk = 0L
            val chunkLimit = if (code == 206) (end - start + 1L) else (total - start)
            try {
                connection.inputStream.use { input ->
                    if (code == 200 && start > 0L) skipFully(input, start)
                    while (readThisChunk < chunkLimit) {
                        currentCoroutineContext().ensureActive()
                        val wanted = minOf(buffer.size.toLong(), chunkLimit - readThisChunk).toInt()
                        val read = input.read(buffer, 0, wanted)
                        if (read < 0) break
                        sink.write(buffer, 0, read)
                        readThisChunk += read
                        position += read
                        onProgress(position, total)
                    }
                }
            } finally {
                connection.disconnect()
            }
            if (readThisChunk == 0L) throw IOException("Download stalled. Try again.")
        }
        sink.flush()
    }

    private fun fetchWhole(
        stream: ExtractedStream,
        sink: OutputStream,
        onProgress: (Long, Long?) -> Unit,
    ) {
        val connection = openRange(stream, null, null)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Download failed (HTTP $code).")
            val total = connection.contentLengthLong.takeIf { it > 0L }
            val buffer = ByteArray(BUFFER_BYTES)
            var written = 0L
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                    written += read
                    onProgress(written, total)
                }
            }
            sink.flush()
            if (total != null && written < total) {
                throw IOException("Download stopped partway through. Try again.")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openRange(
        stream: ExtractedStream,
        start: Long?,
        end: Long?,
    ): HttpURLConnection {
        var targetUrl = stream.audioUrl
        var redirects = 0
        while (true) {
            val connection = URL(targetUrl).openConnection() as HttpURLConnection
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (start != null && end != null) {
                connection.setRequestProperty("Range", "bytes=$start-$end")
            }
            stream.headers.forEach { (name, value) ->
                if (!name.equals("Range", ignoreCase = true) &&
                    !name.equals("Accept-Encoding", ignoreCase = true)
                ) {
                    runCatching { connection.setRequestProperty(name, value) }
                }
            }
            val code = connection.responseCode
            if (code in 300..399 && redirects < MAX_REDIRECTS) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IOException("Download redirect was incomplete.")
                targetUrl = URL(URL(targetUrl), location).toString()
                redirects++
                continue
            }
            return connection
        }
    }

    private fun contentLengthOf(stream: ExtractedStream): Long? {
        stream.contentLengthBytes?.takeIf { it > 0L }?.let { return it }
        runCatching {
            Uri.parse(stream.audioUrl).getQueryParameter("clen")?.toLongOrNull()
        }.getOrNull()?.takeIf { it > 0L }?.let { return it }
        return runCatching {
            val connection = openRange(stream, 0L, 0L)
            try {
                if (connection.responseCode !in 200..299) return@runCatching null
                val contentRange = connection.getHeaderField("Content-Range")
                contentRange
                    ?.substringAfter('/', "")
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
                    ?: connection.contentLengthLong.takeIf { it > 0L }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    private fun skipFully(
        input: InputStream,
        bytes: Long,
    ) {
        var remaining = bytes
        val scratch = ByteArray(8 * 1024)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
                continue
            }
            val read = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
            if (read < 0) return
            remaining -= read
        }
    }

    private fun createDestination(
        treeUriString: String?,
        fileName: String,
        format: DownloadFormat,
        track: Track,
        contentLengthHint: Long?,
    ): Destination {
        val safeName = sanitizeFileName(fileName)
        if (treeUriString != null) {
            return createTreeDestination(treeUriString, safeName, format)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw IOException("Choose a download folder in Settings first (Android 9 and older need a folder).")
        }
        if (format.mimeType == "audio/webm") {
            throw IOException("This track has no MP4 audio. Choose a download folder in Settings to save it.")
        }
        val availableBytes =
            runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrNull()
        if (availableBytes != null && contentLengthHint != null && contentLengthHint > availableBytes) {
            throw IOException("Not enough storage space.")
        }
        return createMediaStoreDestination(safeName, format, track)
    }

    private fun createMediaStoreDestination(
        fileName: String,
        format: DownloadFormat,
        track: Track,
    ): Destination {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = "${Environment.DIRECTORY_MUSIC}/MinimalMusic/"
        val uniqueName = uniqueMediaStoreName(resolver, collection, relativePath, fileName)
        val values =
            ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, uniqueName)
                put(MediaStore.Audio.Media.MIME_TYPE, format.mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
                track.title.takeIf { it.isNotBlank() }?.let { put(MediaStore.Audio.Media.TITLE, it) }
                track.artistLabel.takeIf { it.isNotBlank() }?.let { put(MediaStore.Audio.Media.ARTIST, it) }
                track.album?.takeIf { it.isNotBlank() }?.let { put(MediaStore.Audio.Media.ALBUM, it) }
            }
        val target = resolver.insert(collection, values)
            ?: throw IOException("Unable to create the download file.")
        return MediaStoreDestination(resolver, target)
    }

    private fun createTreeDestination(
        treeUriString: String,
        fileName: String,
        format: DownloadFormat,
    ): Destination {
        val treeUri = Uri.parse(treeUriString)
        val hasWritePermission =
            context.contentResolver.persistedUriPermissions.any {
                it.uri == treeUri && it.isWritePermission
            }
        if (!hasWritePermission) throw IOException("Download folder access was revoked.")
        val tree = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IOException("Download folder is unavailable.")
        val uniqueName = uniqueTreeName(tree, fileName)
        val document = tree.createFile(format.mimeType, uniqueName)
            ?: throw IOException("Unable to create the download file.")
        return TreeDestination(context.contentResolver, document)
    }

    private fun formatFor(stream: ExtractedStream): DownloadFormat {
        val mime = stream.mimeType.orEmpty().lowercase()
        val url = stream.audioUrl.lowercase()
        return when {
            mime.contains("mp4") || mime.contains("m4a") ||
                url.contains("mime=audio%2fmp4") || url.contains("mime=audio/mp4") ->
                DownloadFormat("m4a", "audio/mp4")

            mime.contains("webm") || url.contains("mime=audio%2fwebm") ->
                DownloadFormat("webm", "audio/webm")

            mime.contains("mpeg") || mime.contains("mp3") ->
                DownloadFormat("mp3", "audio/mpeg")

            else -> DownloadFormat("m4a", "audio/mp4")
        }
    }

    private fun buildFileName(
        track: Track,
        extension: String,
    ): String {
        val artist = track.artistLabel.trim()
        val title = track.title.trim().ifBlank { track.id }
        val base = if (artist.isNotBlank()) "$artist - $title" else title
        val maxBase = (180 - extension.length - 1).coerceAtLeast(1)
        return "${base.take(maxBase)}.$extension"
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

    private fun Throwable.friendlyMessage(): String {
        val text = message?.trim().orEmpty()
        return when {
            this is java.net.SocketTimeoutException -> "Download timed out. Check your connection."
            this is java.net.UnknownHostException -> "Network error. Check your connection."
            text.isNotEmpty() -> text
            else -> "Download failed. Try again."
        }
    }

    private data class DownloadFormat(
        val extension: String,
        val mimeType: String,
    )

    private interface Destination {
        fun open(): OutputStream

        fun commit(): Uri

        fun abort()
    }

    private class MediaStoreDestination(
        private val resolver: android.content.ContentResolver,
        private val target: Uri,
    ) : Destination {
        override fun open(): OutputStream =
            resolver.openOutputStream(target, "w")
                ?: throw IOException("Unable to open the download destination.")

        override fun commit(): Uri {
            val completed = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
            resolver.update(target, completed, null, null)
            return target
        }

        override fun abort() {
            runCatching { resolver.delete(target, null, null) }
        }
    }

    private class TreeDestination(
        private val resolver: android.content.ContentResolver,
        private val document: DocumentFile,
    ) : Destination {
        override fun open(): OutputStream =
            resolver.openOutputStream(document.uri, "w")
                ?: throw IOException("Unable to open the download destination.")

        override fun commit(): Uri = document.uri

        override fun abort() {
            runCatching { document.delete() }
        }
    }

    private companion object {
        const val CHUNK_BYTES = 2L * 1024 * 1024
        const val BUFFER_BYTES = 64 * 1024
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_REDIRECTS = 5
        val REFUSAL_CODES = setOf(403, 404, 410)
    }
}
