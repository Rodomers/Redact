package com.rds.mews.core.media

import android.content.Context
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
                val cacheDirs = listOf(
                    File(appContext.cacheDir, "video_thumbs_cache")
                )

                for (dir in cacheDirs) {
                    if (dir.exists() && dir.isDirectory) {
                        dir.listFiles()?.forEach { file ->
                            if (file.isFile && (now - file.lastModified() > TWELVE_HOURS_MS)) {
                                runCatching { file.delete() }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }
}
