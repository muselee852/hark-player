package com.muselee.harkplayer.download

import com.muselee.harkplayer.log.AppLog

/** Lossless (stream copy) remux to MKV with the bundled static FFmpeg. */
class Remuxer {
    fun interface Progress { fun onProgress(posUs: Long, durationUs: Long) }

    private val handle = nativeCreate()

    /** Returns null on success, otherwise the error message. */
    fun remux(input: String, output: String, progress: Progress): String? {
        if (!available) return "FFmpeg 未加载：$loadError"
        return runCatching { nativeRemux(handle, input, null, output, progress) }.getOrElse { it.message ?: "remux error" }
    }

    fun cancel() = nativeCancel(handle)
    fun release() = nativeFree(handle)

    companion object {
        private var loadError: String? = null
        val available: Boolean = runCatching { System.loadLibrary("harkremux") }
            .onFailure { loadError = it.message; AppLog.e("Remux", "加载 FFmpeg 失败", it) }.isSuccess

        @JvmStatic private external fun nativeCreate(): Long
        @JvmStatic private external fun nativeCancel(h: Long)
        @JvmStatic private external fun nativeFree(h: Long)
        @JvmStatic private external fun nativeRemux(h: Long, input: String, headers: String?, output: String, progress: Progress): String?
    }
}
