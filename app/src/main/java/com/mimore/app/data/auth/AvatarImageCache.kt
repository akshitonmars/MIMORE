package com.mimore.app.data.auth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Memory + disk image cache dedicated to user avatars.
 * Uses a standalone OkHttpClient WITHOUT auth interceptors so Mimore Bearer tokens
 * are never sent to external image hosts, and exposes [clearAll] for atomic sign-out teardown.
 */
@Singleton
class AvatarImageCache @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val memoryCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(MAX_MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val diskDir: File by lazy {
        File(context.cacheDir, "avatars").apply { mkdirs() }
    }

    // Separate plain client with tight timeouts; never carries Mimore Bearer auth.
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    suspend fun loadBitmap(
        uid: String?,
        rawUrl: String?,
        targetPx: Int = 256,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val url = AvatarUtils.normalizePhotoUrl(rawUrl) ?: return@withContext null
        val cacheKey = "${uid.orEmpty()}|$url"

        memoryCache.get(cacheKey)?.let { if (!it.isRecycled) return@withContext it }

        val decoded = when {
            url.startsWith("content://", ignoreCase = true) || url.startsWith("file://", ignoreCase = true) -> {
                decodeFromContentUri(url, targetPx)
            }
            else -> {
                loadFromDisk(cacheKey, targetPx) ?: fetchRemoteAndCache(cacheKey, url, targetPx)
            }
        }
        if (decoded != null) {
            memoryCache.put(cacheKey, decoded)
        }
        decoded
    }

    fun clearAll() {
        memoryCache.evictAll()
        runCatching {
            val dir = File(context.cacheDir, "avatars")
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private fun decodeFromContentUri(uriString: String, targetPx: Int): Bitmap? {
        return runCatching {
            val uri = Uri.parse(uriString)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetPx)
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    private fun loadFromDisk(cacheKey: String, targetPx: Int): Bitmap? {
        val file = cacheFileFor(cacheKey)
        if (!file.exists() || file.length() <= 0L) return null
        if (System.currentTimeMillis() - file.lastModified() > DISK_MAX_AGE_MS) {
            file.delete()
            return null
        }
        return runCatching {
            val bytes = file.readBytes()
            decodeBytesSampled(bytes, targetPx)
        }.getOrNull()
    }

    private fun fetchRemoteAndCache(cacheKey: String, url: String, targetPx: Int): Bitmap? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "image/*")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.isNotEmpty() && !contentType.startsWith("image/")) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return@use null
                val bitmap = decodeBytesSampled(bytes, targetPx) ?: return@use null
                runCatching { cacheFileFor(cacheKey).writeBytes(bytes) }
                bitmap
            }
        }.getOrNull()
    }

    private fun decodeBytesSampled(bytes: ByteArray, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetPx)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun calculateInSampleSize(width: Int, height: Int, targetPx: Int): Int {
        var inSampleSize = 1
        val maxDim = maxOf(width, height)
        val req = targetPx.coerceAtLeast(64)
        while ((maxDim / inSampleSize) > req * 2) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    private fun cacheFileFor(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
        return File(diskDir, "$hash.img")
    }

    companion object {
        private const val MAX_MEMORY_BYTES = 8 * 1024 * 1024 // 8 MB
        private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024 // 4 MB
        private const val DISK_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    }
}
