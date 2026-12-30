package com.rds.mews.core.config

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import com.rds.mews.core.SharedHttpClient
import com.rds.mews.core.gateway.GatewayAuthManager
import com.rds.mews.core.text.TextCleaner
import com.rds.mews.repositories.MewsRepository
import com.rds.mews.workers.sendAppUpdateNotification
import com.rds.mews.workers.sendBroadcastNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicInteger
import androidx.core.content.edit

object AppLifecycleTracker : Application.ActivityLifecycleCallbacks {
    private val startedActivities = AtomicInteger(0)
    private var wasChangingConfig = false

    val isInForeground: Boolean
        get() = startedActivities.get() > 0

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) {
        val prev = startedActivities.getAndIncrement()
        val fromConfigChange = wasChangingConfig
        wasChangingConfig = false
        if (prev == 0 && !fromConfigChange) {
            RemoteConfigManager.onAppForegrounded()
        }
    }

    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) {
        val remaining = startedActivities.decrementAndGet().coerceAtLeast(0)
        if (remaining == 0) {
            startedActivities.set(0)
        }
        wasChangingConfig = remaining == 0 && activity.isChangingConfigurations
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) {
        if (activity.isFinishing && !activity.isChangingConfigurations) {
            RemoteConfigManager.resetSessionUpdateDeferral()
        }
    }
}

sealed interface RemoteSheetRequest {
    data class Update(
        val update: RemoteUpdateConfig,
        val isUnsupported: Boolean
    ) : RemoteSheetRequest

    data class Broadcast(
        val broadcast: RemoteBroadcast
    ) : RemoteSheetRequest
}

object RemoteConfigManager {
    private const val TAG = "RemoteConfigManager"
    private const val PREFS_NAME = "mews_remote_config_state"
    private const val KEY_CONFIG_JSON = "config_json"
    private const val KEY_ETAG = "config_etag"
    private const val KEY_LAST_FETCH_MS = "last_fetch_ms"
    private const val KEY_NOTIFICATIONS_JSON = "notifications_json"
    private const val KEY_NOTIFICATIONS_ETAG = "notifications_etag"
    private const val KEY_LAST_NOTIFICATIONS_FETCH_MS = "last_notifications_fetch_ms"
    private const val KEY_LAST_NOTIFIED_UPDATE_VERSION = "last_notified_update_version"
    private const val KEY_NOTIFIED_BROADCAST_IDS = "notified_broadcast_ids"
    private const val KEY_DISMISSED_BROADCAST_IDS = "dismissed_broadcast_ids"

    private const val MIN_FETCH_INTERVAL_MS = 60_000L

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var cachedVersionCode: Long = Long.MAX_VALUE

    @Volatile
    private var updateDismissedThisSession: Boolean = false

    private val fetchMutex = Mutex()
    private val prefsLock = Any()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _config = MutableStateFlow(RemoteConfig.DEFAULT)
    val config: StateFlow<RemoteConfig> = _config.asStateFlow()

    val current: RemoteConfig
        get() = _config.value

    private val _notifications = MutableStateFlow(RemoteNotifications.EMPTY)
    val notifications: StateFlow<RemoteNotifications> = _notifications.asStateFlow()

    val currentNotifications: RemoteNotifications
        get() = _notifications.value

    private val _activeSheet = MutableStateFlow<RemoteSheetRequest?>(null)
    val activeSheet: StateFlow<RemoteSheetRequest?> = _activeSheet.asStateFlow()

    fun init(context: Context) {
        val ctx = context.applicationContext
        if (appContext != null) return
        appContext = ctx
        cachedVersionCode = resolveVersionCode(ctx)

        val prefs = getPrefs(ctx)
        val cachedJson = prefs.getString(KEY_CONFIG_JSON, null)
        if (!cachedJson.isNullOrBlank()) {
            try {
                val parsed = json.decodeFromString<RemoteConfig>(cachedJson).sanitized()
                _config.value = parsed
                TextCleaner.applyConfig(parsed.cleaner)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse cached remote config, using defaults: ${e.message}")
                _config.value = RemoteConfig.DEFAULT
                TextCleaner.applyConfig(RemoteConfig.DEFAULT.cleaner)
            }
        } else {
            TextCleaner.applyConfig(RemoteConfig.DEFAULT.cleaner)
        }

        val cachedNotificationsJson = prefs.getString(KEY_NOTIFICATIONS_JSON, null)
        if (!cachedNotificationsJson.isNullOrBlank()) {
            try {
                _notifications.value = json.decodeFromString<RemoteNotifications>(cachedNotificationsJson).sanitized()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse cached notifications, using empty: ${e.message}")
                _notifications.value = RemoteNotifications.EMPTY
            }
        }

        evaluatePendingSheetIfIdle()
    }

    fun isUpdateAvailable(notifications: RemoteNotifications = currentNotifications): Boolean {
        return notifications.update?.isUpdateAvailable(cachedVersionCode) == true
    }

    fun onAppForegrounded() {
        if (appContext == null) return
        backgroundScope.launch {
            refresh(force = false)
        }
    }

    suspend fun refresh(force: Boolean = false): Boolean {
        val ctx = appContext ?: return false
        return fetchMutex.withLock {
            val prefs = getPrefs(ctx)
            val now = System.currentTimeMillis()
            val shouldFetchConfig = force || (now - prefs.getLong(KEY_LAST_FETCH_MS, 0L)) !in 0L until MIN_FETCH_INTERVAL_MS
            val shouldFetchNotifications = force || (now - prefs.getLong(KEY_LAST_NOTIFICATIONS_FETCH_MS, 0L)) !in 0L until MIN_FETCH_INTERVAL_MS
            if (!shouldFetchConfig && !shouldFetchNotifications) {
                return@withLock false
            }

            val gatewayBase = GatewayAuthManager.normalizeGatewayBaseUrl(MewsRepository.GATEWAY_ADDRESS)
            if (gatewayBase.isBlank()) return@withLock false

            withContext(Dispatchers.IO) {
                SharedHttpClient.createInstance(readTimeoutSeconds = 20L).use { client ->
                    val configOk = shouldFetchConfig && fetchConfigLocked(client, gatewayBase, prefs, now)
                    val notificationsOk = shouldFetchNotifications && fetchNotificationsLocked(ctx, client, gatewayBase, prefs, now)
                    configOk || notificationsOk
                }
            }
        }
    }

    private suspend fun fetchConfigLocked(
        client: SharedHttpClient.JdkClient,
        gatewayBase: String,
        prefs: SharedPreferences,
        now: Long
    ): Boolean {
        val etag = prefs.getString(KEY_ETAG, null)?.trim()
        val headers = buildMap {
            put("Accept", "application/json")
            if (!etag.isNullOrEmpty()) {
                put("If-None-Match", etag)
            }
        }

        return try {
            val response = client.get("$gatewayBase/v1/config", headers = headers)
            when (response.status) {
                304 -> {
                    prefs.edit { putLong(KEY_LAST_FETCH_MS, now) }
                    true
                }
                200 -> {
                    if (response.body.isBlank()) return false
                    val parsed = json.decodeFromString<RemoteConfig>(response.body).sanitized()
                    val newEtag = response.headers.entries
                        .firstOrNull { it.key.equals("ETag", ignoreCase = true) }
                        ?.value
                        ?.trim()

                    val normalizedJson = json.encodeToString(RemoteConfig.serializer(), parsed)
                    prefs.edit {
                        putString(KEY_CONFIG_JSON, normalizedJson)
                        putLong(KEY_LAST_FETCH_MS, now)
                        if (!newEtag.isNullOrEmpty()) {
                            putString(KEY_ETAG, newEtag)
                        } else {
                            remove(KEY_ETAG)
                        }
                    }

                    _config.value = parsed
                    TextCleaner.applyConfig(parsed.cleaner)
                    true
                }
                else -> {
                    Log.d(TAG, "Remote config endpoint returned HTTP ${response.status}; keeping cached/default config")
                    false
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Remote config fetch skipped/failed (${e.javaClass.simpleName}): ${e.message}")
            false
        }
    }

    private suspend fun fetchNotificationsLocked(
        ctx: Context,
        client: SharedHttpClient.JdkClient,
        gatewayBase: String,
        prefs: SharedPreferences,
        now: Long
    ): Boolean {
        val etag = prefs.getString(KEY_NOTIFICATIONS_ETAG, null)?.trim()
        val headers = buildMap {
            put("Accept", "application/json")
            if (!etag.isNullOrEmpty()) {
                put("If-None-Match", etag)
            }
        }

        return try {
            val response = client.get("$gatewayBase/v1/notifications", headers = headers)
            when (response.status) {
                304 -> {
                    prefs.edit { putLong(KEY_LAST_NOTIFICATIONS_FETCH_MS, now) }
                    handleNotificationsAndSheets(ctx, _notifications.value)
                    true
                }
                200 -> {
                    if (response.body.isBlank()) return false
                    val parsed = json.decodeFromString<RemoteNotifications>(response.body).sanitized()
                    val newEtag = response.headers.entries
                        .firstOrNull { it.key.equals("ETag", ignoreCase = true) }
                        ?.value
                        ?.trim()

                    val normalizedJson = json.encodeToString(RemoteNotifications.serializer(), parsed)
                    prefs.edit {
                        putString(KEY_NOTIFICATIONS_JSON, normalizedJson)
                        putLong(KEY_LAST_NOTIFICATIONS_FETCH_MS, now)
                        if (!newEtag.isNullOrEmpty()) {
                            putString(KEY_NOTIFICATIONS_ETAG, newEtag)
                        } else {
                            remove(KEY_NOTIFICATIONS_ETAG)
                        }
                    }

                    _notifications.value = parsed
                    handleNotificationsAndSheets(ctx, parsed)
                    true
                }
                else -> {
                    Log.d(TAG, "Notifications endpoint returned HTTP ${response.status}; keeping cached notifications")
                    false
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Notifications fetch skipped/failed (${e.javaClass.simpleName}): ${e.message}")
            false
        }
    }

    private fun handleNotificationsAndSheets(ctx: Context, notifications: RemoteNotifications) {
        val prefs = getPrefs(ctx)
        val inForeground = AppLifecycleTracker.isInForeground

        val update = notifications.update
        if (update != null && update.isUpdateAvailable(cachedVersionCode)) {
            val lastNotifiedVersion = prefs.getLong(KEY_LAST_NOTIFIED_UPDATE_VERSION, 0L)
            if (!inForeground && update.latestVersionCode > lastNotifiedVersion) {
                val posted = ctx.sendAppUpdateNotification(
                    versionName = update.latestVersionName.ifBlank { update.latestVersionCode.toString() }
                )
                if (posted) {
                    prefs.edit { putLong(KEY_LAST_NOTIFIED_UPDATE_VERSION, update.latestVersionCode) }
                }
            }
        }

        val pendingBroadcastsToNotify = synchronized(prefsLock) {
            val dismissedIds = prefs.getStringSet(KEY_DISMISSED_BROADCAST_IDS, emptySet()).orEmpty()
            val notifiedIds = prefs.getStringSet(KEY_NOTIFIED_BROADCAST_IDS, emptySet()).orEmpty()
            notifications.broadcasts.filter {
                it.isActiveFor(cachedVersionCode) && it.id !in dismissedIds && it.id !in notifiedIds
            }
        }

        if (!inForeground && pendingBroadcastsToNotify.isNotEmpty()) {
            val newlyNotified = mutableListOf<String>()
            for (broadcast in pendingBroadcastsToNotify) {
                val posted = ctx.sendBroadcastNotification(
                    broadcastId = broadcast.id,
                    title = broadcast.title,
                    bodyPreview = stripMarkdownForPreview(broadcast.bodyMd)
                )
                if (posted) {
                    newlyNotified.add(broadcast.id)
                }
            }
            if (newlyNotified.isNotEmpty()) {
                synchronized(prefsLock) {
                    val currentNotified = prefs.getStringSet(KEY_NOTIFIED_BROADCAST_IDS, emptySet()).orEmpty().toMutableSet()
                    currentNotified.addAll(newlyNotified)
                    prefs.edit { putStringSet(KEY_NOTIFIED_BROADCAST_IDS, currentNotified) }
                }
            }
        }

        if (inForeground) {
            evaluatePendingSheetIfIdle()
        }
    }

    fun evaluatePendingSheetIfIdle() {
        if (_activeSheet.value != null) return
        val ctx = appContext ?: return
        val notifications = _notifications.value
        val update = notifications.update

        if (!updateDismissedThisSession && update != null && update.isUpdateAvailable(cachedVersionCode)) {
            _activeSheet.value = RemoteSheetRequest.Update(
                update = update,
                isUnsupported = update.isVersionUnsupported(cachedVersionCode)
            )
            return
        }

        val dismissedIds = synchronized(prefsLock) {
            getPrefs(ctx).getStringSet(KEY_DISMISSED_BROADCAST_IDS, emptySet()).orEmpty().toSet()
        }
        val pendingBroadcast = notifications.broadcasts.firstOrNull {
            it.isActiveFor(cachedVersionCode) && it.id !in dismissedIds
        }
        if (pendingBroadcast != null) {
            _activeSheet.value = RemoteSheetRequest.Broadcast(pendingBroadcast)
        }
    }

    fun openUpdateSheetExplicitly() {
        val update = _notifications.value.update ?: return
        if (update.isUpdateAvailable(cachedVersionCode)) {
            _activeSheet.value = RemoteSheetRequest.Update(
                update = update,
                isUnsupported = update.isVersionUnsupported(cachedVersionCode)
            )
        }
    }

    fun openBroadcastExplicitly(broadcastId: String) {
        if (broadcastId.isBlank()) return
        val broadcast = _notifications.value.broadcasts.firstOrNull { it.id == broadcastId }
        if (broadcast != null) {
            _activeSheet.value = RemoteSheetRequest.Broadcast(broadcast)
        }
    }

    fun resetSessionUpdateDeferral() {
        updateDismissedThisSession = false
    }

    fun deferUpdateForSession() {
        updateDismissedThisSession = true
        if (_activeSheet.value is RemoteSheetRequest.Update) {
            _activeSheet.value = null
            evaluatePendingSheetIfIdle()
        }
    }

    fun dismissBroadcast(broadcastId: String) {
        val ctx = appContext
        if (ctx != null && broadcastId.isNotBlank()) {
            synchronized(prefsLock) {
                val prefs = getPrefs(ctx)
                val dismissed = prefs.getStringSet(KEY_DISMISSED_BROADCAST_IDS, emptySet()).orEmpty().toMutableSet()
                dismissed.add(broadcastId)
                val notified = prefs.getStringSet(KEY_NOTIFIED_BROADCAST_IDS, emptySet()).orEmpty().toMutableSet()
                notified.add(broadcastId)
                prefs.edit {
                    putStringSet(KEY_DISMISSED_BROADCAST_IDS, dismissed)
                    putStringSet(KEY_NOTIFIED_BROADCAST_IDS, notified)
                }
            }
        }
        val currentSheet = _activeSheet.value
        if (currentSheet is RemoteSheetRequest.Broadcast && currentSheet.broadcast.id == broadcastId) {
            _activeSheet.value = null
            evaluatePendingSheetIfIdle()
        }
    }

    private fun getPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun resolveVersionCode(context: Context): Long {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            PackageInfoCompat.getLongVersionCode(info)
        } catch (_: Exception) {
            Long.MAX_VALUE
        }
    }

    private fun stripMarkdownForPreview(md: String): String {
        return md
            .replace(Regex("""\[(.*?)]\(.*?\)"""), "$1")
            .replace(Regex("""[*_`#~>]+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(180)
    }
}
