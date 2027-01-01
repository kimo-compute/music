package com.minimalmusic.app.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sequential media source that fetches bounded byte ranges. Some YouTube media endpoints
 * reject unbounded requests, and bounded requests keep buffering predictable.
 */
class ChunkedHttpDataSource(
    private val mediaUrl: String,
    private val requestHeaders: Map<String, String>,
    private val contentLength: Long?,
    private val chunkSize: Long,
) : BaseDataSource(true) {
    private var connection: HttpURLConnection? = null
    private var input: InputStream? = null
    private var readPosition = 0L
    private var chunkEndExclusive = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var opened = false
    private var currentUri: Uri = Uri.EMPTY

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        currentUri = dataSpec.uri
        readPosition = dataSpec.position.coerceAtLeast(0L)
        val total = contentLength?.takeIf { it > 0L }
        val available = total?.let { (it - readPosition).coerceAtLeast(0L) }
        bytesRemaining =
            when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> {
                    available?.let { minOf(it, dataSpec.length) } ?: dataSpec.length
                }

                available != null -> available
                else -> C.LENGTH_UNSET.toLong()
            }
        if (bytesRemaining == 0L) {
            opened = true
            transferStarted(dataSpec)
            return 0L
        }
        connect(readPosition)
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        var attempts = 0
        while (true) {
            if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
            if (contentLength != null && contentLength > 0L && readPosition >= contentLength) {
                return C.RESULT_END_OF_INPUT
            }
            if (input == null || readPosition >= chunkEndExclusive) {
                if (attempts++ >= MAX_CHUNK_ATTEMPTS) {
                    throw IOException("Unable to read media data.")
                }
                connect(readPosition)
            }
            val chunkAvailable = (chunkEndExclusive - readPosition).coerceAtLeast(1L)
            val remaining = if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining else Long.MAX_VALUE
            val requested = minOf(length.toLong(), chunkAvailable, remaining).toInt().coerceAtLeast(1)
            val count =
                try {
                    input?.read(buffer, offset, requested) ?: -1
                } catch (error: IOException) {
                    closeConnection()
                    throw error
                }
            if (count > 0) {
                readPosition += count
                if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= count
                bytesTransferred(count)
                return count
            }
            // The server may end a bounded response early. Continue from the next byte if more is expected.
            closeConnection()
            if (contentLength != null && contentLength > 0L && readPosition >= contentLength) {
                return C.RESULT_END_OF_INPUT
            }
            if (attempts++ >= MAX_CHUNK_ATTEMPTS) {
                throw IOException("Media stream ended unexpectedly.")
            }
            connect(readPosition)
        }
    }

    override fun close() {
        closeConnection()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    override fun getUri(): Uri = currentUri

    private fun connect(position: Long) {
        closeConnection()
        var targetUrl = mediaUrl
        var redirects = 0
        while (true) {
            val rangeEnd =
                if (contentLength != null && contentLength > 0L) {
                    minOf(position + chunkSize - 1L, contentLength - 1L)
                } else {
                    position + chunkSize - 1L
                }
            val conn = URL(targetUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Range", "bytes=$position-$rangeEnd")
            conn.setRequestProperty("Accept-Encoding", "identity")
            requestHeaders.forEach { (key, value) ->
                if (!key.equals("Range", ignoreCase = true) && !key.equals("Accept-Encoding", ignoreCase = true)) {
                    runCatching { conn.setRequestProperty(key, value) }
                }
            }
            val code = conn.responseCode
            if (code in 300..399 && redirects < MAX_REDIRECTS) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("Media redirect was incomplete.")
                targetUrl = URL(URL(targetUrl), location).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                runCatching { conn.errorStream?.close() }
                conn.disconnect()
                throw IOException("Media request failed with HTTP $code.")
            }
            var stream = conn.inputStream
            if (code == 200 && position > 0L) {
                var remaining = position
                val scratch = ByteArray(8192)
                while (remaining > 0L) {
                    val skipped = stream.skip(remaining)
                    if (skipped > 0L) {
                        remaining -= skipped
                        continue
                    }
                    val read = stream.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                    if (read < 0) break
                    remaining -= read
                }
            }
            connection = conn
            input = stream
            chunkEndExclusive =
                if (code == 206) {
                    minOf(rangeEnd + 1L, contentLength?.takeIf { it > 0L } ?: Long.MAX_VALUE)
                } else {
                    contentLength?.takeIf { it > 0L } ?: Long.MAX_VALUE
                }
            return
        }
    }

    private fun closeConnection() {
        runCatching { input?.close() }
        input = null
        runCatching { connection?.disconnect() }
        connection = null
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 5
        private const val MAX_CHUNK_ATTEMPTS = 4
    }
}

class ChunkedHttpDataSourceFactory(
    private val mediaUrl: String,
    private val requestHeaders: Map<String, String>,
    private val contentLength: Long?,
    private val chunkSize: Long,
) : DataSource.Factory {
    override fun createDataSource(): DataSource =
        ChunkedHttpDataSource(
            mediaUrl = mediaUrl,
            requestHeaders = requestHeaders,
            contentLength = contentLength,
            chunkSize = chunkSize,
        )
}
