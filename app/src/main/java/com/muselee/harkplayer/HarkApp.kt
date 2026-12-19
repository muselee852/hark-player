package com.muselee.harkplayer

import android.app.Application
import com.muselee.harkplayer.data.PikPak
import com.muselee.harkplayer.data.QuarkAccount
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
        com.muselee.harkplayer.ui.CoverImages.install(this)
        BlockCache.init(getExternalFilesDir(null) ?: filesDir)
        DownloadCenter.init(this)
        PikPak.init(this)
        QuarkAccount.init(this)
        com.muselee.harkplayer.plugin.Plugins.init(filesDir)
        com.muselee.harkplayer.spider.Spiders.init(this)
        // Files restored/saved into the PikPak or Quark drive only to get a link are removed for good.
        AppScope.launch { PikPak.deleteTemp() }
        AppScope.launch { QuarkAccount.refresh(); QuarkAccount.deleteTemp() }
    }
}
