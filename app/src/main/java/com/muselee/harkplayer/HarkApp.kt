package com.muselee.harkplayer

import android.app.Application
import com.muselee.harkplayer.data.PikPak
import com.muselee.harkplayer.download.BlockCache
import com.muselee.harkplayer.download.DownloadCenter
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Process-wide work that must outlive a screen (cleanup after playback, etc.). */
val AppScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

class HarkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        BlockCache.init(getExternalFilesDir(null) ?: filesDir)
        DownloadCenter.init(this)
        PikPak.init(this)
        // Files restored into the PikPak drive only to get a link are removed for good.
        AppScope.launch { PikPak.deleteTemp() }
    }
}
