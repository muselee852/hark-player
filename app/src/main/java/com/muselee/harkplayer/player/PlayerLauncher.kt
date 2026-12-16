package com.muselee.harkplayer.player

import android.content.Context
import android.content.Intent

/** Starts [PlayerActivity]. VOD: a playlist of episodes. Live: one channel whose urls are fallbacks. */
object PlayerLauncher {
    const val EXTRA_TITLES = "titles"
    const val EXTRA_URLS = "urls"
    const val EXTRA_INDEX = "index"
    const val EXTRA_LIVE = "live"
    const val EXTRA_NAME = "name"

    fun playlist(context: Context, name: String, titles: List<String>, urls: List<String>, index: Int) {
        context.startActivity(
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_TITLES, titles.toTypedArray())
                .putExtra(EXTRA_URLS, urls.toTypedArray())
                .putExtra(EXTRA_INDEX, index)
        )
    }

    fun live(context: Context, name: String, urls: List<String>) {
        context.startActivity(
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_TITLES, urls.indices.map { "$name 线路${it + 1}" }.toTypedArray())
                .putExtra(EXTRA_URLS, urls.toTypedArray())
                .putExtra(EXTRA_LIVE, true)
        )
    }
}
