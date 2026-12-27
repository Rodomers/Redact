package com.rds.mews.workers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.rds.mews.MainActivity
import com.rds.mews.R
import com.rds.mews.localcore.isNotificationPermissionGranted

const val EXTRA_OPEN_UPDATE_SHEET = "open_update_sheet"
const val EXTRA_OPEN_BROADCAST_ID = "open_broadcast_id"

private const val APP_UPDATE_CHANNEL_ID = "app_update_channel"
private const val APP_UPDATE_NOTIFICATION_ID = 2001

private const val BROADCAST_CHANNEL_ID = "server_broadcast_channel"
private const val BROADCAST_NOTIFICATION_ID_BASE = 3000

fun Context.sendSuccessNotification() {
    val channelId = "update_service_channel"
    val notificationId = 1

    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channel = NotificationChannel(
        channelId,
        getString(R.string.titles_updated_name),
        NotificationManager.IMPORTANCE_DEFAULT
    )
    manager.createNotificationChannel(channel)

    val intent = Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        putExtra("selected_tab", 1)
    }
    val pendingIntent = PendingIntent.getActivity(
        this, 0, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val notification = NotificationCompat.Builder(this, channelId)
        .setSmallIcon(R.drawable.ic_launcher_monochrome)
        .setContentTitle(getString(R.string.titles_updated_title))
        .setContentText(getString(R.string.titles_updated_text))
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setContentIntent(pendingIntent)
        .setAutoCancel(true)
        .build()

    if (isNotificationPermissionGranted(this)) {
        manager.notify(notificationId, notification)
    }
}

fun Context.sendBurstNotification(snippet: String, burstId: Long = System.currentTimeMillis()) {
    val channelId = "burst_notification_channel"
    val notificationId = (burstId % 1000000).toInt()

    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channel = NotificationChannel(
        channelId,
        getString(R.string.burst_notification_name),
        NotificationManager.IMPORTANCE_LOW
    ).apply {
        setSound(null, null)
        enableVibration(false)
    }
    manager.createNotificationChannel(channel)

    val intent = Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        putExtra("selected_tab", 1)
    }
    val pendingIntent = PendingIntent.getActivity(
        this, 0, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val notification = NotificationCompat.Builder(this, channelId)
        .setSmallIcon(R.drawable.ic_launcher_monochrome)
        .setContentTitle(getString(R.string.burst_notification_title))
        .setContentText(snippet)
        .setStyle(
            NotificationCompat.BigTextStyle().bigText(snippet)
        )
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(pendingIntent)
        .setGroup("burst_notification_group")
        .setAutoCancel(true)
        .build()

    if (isNotificationPermissionGranted(this)) {
        manager.notify(notificationId, notification)
    }
}

fun Context.sendAppUpdateNotification(versionName: String): Boolean {
    if (!isNotificationPermissionGranted(this)) return false

    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channel = NotificationChannel(
        APP_UPDATE_CHANNEL_ID,
        getString(R.string.app_update_notification_channel),
        NotificationManager.IMPORTANCE_DEFAULT
    )
    manager.createNotificationChannel(channel)

    val intent = Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_OPEN_UPDATE_SHEET, true)
    }
    val pendingIntent = PendingIntent.getActivity(
        this,
        APP_UPDATE_NOTIFICATION_ID,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val title = getString(R.string.app_update_notification_title, versionName)
    val text = getString(R.string.app_update_notification_text)

    val notification = NotificationCompat.Builder(this, APP_UPDATE_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher_monochrome)
        .setContentTitle(title)
        .setContentText(text)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setContentIntent(pendingIntent)
        .setAutoCancel(true)
        .build()

    manager.notify(APP_UPDATE_NOTIFICATION_ID, notification)
    return true
}

fun Context.sendBroadcastNotification(
    broadcastId: String,
    title: String,
    bodyPreview: String
): Boolean {
    if (!isNotificationPermissionGranted(this)) return false

    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channel = NotificationChannel(
        BROADCAST_CHANNEL_ID,
        getString(R.string.broadcast_notification_channel),
        NotificationManager.IMPORTANCE_LOW
    ).apply {
        setSound(null, null)
        enableVibration(false)
    }
    manager.createNotificationChannel(channel)

    val notificationId = BROADCAST_NOTIFICATION_ID_BASE + (broadcastId.hashCode() and 0x7FFF)
    val intent = Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_OPEN_BROADCAST_ID, broadcastId)
    }
    val pendingIntent = PendingIntent.getActivity(
        this,
        notificationId,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val builder = NotificationCompat.Builder(this, BROADCAST_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher_monochrome)
        .setContentTitle(title)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(pendingIntent)
        .setGroup("server_broadcast_group")
        .setAutoCancel(true)

    if (bodyPreview.isNotBlank()) {
        builder
            .setContentText(bodyPreview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyPreview))
    }

    manager.notify(notificationId, builder.build())
    return true
}
