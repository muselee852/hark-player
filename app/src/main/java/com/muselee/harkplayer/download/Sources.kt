package com.muselee.harkplayer.download

import com.muselee.harkplayer.data.PikLink
import com.muselee.harkplayer.data.PikPak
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

/** [tempId]: PikPak drive file to delete for good once the data has been read. */
data class Resolved(val url: String, val headers: Map<String, String>, val tempId: String? = null)

object Sources {
    fun isHls(url: String) = url.substringBefore('?').lowercase().endsWith(".m3u8") || url.contains(".m3u8?")

    fun quark(session: QuarkShare.Session, f: QuarkFile) =
        QuarkSource(session.link.pwdId, session.link.passcode, f.fid, f.fidToken)

    suspend fun resolve(source: MediaSource): Resolved = when (source) {
        is HttpSource -> Resolved(source.url, source.headers)
        is HlsSource -> Resolved(source.url, source.headers)
        is QuarkSource -> {
            val session = QuarkShare.open(QuarkLink(source.pwdId, source.passcode))
            val url = QuarkShare.playUrl(session, QuarkFile(source.fid, source.fidToken, "", 0, false))
            Resolved(url, mapOf("User-Agent" to QuarkShare.USER_AGENT, "Referer" to QuarkShare.REFERER))
        }
        is PikPakSource -> {
            val s = PikPak.openShare(PikLink(source.shareId, "", source.passCode))
            val p = PikPak.play(source.shareId, s.passCodeToken, source.fileId)
            Resolved(p.url, mapOf("User-Agent" to PikPak.UA), p.tempId)
        }
        is PikPakOwnSource -> Resolved(PikPak.ownFileUrl(source.fileId), mapOf("User-Agent" to PikPak.UA))
    }

    fun sha1(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
