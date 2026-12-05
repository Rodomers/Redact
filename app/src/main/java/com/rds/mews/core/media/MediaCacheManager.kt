package com.rds.mews.core.media

import android.content.Context
import com.rds.mews.localcore.CacheSizeOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

object MediaCacheManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val TWELVE_HOURS_MS = 12L * 60L * 60L * 1000L
    @Volatile
    private var cleanedUpOnStartup = false
    @Volatile
    private var maxThumbCacheBytes: Long = CacheSizeOption.MB_50.bytes

    fun updateMaxThumbCacheBytes(context: Context, maxBytes: Long) {
        maxThumbCacheBytes = maxBytes
        val appContext = context.applicationContext
        scope.launch {
            trimThumbnailsDir(appContext, maxBytes)
        }
    }

    fun enforceThumbnailsCacheLimit(context: Context) {
        val appContext = context.applicationContext
        val limit = maxThumbCacheBytes
        scope.launch {
            trimThumbnailsDir(appContext, limit)
        }
    }

    fun performStartupCleanup(context: Context) {
        if (cleanedUpOnStartup) return
        synchronized(this) {
            if (cleanedUpOnStartup) return
            cleanedUpOnStartup = true
        }

        val appContext = context.applicationContext
        scope.launch {
            try {
                val now = System.currentTimeMillis()
                val thumbDir = File(appContext.cacheDir, "video_thumbs_cache")
                if (thumbDir.exists() && thumbDir.isDirectory) {
                    thumbDir.listFiles()?.forEach { file ->
                        if (file.isFile && (now - file.lastModified() > TWELVE_HOURS_MS)) {
                            runCatching { file.delete() }
                        }
                    }
                }
                trimThumbnailsDir(appContext, maxThumbCacheBytes)
            } catch (_: Exception) {
            }
        }
    }

    private fun trimThumbnailsDir(appContext: Context, maxBytes: Long) {
        try {
            val dir = File(appContext.cacheDir, "video_thumbs_cache")
            if (!dir.exists() || !dir.isDirectory) return
            val files = dir.listFiles()?.filter { it.isFile } ?: return
            var totalSize = files.sumOf { it.length() }
            if (totalSize <= maxBytes) return

            val sortedOldestFirst = files.sortedBy { it.lastModified() }
            for (file in sortedOldestFirst) {
                if (totalSize <= maxBytes) break
                val size = file.length()
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    totalSize -= size
                }
            }
        } catch (_: Exception) {
        }
    }
}
