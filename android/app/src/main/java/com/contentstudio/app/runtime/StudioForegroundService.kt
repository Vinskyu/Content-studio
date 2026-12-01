package com.contentstudio.app.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.contentstudio.app.MainActivity

class StudioForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "contentstudio_runtime"
        private const val NOTIFICATION_ID = 101
        private const val DRAIN_INTERVAL_MS = 15_000L

        fun updateProgressNotification(
            context: android.content.Context,
            title: String,
            text: String,
            progressPct: Int = -1,
        ) {
            try {
                val manager = context.getSystemService(NotificationManager::class.java) ?: return
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    0,
                    launchIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Notification.Builder(context, CHANNEL_ID)
                } else {
                    @Suppress("DEPRECATION")
                    Notification.Builder(context)
                }
                builder.setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setOngoing(true)
                    .setContentIntent(pendingIntent)
                if (progressPct in 0..100) {
                    builder.setProgress(100, progressPct, false)
                }
                manager.notify(NOTIFICATION_ID, builder.build())
            } catch (_: Exception) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private val queueHandler = android.os.Handler(android.os.Looper.getMainLooper())

    // Antrean tunda dilanjutkan otomatis selama aplikasi berjalan di background.
    private val queueDrainTask = object : Runnable {
        override fun run() {
            Thread {
                try {
                    StudioProjectsRepository.drainQueue()
                } catch (_: Exception) {
                }
            }.start()
            queueHandler.postDelayed(this, DRAIN_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        queueHandler.removeCallbacks(queueDrainTask)
        queueHandler.postDelayed(queueDrainTask, DRAIN_INTERVAL_MS)
        return START_STICKY
    }

    override fun onDestroy() {
        queueHandler.removeCallbacks(queueDrainTask)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ContentStudio Linux Runtime",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Menjaga lingkungan Linux dan Gemini CLI tetap aktif di background"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("ContentStudio Runtime Aktif")
            .setContentText("Server lokal Gemini CLI berjalan di background")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }
}
