package com.muselee.harkplayer.player

import android.content.Intent
import com.muselee.harkplayer.AppScope
import com.muselee.harkplayer.download.TempFiles
import kotlinx.coroutines.launch

/** Player closed: stops read-ahead and deletes the drive files (PikPak / Quark) saved only to play this video. */
internal fun cleanupTemp(intent: Intent?) {
    intent?.getStringArrayExtra(PlayerLauncher.EXTRA_URLS)?.toList()?.let { ParallelProxy.releaseIfRunning(it) }
    val ids = intent?.getStringArrayExtra(PlayerLauncher.EXTRA_TEMP_IDS)?.toList().orEmpty()
    if (ids.isNotEmpty()) AppScope.launch { TempFiles.delete(ids) }
}

/** A player loaded a new episode in place: clean up what the replaced one used, unless it is the same video again. */
internal fun cleanupReplaced(old: Intent, new: Intent) {
    val oldUrls = old.getStringArrayExtra(PlayerLauncher.EXTRA_URLS)?.toList()
    if (oldUrls != null && oldUrls == new.getStringArrayExtra(PlayerLauncher.EXTRA_URLS)?.toList()) return
    cleanupTemp(old)
}
