package com.rufusmobile.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.rufusmobile.app.MainActivity
import com.rufusmobile.app.R
import com.rufusmobile.app.domain.model.WriteProgressState

class WriteForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                WriteJobHolder.cancel()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                ensureChannel()
                startForeground(NOTIF_ID, buildNotification(WriteJobHolder.state.value))
            }
            ACTION_UPDATE -> {
                ensureChannel()
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIF_ID, buildNotification(WriteJobHolder.state.value))
                if (!WriteJobHolder.isRunning()) {
                    // Keep final notification visible briefly, then stop foreground.
                    stopForeground(STOP_FOREGROUND_DETACH)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_desc)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(state: WriteProgressState): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )
        val cancelIntent = PendingIntent.getService(
            this, 1, Intent(this, WriteForegroundService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(WriteJobHolder.isRunning())

        when (state) {
            is WriteProgressState.Preparing -> {
                builder.setContentTitle(getString(R.string.notif_writing))
                    .setContentText(state.message)
                    .setProgress(0, 0, true)
                    .addAction(0, getString(R.string.cancel_button), cancelIntent)
            }
            is WriteProgressState.Writing -> {
                builder.setContentTitle(getString(R.string.notif_writing))
                    .setContentText("${state.percent}% • ${formatBytes(state.bytesWritten)} / ${formatBytes(state.totalBytes)}")
                    .setProgress(100, state.percent, false)
                    .addAction(0, getString(R.string.cancel_button), cancelIntent)
            }
            is WriteProgressState.Verifying -> {
                builder.setContentTitle(getString(R.string.notif_verifying))
                    .setContentText("${state.percent}%")
                    .setProgress(100, state.percent, false)
                    .addAction(0, getString(R.string.cancel_button), cancelIntent)
            }
            is WriteProgressState.Finished -> {
                builder.setContentTitle(if (state.success) getString(R.string.notif_done) else getString(R.string.notif_error))
                    .setContentText(state.message)
                    .setProgress(0, 0, false)
                    .setOngoing(false)
            }
            is WriteProgressState.Error -> {
                builder.setContentTitle(getString(R.string.notif_error))
                    .setContentText(state.message)
                    .setProgress(0, 0, false)
                    .setOngoing(false)
            }
            is WriteProgressState.Cancelled -> {
                builder.setContentTitle(getString(R.string.notif_error))
                    .setContentText("Operação cancelada.")
                    .setProgress(0, 0, false)
                    .setOngoing(false)
            }
            is WriteProgressState.Idle -> {
                builder.setContentTitle(getString(R.string.app_name))
                    .setContentText(getString(R.string.app_tagline))
                    .setProgress(0, 0, false)
                    .setOngoing(false)
            }
        }
        return builder.build()
    }

    private fun formatBytes(bytes: Long): String {
        val mb = 1024.0 * 1024
        val gb = mb * 1024
        return when {
            bytes >= gb -> String.format(java.util.Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(java.util.Locale.US, "%.1f MB", bytes / mb)
            else -> "$bytes B"
        }
    }

    companion object {
        const val CHANNEL_ID = "usb_write"
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.rufusmobile.app.action.START_WRITE_SERVICE"
        const val ACTION_UPDATE = "com.rufusmobile.app.action.UPDATE_WRITE_SERVICE"
        const val ACTION_CANCEL = "com.rufusmobile.app.action.CANCEL_WRITE"

        fun start(context: Context) {
            val intent = Intent(context, WriteForegroundService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun update(context: Context) {
            val intent = Intent(context, WriteForegroundService::class.java).setAction(ACTION_UPDATE)
            context.startService(intent)
        }
    }
}
