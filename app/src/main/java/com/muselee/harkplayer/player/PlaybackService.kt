package com.muselee.harkplayer.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.muselee.harkplayer.log.AppLog

/**
 * Keeps the app alive while a video plays with the screen off or another app open (后台播放 = 继续播放).
 * The player itself keeps running in its activity; this service only holds the foreground notification.
 * shortcut: no MediaSession / notification play-pause buttons; add a MediaSessionService when lock-screen controls are wanted.
 */
class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    // Screen off: keep the CPU and Wi-Fi awake so sound and streaming don't stall (both cores run in the activity).
    private var wake: android.os.PowerManager.WakeLock? = null
    private var wifi: android.net.wifi.WifiManager.WifiLock? = null

    private fun holdLocks() {
        if (wake == null) wake = runCatching {
            getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "harkplayer:playback").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        }.getOrNull()
        if (wifi == null) wifi = runCatching {
            @Suppress("DEPRECATION")
            (applicationContext.getSystemService(WIFI_SERVICE) as android.net.wifi.WifiManager)
                .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "harkplayer:playback").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
    }

    override fun onDestroy() {
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        runCatching { wifi?.takeIf { it.isHeld }?.release() }
        wake = null; wifi = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "后台播放", NotificationManager.IMPORTANCE_LOW))
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)
            ?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(intent?.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "正在播放" })
            .setContentText("后台播放中，点这里回到播放器")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        runCatching {
            ServiceCompat.startForeground(this, 7, notification,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        }.onSuccess { holdLocks() }.onFailure { AppLog.w("Play", "后台播放通知启动失败：${it.message}"); stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "playback"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, title: String) {
            runCatching {
                // Plain start while the player is still on screen; the service promotes itself. (startForegroundService
                // would crash the app if the user comes back and stop() runs before startForeground.)
                context.startService(Intent(context, PlaybackService::class.java).putExtra(EXTRA_TITLE, title))
            }.onFailure { AppLog.w("Play", "无法开启后台播放：${it.message}") }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }
}
