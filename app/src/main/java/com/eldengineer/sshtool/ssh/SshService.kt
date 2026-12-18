package com.eldengineer.sshtool.ssh

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.eldengineer.sshtool.App
import com.eldengineer.sshtool.R
import com.eldengineer.sshtool.ui.TerminalActivity

/**
 * Foreground service that keeps the process (and its SSH sockets) alive while sessions are open.
 * One UI kills background apps aggressively; a foreground service + partial wake lock is what keeps
 * keep-alives flowing with the screen off.
 */
class SshService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT_ALL) {
            App.instance.sessions.closeAll()
            stopSelf()
            return START_NOT_STICKY
        }
        val count = App.instance.sessions.liveCount
        if (count == 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification(count), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sshtool:sessions")
                .apply { setReferenceCounted(false); acquire() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    private fun notification(count: Int): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "SSH sessions", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, TerminalActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SshService::class.java).setAction(ACTION_DISCONNECT_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (count == 1) "1 SSH session open" else "$count SSH sessions open")
            .setContentText("Tap to return to the terminal")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Disconnect all", stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "sessions"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_DISCONNECT_ALL = "disconnect_all"

        /** Starts, refreshes or stops the service to match the number of live sessions. */
        fun update(context: Context) {
            val intent = Intent(context, SshService::class.java)
            if (App.instance.sessions.liveCount > 0) {
                try {
                    context.startForegroundService(intent)
                } catch (e: Exception) {
                    // Not allowed from the background (Android 12+); it will be started next time the app is open.
                    Log.w("SshService", "cannot start foreground service", e)
                }
            } else {
                context.stopService(intent)
            }
        }
    }
}
