package com.aaqib.baton

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class BatonForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.aaqib.baton.FGS_START"
        const val ACTION_STOP = "com.aaqib.baton.FGS_STOP"
        const val ACTION_REQUEST_STOP_AUTO = "com.aaqib.baton.REQUEST_STOP_AUTO"

        fun start(context: Context) {
            val i = Intent(context, BatonForegroundService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }

        fun stop(context: Context) {
            val i = Intent(context, BatonForegroundService::class.java).apply { action = ACTION_STOP }
            try {
                context.stopService(i)
            } catch (_: Exception) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REQUEST_STOP_AUTO -> {
                RelayStore.onNotificationStopRequested?.invoke()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                BatonNotifier.ensureChannels(this)
                val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

                val openPi = PendingIntent.getActivity(
                    this,
                    10,
                    Intent(this, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    },
                    piFlags
                )
                val stopPi = PendingIntent.getService(
                    this,
                    11,
                    Intent(this, BatonForegroundService::class.java).apply { action = ACTION_REQUEST_STOP_AUTO },
                    piFlags
                )

                val notif = NotificationCompat.Builder(this, BatonNotifier.CHANNEL_FG)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle("Baton AUTO running")
                    .setContentText("Turn ${RelayStore.turnCounter}/${RelayStore.maxTurns} • Tap STOP to pause")
                    .setOngoing(true)
                    .setContentIntent(openPi)
                    .addAction(android.R.drawable.ic_media_pause, "STOP", stopPi)
                    .build()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        BatonNotifier.FG_NOTIF_ID,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } else {
                    startForeground(BatonNotifier.FG_NOTIF_ID, notif)
                }
                return START_NOT_STICKY
            }
        }
    }
}
