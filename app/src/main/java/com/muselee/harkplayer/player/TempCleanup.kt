package com.muselee.harkplayer.player

import android.content.Intent
import com.muselee.harkplayer.AppScope
import com.muselee.harkplayer.data.PikPak
import kotlinx.coroutines.launch

/** Deletes the PikPak drive files that were restored only to play this video. */
internal fun cleanupTemp(intent: Intent?) {
    val ids = intent?.getStringArrayExtra(PlayerLauncher.EXTRA_TEMP_IDS)?.toList().orEmpty()
    if (ids.isNotEmpty()) AppScope.launch { PikPak.deleteTemp(ids) }
}
