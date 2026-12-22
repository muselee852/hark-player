package com.muselee.harkplayer.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * A link the server refuses (401/403/404/410) never starts working by asking again: give up at once so the
 * player moves on (other core / error card) instead of 4 retries (~11 s on 电影侠, log 12-22 21:48).
 */
@OptIn(UnstableApi::class)
class NoRetryOnRefusal : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (refused(info.exception)) return C.TIME_UNSET
        return super.getRetryDelayMsFor(info)
    }

    companion object {
        fun refused(e: Throwable?): Boolean =
            (e as? HttpDataSource.InvalidResponseCodeException)?.responseCode in setOf(401, 403, 404, 410)
    }
}
