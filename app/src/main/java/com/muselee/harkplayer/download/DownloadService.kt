package com.muselee.harkplayer.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.muselee.harkplayer.MainActivity
import com.muselee.harkplayer.data.QuarkShare
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Keeps downloads running in the background with a progress notification. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(this, ID, build("准备下载…", 0, true),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (running?.isActive != true) {
            wake = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hark:dl").apply { acquire(6 * 3600_000L) }
            @Suppress("DEPRECATION")
            wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "hark:dl").apply { acquire() }
            running = scope.launch {
                val ticker = launch { while (isActive) { notifyProgress(); delay(1000) } }
                DownloadCenter.runQueue()
                ticker.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun notifyProgress() {
        val t = DownloadCenter.tasks.value.firstOrNull { it.status == DlStatus.RUNNING || it.status == DlStatus.REMUXING } ?: return
        val left = DownloadCenter.tasks.value.count { it.status == DlStatus.QUEUED }
        val text = buildString {
            append(t.message ?: "${QuarkShare.formatSize(t.done)} / ${if (t.size > 0) QuarkShare.formatSize(t.size) else "?"}")
            if (t.speed > 0) append("  ${QuarkShare.formatSize(t.speed)}/s")
            if (left > 0) append("  还有 $left 个")
        }
        getSystemService(NotificationManager::class.java).notify(ID, build(t.name + "\n" + text, (t.progress * 100).toInt(), false))
    }

    private fun build(text: String, progress: Int, indeterminate: Boolean): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "下载", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra("tab", "download"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(text.substringBefore('\n')).setContentText(text.substringAfter('\n', ""))
            .setProgress(100, progress, indeterminate).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { wake?.release() }; runCatching { wifi?.release() }
        super.onDestroy()
    }

    companion object {
        private const val ID = 7001
        private const val CHANNEL = "downloads"
        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
    }
}
