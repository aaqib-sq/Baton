package com.aaqib.baton

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

object BatonNotifier {
    const val CHANNEL_FG = "baton_fg"
    const val CHANNEL_ALERTS = "baton_alerts_voice_v2"
    const val FG_NOTIF_ID = 1001
    private const val ALERT_NOTIF_ID = 1002

    private fun alertSoundUri(context: Context): Uri {
        return Uri.parse("android.resource://${context.packageName}/${R.raw.baton_stop_alert}")
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val fgChannel = NotificationChannel(
            CHANNEL_FG,
            "Baton Active Relay",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ongoing notification while Baton AUTO relay is running"
            setShowBadge(false)
        }
        nm.createNotificationChannel(fgChannel)

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val alertChannel = NotificationChannel(
            CHANNEL_ALERTS,
            "Baton Voice Alerts & Stops",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Spoken Hindi alert when Baton stops, holds, or needs your attention"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 220, 120, 220)
            setSound(alertSoundUri(context), audioAttrs)
        }
        nm.createNotificationChannel(alertChannel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun alert(context: Context, title: String, body: String) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val openIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPi = PendingIntent.getActivity(context, 1, openIntent, piFlags)

        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSound(alertSoundUri(context))
            .setVibrate(longArrayOf(0, 220, 120, 220))
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .build()

        nm.notify(ALERT_NOTIF_ID, notif)
    }
}
