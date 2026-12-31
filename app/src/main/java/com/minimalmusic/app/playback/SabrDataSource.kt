package com.minimalmusic.app.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.metrolist.innertubex.sabr.SabrAudioStream
import com.metrolist.innertubex.sabr.SabrBootstrap
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.io.IOException

private data class BufferedChunk(
    val start: Long,
    val data: ByteArray,
    val startMs: Long?,
    val durationMs: Long?,
) {
    val endExclusive: Long get() = start + data.size
}

/**
 * Media3 data source backed by InnerTubeX's SABR audio transport.
 *
 * Buffered chunks live only in memory. Seeking drops the active request and asks InnerTubeX
 * for a fresh stream starting shortly before the target position. The buffer is bounded and
 * evicts ranges farthest from the current read position first.
 */
class SabrDataSource(
    private val httpClient: HttpClient,
    private val bootstrap: SabrBootstrap,
    private val mediaSize: Long?,
    private val playbackPositionMs: () -> Long,
) : BaseDataSource(true) {
    private val lock = Object()
    private val chunks = ArrayList<BufferedChunk>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var producerJob: Job? = null
    private var producerGeneration = 0L
    private var producerStartMs = -1L
    private var totalBufferedBytes = 0L
    private var lastMediaEndMs: Long? = null
    private var readPosition = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var failure: Throwable? = null
    private var completed = false
    private var receivedAnything = false
    private var closed = false
    private var opened = false
    private var currentUri: Uri = Uri.EMPTY

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        currentUri = dataSpec.uri
        synchronized(lock) {
            closed = false
            failure = null
            completed = false
            readPosition = dataSpec.position.coerceAtLeast(0L)
            val remaining = mediaSize?.let { (it - readPosition).coerceAtLeast(0L) }
            bytesRemaining =
                when {
                    dataSpec.length != C.LENGTH_UNSET.toLong() -> {
                        remaining?.let { minOf(it, dataSpec.length) } ?: dataSpec.length
                    }

                    remaining != null -> remaining
                    else -> C.LENGTH_UNSET.toLong()
                }
            if (bytesRemaining != 0L) {
                val cached = findChunkLocked(readPosition)
                if (cached == null || producerJob?.isActive != true) {
                    val shouldStart =
                        cached == null ||
                            (producerJob?.isActive != true && !isFullyCachedLocked())
                    if (shouldStart) {
                        startProducerLocked(targetStartTimeLocked(readPosition))
                    }
                }
            }
        }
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
        var copied = 0
        var restarts = 0
        val startedAtNanos = System.nanoTime()
        synchronized(lock) {
            while (true) {
                if (closed) return C.RESULT_END_OF_INPUT
                if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
                if (mediaSize != null && readPosition >= mediaSize) return C.RESULT_END_OF_INPUT
                val chunk = findChunkLocked(readPosition)
                if (chunk != null) {
                    val offsetInChunk = (readPosition - chunk.start).toInt()
                    val available = (chunk.data.size - offsetInChunk).toLong()
                    val remaining = if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining else Long.MAX_VALUE
                    val requested = minOf(length.toLong(), available, remaining).toInt()
                    if (requested <= 0) return C.RESULT_END_OF_INPUT
                    chunk.data.copyInto(buffer, offset, offsetInChunk, offsetInChunk + requested)
                    readPosition += requested
                    if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= requested
                    copied = requested
                    break
                }
                failure?.let { error -> throw IOException("Audio stream failed.", error) }
                if (completed) {
                    if (mediaSize != null && readPosition < mediaSize && restarts < MAX_GAP_RESTARTS) {
                        restarts++
                        startProducerLocked(targetStartTimeLocked(readPosition))
                    } else {
                        return C.RESULT_END_OF_INPUT
                    }
                }
                if (producerJob?.isActive != true) {
                    if (restarts >= MAX_GAP_RESTARTS) {
                        failure = IOException("Audio stream ended before the requested position.")
                        throw IOException("Audio stream ended before the requested position.")
                    }
                    restarts++
                    startProducerLocked(targetStartTimeLocked(readPosition))
                }
                val timeoutMs = if (receivedAnything) READ_TIMEOUT_MS else STARTUP_TIMEOUT_MS
                val elapsedMs = (System.nanoTime() - startedAtNanos) / 1_000_000L
                val remainingMs = timeoutMs - elapsedMs
                if (remainingMs <= 0L) {
                    val error = IOException("Timed out while waiting for audio data.")
                    failure = error
                    throw error
                }
                try {
                    lock.wait(minOf(remainingMs, 1_000L))
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("Audio read was interrupted.", interrupted)
                }
            }
        }
        if (copied > 0) bytesTransferred(copied)
        return if (copied > 0) copied else C.RESULT_END_OF_INPUT
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            producerJob?.cancel()
            producerJob = null
            lock.notifyAll()
        }
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    override fun getUri(): Uri = currentUri

    private fun startProducerLocked(startTimeMs: Long) {
        producerJob?.cancel()
        val generation = ++producerGeneration
        val safeStart = startTimeMs.coerceIn(0L, (bootstrap.durationMs - 1L).coerceAtLeast(0L))
        producerStartMs = safeStart
        completed = false
        failure = null
        producerJob =
            scope.launch {
                try {
                    SabrAudioStream(
                        httpClient = httpClient,
                        bootstrap = bootstrap,
                        initialPlayerTimeMs = safeStart,
                        playbackPositionMs = playbackPositionMs,
                    ).chunks().collect { chunk -> appendChunk(generation, chunk) }
                    synchronized(lock) {
                        if (!closed && generation == producerGeneration) {
                            val end = lastMediaEndMs
                            if (bootstrap.durationMs > 0L && (end == null || end < bootstrap.durationMs - END_TOLERANCE_MS)) {
                                failure = IOException("Audio stream ended before the track finished.")
                            }
                            completed = true
                            lock.notifyAll()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    synchronized(lock) {
                        if (!closed && generation == producerGeneration) {
                            failure = error
                            completed = true
                            lock.notifyAll()
                        }
                    }
                }
            }
    }

    private fun appendChunk(
        generation: Long,
        chunk: com.metrolist.innertubex.sabr.SabrChunk,
    ) {
        if (chunk.data.isEmpty()) return
        val start = chunk.startRange
        val end = start + chunk.data.size
        if (mediaSize != null && end > mediaSize) {
            synchronized(lock) {
                if (!closed && generation == producerGeneration) {
                    failure = IOException("Audio stream exceeded its expected size.")
                    completed = true
                    lock.notifyAll()
                }
            }
            return
        }
        synchronized(lock) {
            if (closed || generation != producerGeneration) return
            addChunkLocked(start, chunk.data, chunk.startMs, chunk.durationMs)
            receivedAnything = true
            val startMs = chunk.startMs
            val durationMs = chunk.durationMs
            if (!chunk.isInitialization && startMs != null && durationMs != null) {
                val chunkEndMs = startMs + durationMs
                lastMediaEndMs = maxOf(lastMediaEndMs ?: 0L, chunkEndMs)
            }
            if (mediaSize != null && isFullyCachedLocked()) completed = true
            evictLocked()
            lock.notifyAll()
        }
    }

    private fun addChunkLocked(
        start: Long,
        data: ByteArray,
        startMs: Long?,
        durationMs: Long?,
    ) {
        var newStart = start
        var newData = data
        var index = 0
        while (index < chunks.size && newData.isNotEmpty()) {
            val existing = chunks[index]
            val existingEnd = existing.endExclusive
            val newEnd = newStart + newData.size
            if (existingEnd <= newStart) {
                index++
                continue
            }
            if (existing.start >= newEnd) break
            if (existing.start <= newStart && existingEnd >= newEnd) {
                newData = ByteArray(0)
                break
            }
            if (existing.start <= newStart) {
                val skip = (existingEnd - newStart).toInt().coerceAtMost(newData.size)
                newStart += skip
                newData = newData.copyOfRange(skip, newData.size)
                index++
            } else {
                val keep = (existing.start - newStart).toInt().coerceIn(0, newData.size)
                newData = newData.copyOfRange(0, keep)
                break
            }
        }
        if (newData.isEmpty()) return
        val buffered = BufferedChunk(newStart, newData, startMs, durationMs)
        val insertAt = chunks.indexOfFirst { it.start > newStart }.let { if (it < 0) chunks.size else it }
        chunks.add(insertAt, buffered)
        totalBufferedBytes += newData.size
    }

    private fun evictLocked() {
        while (totalBufferedBytes > MAX_BUFFERED_BYTES && chunks.size > 1) {
            var victimIndex = -1
            var farthest = -1L
            for (index in chunks.indices) {
                val chunk = chunks[index]
                val distance =
                    when {
                        readPosition < chunk.start -> chunk.start - readPosition
                        readPosition >= chunk.endExclusive -> readPosition - chunk.endExclusive
                        else -> 0L
                    }
                if (distance > farthest) {
                    farthest = distance
                    victimIndex = index
                }
            }
            if (victimIndex < 0 || farthest <= 0L) break
            val removed = chunks.removeAt(victimIndex)
            totalBufferedBytes -= removed.data.size
        }
    }

    private fun findChunkLocked(position: Long): BufferedChunk? {
        var low = 0
        var high = chunks.size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val chunk = chunks[middle]
            when {
                position < chunk.start -> high = middle - 1
                position >= chunk.endExclusive -> low = middle + 1
                else -> return chunk
            }
        }
        return null
    }

    private fun isFullyCachedLocked(): Boolean {
        val size = mediaSize ?: return false
        val first = chunks.firstOrNull() ?: return false
        return first.start == 0L && first.endExclusive >= size
    }

    private fun targetStartTimeLocked(position: Long): Long {
        if (position <= 0L && !receivedAnything) return 0L
        val estimated = estimateTimeLocked(position)
        return (estimated - SEEK_PREROLL_MS).coerceAtLeast(0L)
    }

    private fun estimateTimeLocked(position: Long): Long {
        findChunkLocked(position)?.let { chunk ->
            val startMs = chunk.startMs
            val durationMs = chunk.durationMs
            if (startMs != null && durationMs != null && chunk.data.isNotEmpty()) {
                val offset = (position - chunk.start).coerceIn(0L, chunk.data.size.toLong())
                return startMs + (offset * durationMs / chunk.data.size)
            }
            if (startMs != null) return startMs
        }
        val next = chunks.firstOrNull { it.start > position }
        next?.startMs?.let { return it }
        val previous = chunks.lastOrNull { it.endExclusive <= position }
        previous?.let { chunk ->
            val startMs = chunk.startMs
            val durationMs = chunk.durationMs
            if (startMs != null && durationMs != null) return startMs + durationMs
        }
        return playbackPositionMs().coerceAtLeast(0L)
    }

    companion object {
        private const val MAX_BUFFERED_BYTES = 48L * 1024L * 1024L
        private const val SEEK_PREROLL_MS = 10_000L
        private const val STARTUP_TIMEOUT_MS = 20_000L
        private const val READ_TIMEOUT_MS = 45_000L
        private const val END_TOLERANCE_MS = 2_000L
        private const val MAX_GAP_RESTARTS = 3
    }
}

class SabrDataSourceFactory(
    private val httpClient: HttpClient,
    private val bootstrap: SabrBootstrap,
    private val mediaSize: Long?,
    private val playbackPositionMs: () -> Long,
) : DataSource.Factory {
    override fun createDataSource(): DataSource =
        SabrDataSource(
            httpClient = httpClient,
            bootstrap = bootstrap,
            mediaSize = mediaSize,
            playbackPositionMs = playbackPositionMs,
        )
}
