package com.rds.mews.core.media

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object DHashBlacklistManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val blacklistedHashes = ConcurrentHashMap.newKeySet<Long>()
    private val fileLock = Any()
    @Volatile
    private var isInitialized = false

    fun init(context: Context) {
        if (isInitialized) return
        synchronized(this) {
            if (isInitialized) return
            val file = getStorageFile(context)
            if (file.exists()) {
                try {
                    val jsonText = file.readText()
                    if (jsonText.isNotBlank()) {
                        val array = JSONArray(jsonText)
                        for (i in 0 until array.length()) {
                            blacklistedHashes.add(array.getLong(i))
                        }
                    }
                } catch (_: Exception) {
                }
            }
            isInitialized = true
        }
    }

    private fun getStorageFile(context: Context): File {
        return File(context.applicationContext.filesDir, "image_blacklist.json")
    }

    fun isBlacklisted(hash: Long, threshold: Int = 2): Boolean {
        if (blacklistedHashes.contains(hash)) return true
        for (blacklisted in blacklistedHashes) {
            if (PerceptualHashUtils.isVisuallySimilar(hash, blacklisted, threshold)) {
                return true
            }
        }
        return false
    }

    fun addToBlacklist(context: Context, hash: Long) {
        if (blacklistedHashes.add(hash)) {
            persist(context)
        }
    }

    private fun persist(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            try {
                val array = JSONArray()
                blacklistedHashes.forEach { array.put(it) }
                val file = getStorageFile(appContext)
                synchronized(fileLock) {
                    file.writeText(array.toString())
                }
            } catch (_: Exception) {
            }
        }
    }
}
