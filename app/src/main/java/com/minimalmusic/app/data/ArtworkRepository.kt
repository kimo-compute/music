package com.minimalmusic.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ArtworkRepository(
    private val context: Context,
) {
    private val cache =
        object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ): Int = value.byteCount
        }

    private val localArtworkSemaphore = Semaphore(2)

    fun peek(key: String?): Bitmap? = key?.let { cache.get(it) }

    suspend fun load(
        url: String?,
        localUri: String? = null,
    ): Bitmap? {
        val key =
            when {
                !localUri.isNullOrBlank() -> "local:$localUri"
                !url.isNullOrBlank() -> "net:$url"
                else -> return null
            }
        cache.get(key)?.let { return it }
        val bitmap =
            withContext(Dispatchers.IO) {
                when {
                    !localUri.isNullOrBlank() -> localArtworkSemaphore.withPermit { loadLocal(localUri) }
                    else -> loadNetwork(url.orEmpty())
                }
            } ?: return null
        cache.put(key, bitmap)
        return bitmap
    }

    suspend fun localArtworkBytes(uriString: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val bitmap = loadLocal(uriString) ?: return@withContext null
            val scaled = scaleDown(bitmap, 512)
            ByteArrayOutputStream().use { output ->
                if (scaled.compress(Bitmap.CompressFormat.JPEG, 82, output)) output.toByteArray() else null
            }
        }

    private fun loadNetwork(url: String): Bitmap? {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        var connection: HttpURLConnection? = null
        return try {
            connection =
                (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "image/*")
                    setRequestProperty("Accept-Encoding", "identity")
                }
            val code = connection.responseCode
            if (code !in 200..299) return null
            val length = connection.contentLengthLong
            if (length > MAX_IMAGE_BYTES) return null
            val bytes = connection.inputStream.use { input -> readBounded(input, MAX_IMAGE_BYTES) } ?: return null
            decodeScaled(bytes, 512)
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun loadLocal(uriString: String): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(uriString))
            val bytes = retriever.embeddedPicture ?: return null
            if (bytes.size > MAX_IMAGE_BYTES) return null
            decodeScaled(bytes, 512)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeScaled(
        bytes: ByteArray,
        maxDimension: Int,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun scaleDown(
        bitmap: Bitmap,
        maxDimension: Int,
    ): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxDimension) return bitmap
        val scale = maxDimension.toFloat() / largest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun readBounded(
        input: java.io.InputStream,
        maxBytes: Int,
    ): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > maxBytes) throw IOException("Artwork too large")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    companion object {
        private const val MAX_CACHE_BYTES = 24 * 1024 * 1024
        private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
    }
}
