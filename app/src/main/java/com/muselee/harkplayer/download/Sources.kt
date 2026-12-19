package com.muselee.harkplayer.download

import com.muselee.harkplayer.data.PikLink
import com.muselee.harkplayer.data.PikPak
import com.muselee.harkplayer.data.QuarkAccount
import com.muselee.harkplayer.data.QuarkApi
import com.muselee.harkplayer.data.QuarkApiException
import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.data.QuarkFile
import com.muselee.harkplayer.data.QuarkLink
import com.muselee.harkplayer.data.QuarkShare
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/** Where a cached/downloaded video comes from; Quark links are resolved again when the direct link expires. */
@Serializable
sealed interface MediaSource {
    /** Stable cache key for this media. */
    val key: String
}

@Serializable @SerialName("http")
data class HttpSource(val url: String, val headers: Map<String, String> = emptyMap()) : MediaSource {
    override val key: String get() = "h_" + Sources.sha1(url).take(20)
}

@Serializable @SerialName("hls")
data class HlsSource(val url: String, val headers: Map<String, String> = emptyMap()) : MediaSource {
    override val key: String get() = "m_" + Sources.sha1(url).take(20)
}

@Serializable @SerialName("quark")
data class QuarkSource(val pwdId: String, val passcode: String, val fid: String, val fidToken: String) : MediaSource {
    override val key: String get() = "q_" + fid.filter { it.isLetterOrDigit() }.take(40)
}

@Serializable @SerialName("pikpak")
data class PikPakSource(val shareId: String, val passCode: String, val fileId: String) : MediaSource {
    override val key: String get() = "p_" + fileId.filter { it.isLetterOrDigit() }.take(40)
}

/** A file in the user's own PikPak drive (magnet cloud downloads). */
@Serializable @SerialName("pikpak_own")
data class PikPakOwnSource(val fileId: String) : MediaSource {
    override val key: String get() = "o_" + fileId.filter { it.isLetterOrDigit() }.take(40)
}

/** A file in the user's own Quark drive. */
@Serializable @SerialName("quark_own")
data class QuarkOwnSource(val fid: String) : MediaSource {
    override val key: String get() = "k_" + fid.filter { it.isLetterOrDigit() }.take(40)
}

/**
 * [tempId]: drive file to delete for good once the data has been read (see [TempFiles]).
 * [hls]: the url is a transcoded m3u8 (only when no original link could be had). [tuning]: connections/chunks.
 */
data class Resolved(val url: String, val headers: Map<String, String>, val tempId: String? = null,
                    val hls: Boolean = false, val tuning: Tuning = Tuning.DEFAULT)

object Sources {
    fun isHls(url: String) = url.substringBefore('?').lowercase().endsWith(".m3u8") || url.contains(".m3u8?")

    fun quark(session: QuarkShare.Session, f: QuarkFile) =
        QuarkSource(session.link.pwdId, session.link.passcode, f.fid, f.fidToken)

    suspend fun resolve(source: MediaSource): Resolved = when (source) {
        is HttpSource -> Resolved(source.url, source.headers)
        is HlsSource -> Resolved(source.url, source.headers)
        is QuarkSource -> quarkShare(source)
        is PikPakSource -> {
            val s = PikPak.openShare(PikLink(source.shareId, "", source.passCode))
            val p = PikPak.play(source.shareId, s.passCodeToken, source.fileId)
            Resolved(p.url, mapOf("User-Agent" to PikPak.UA), p.tempId, tuning = Tuning.PIKPAK)
        }
        is PikPakOwnSource -> Resolved(PikPak.ownFileUrl(source.fileId), mapOf("User-Agent" to PikPak.UA), tuning = Tuning.PIKPAK)
        is QuarkOwnSource -> quarkOriginal(source.fid, null)
    }

    /**
     * Quark share, even when logged in: ① guest rich_text/preview original link (proxy, adaptive connections,
     * read-ahead) ② logged-in 转存 + /file/download ③ guest transcoded stream.
     */
    private suspend fun quarkShare(s: QuarkSource): Resolved {
        val guest = mapOf("User-Agent" to QuarkShare.USER_AGENT, "Referer" to QuarkShare.REFERER)
        val file = QuarkFile(s.fid, s.fidToken, "", 0, false)
        var session: QuarkShare.Session? = null
        suspend fun session() = session ?: QuarkShare.open(QuarkLink(s.pwdId, s.passcode)).also { session = it }
        return firstOk(listOf<suspend () -> Resolved?>(
            { Resolved(QuarkShare.originalUrl(session(), file), guest, tuning = QuarkAccount.tuning()) },
            { if (QuarkAccount.loggedIn) quarkLoggedIn(s) else null },
            { QuarkShare.transcodedUrl(session(), file).let { Resolved(it, guest, hls = isHls(it)) } },
        )) { i, e -> AppLog.w("Quark", "第 ${i + 1} 种取链方式失败：${e.message}") }
    }

    /** Runs [steps] in order and returns the first result; a null step is skipped. Throws the first error if none works. */
    internal suspend fun <T> firstOk(steps: List<suspend () -> T?>, onFail: (Int, Throwable) -> Unit = { _, _ -> }): T {
        var first: Throwable? = null
        steps.forEachIndexed { i, step ->
            try { step()?.let { return it } } catch (e: Exception) {
                if (e is kotlin.coroutines.cancellation.CancellationException) throw e
                onFail(i, e)
                if (first == null) first = e
            }
        }
        throw first ?: IllegalStateException("没有可用的取链方式")
    }

    /** Logged in: 转存 to the temp folder, then the original-file link. */
    private suspend fun quarkLoggedIn(s: QuarkSource): Resolved {
        val fid = QuarkAccount.saveShareTemp(s.pwdId, s.passcode, s.fid, s.fidToken)
        return try { quarkOriginal(fid, TempFiles.quarkId(fid)) } catch (e: Throwable) {
            TempFiles.delete(listOf(TempFiles.quarkId(fid)))
            throw e
        }
    }

    /** Original file with adaptive multi-connection tuning; transcoded HLS only when Quark refuses the original. */
    private suspend fun quarkOriginal(fid: String, tempId: String?): Resolved = try {
        Resolved(QuarkAccount.downloadUrl(fid), QuarkAccount.linkHeaders(), tempId, tuning = QuarkAccount.tuning())
    } catch (e: QuarkApiException) {
        if (e.code != QuarkApi.TOO_LARGE) throw e
        AppLog.w("Quark", "这个文件拿不到原画（23018 非会员大小限制），改用转码流")
        Resolved(QuarkAccount.transcodeUrl(fid), QuarkAccount.linkHeaders(), tempId, hls = true)
    }

    fun sha1(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
