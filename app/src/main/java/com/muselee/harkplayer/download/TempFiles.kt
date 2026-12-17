package com.muselee.harkplayer.download

import com.muselee.harkplayer.data.PikPak
import com.muselee.harkplayer.data.QuarkAccount

/**
 * Drive files saved only to get a full-speed link, deleted for good after playback/download.
 * Ids starting with [QUARK] belong to the Quark drive, the rest to PikPak.
 */
object TempFiles {
    const val QUARK = "quark:"

    fun quarkId(fid: String) = QUARK + fid

    /** Splits ids into (quark fids, pikpak ids). */
    fun split(ids: Collection<String>): Pair<List<String>, List<String>> {
        val (q, p) = ids.partition { it.startsWith(QUARK) }
        return q.map { it.removePrefix(QUARK) } to p
    }

    suspend fun delete(ids: Collection<String>) {
        val (quark, pikpak) = split(ids)
        if (quark.isNotEmpty()) QuarkAccount.deleteTemp(quark)
        if (pikpak.isNotEmpty()) PikPak.deleteTemp(pikpak)
    }
}
