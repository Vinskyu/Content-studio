package com.contentstudio.app.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.contentstudio.app.MainActivity

/**
 * Foreground Service tunggal untuk runtime lokal.
 *
 * Notifikasi memakai teks JUJUR & dinamis:
 *  - "Layanan lokal aktif" saat standby
 *  - "Sedang memproses: <Nama Project>" saat agen/render berjalan
 *
 * Tombol aksi HENTIKAN mematikan bridge, proses agen/PTY, dan render ffmpeg
 * secara bersih lalu menutup notifikasi. UI tidak pernah Force Close: bila
 * jendela masih terbuka, MainStudioScreen menampilkan banner "Layanan lokal
 * berhenti" + tombol "Nyalakan Ulang".
 */
class StudioForegroundService : Service() {

    companion object {
        private const val TAG = "StudioForegroundService"
        private const val CHANNEL_ID = "contentstudio_runtime"
        private const val NOTIFICATION_ID = 101

        const val ACTION_STOP = "com.contentstudio.app.action.STOP_RUNTIME"
        const val ACTION_STATUS = "com.contentstudio.app.action.UPDATE_STATUS"
        const val EXTRA_STATUS = "extra_status"

        @Volatile
        var statusText: String = "Layanan lokal aktif"
            private set

        /** Ubah teks notifikasi dari mana pun tanpa pernah melempar exception. */
        fun updateStatus(context: Context?, text: String) {
            val clean = text.trim().ifBlank { "Layanan lokal aktif" }
            statusText = clean
            val ctx = context ?: return
            try {
                val intent = Intent(ctx, StudioForegroundService::class.java).apply {
                    action = ACTION_STATUS
                    putExtra(EXTRA_STATUS, clean)
                }
                ctx.startService(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Gagal memperbarui notifikasi: ${e.message}")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        try {
            createNotificationChannel()
            promoteToForeground()
        } catch (e: Exception) {
            Log.e(TAG, "Gagal memulai foreground service: ${e.message}", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return try {
            when (intent?.action) {
                ACTION_STOP -> {
                    statusText = "Layanan lokal berhenti"
                    LinuxRuntimeManager.stopEverything(applicationContext)
                    try {
                        stopService(Intent(this, RuntimeLifecycleService::class.java))
                    } catch (_: Exception) {}
                    stopForegroundCompat()
                    stopSelf()
                    START_NOT_STICKY
                }
                ACTION_STATUS -> {
                    val text = intent.getStringExtra(EXTRA_STATUS)
                    if (!text.isNullOrBlank()) statusText = text.trim()
                    createNotificationChannel()
                    notifyCurrent()
                    START_STICKY
                }
                else -> {
                    promoteToForeground()
                    START_STICKY
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "onStartCommand gagal: ${e.message}", e)
            START_STICKY
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "StudioForegroundService dihentikan")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Layanan Lokal Content Studio",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Status layanan lokal dan tombol HENTIKAN"
                setShowBadge(false)
                setSound(null, null)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun promoteToForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notifyCurrent() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}
    }

    private fun buildNotification(): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = Intent(this, StudioForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )


        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("Content Studio")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(contentIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "HENTIKAN",
                    stopPending,
                ).build()
            )
            .build()
    }
}
