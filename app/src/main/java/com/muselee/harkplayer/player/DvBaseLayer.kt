package com.muselee.harkplayer.player

import android.content.Context
import android.media.MediaCodecInfo.CodecProfileLevel
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.CodecSpecificDataUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * Dolby Vision profile 7 (UHD Blu-ray remuxes) on phones without a matching Dolby Vision decoder: play its
 * HDR10 base layer on the normal hardware HEVC decoder instead of handing the film to mpv's software decoder
 * (12-19 log: 功夫 4K went to mpv 软解 and stuttered).
 * Same rule as Media3 1.12 (androidx/media#3486, commit 23f3065), which is not released yet; 1.9.4 already does
 * this for profiles 4 and 8. Profile 5, and profile 7 in full range (IPTPQc2), have no HDR10 base layer: unchanged.
 */
@OptIn(UnstableApi::class)
object DvBaseLayer {
    /** Pure rule, for tests: [profile] is the Dolby Vision profile constant, null when unknown. */
    fun hevcFallbackAllowed(profile: Int?, colorRange: Int, colorTransfer: Int): Boolean {
        if (profile != CodecProfileLevel.DolbyVisionProfileDvheDtb) return false
        val iptPqC2 = colorRange == C.COLOR_RANGE_FULL &&
            (colorTransfer == C.COLOR_TRANSFER_ST2084 || colorTransfer == Format.NO_VALUE)
        return !iptPqC2
    }

    fun hevcFallbackAllowed(format: Format): Boolean {
        if (format.sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION) return false
        val profile = CodecSpecificDataUtil.getCodecProfileAndLevel(format)?.first
        val info = format.colorInfo
        return hevcFallbackAllowed(profile, info?.colorRange ?: Format.NO_VALUE, info?.colorTransfer ?: Format.NO_VALUE)
    }

    /** For such a format, a request for Dolby Vision decoders also gets the HEVC decoders (after any Dolby Vision ones). */
    fun selectorFor(base: MediaCodecSelector, format: Format): MediaCodecSelector =
        if (!hevcFallbackAllowed(format)) base
        else MediaCodecSelector { mime, secure, tunneling ->
            val list = base.getDecoderInfos(mime, secure, tunneling)
            if (mime != MimeTypes.VIDEO_DOLBY_VISION) list
            else list + base.getDecoderInfos(MimeTypes.VIDEO_H265, secure, tunneling)
        }

    class VideoRenderer(builder: MediaCodecVideoRenderer.Builder) : MediaCodecVideoRenderer(builder) {
        override fun supportsFormat(mediaCodecSelector: MediaCodecSelector, format: Format): Int =
            super.supportsFormat(selectorFor(mediaCodecSelector, format), format)

        override fun getDecoderInfos(mediaCodecSelector: MediaCodecSelector, format: Format,
                                     requiresSecureDecoder: Boolean): List<MediaCodecInfo> =
            super.getDecoderInfos(selectorFor(mediaCodecSelector, format), format, requiresSecureDecoder)
    }

    /** DefaultRenderersFactory with [VideoRenderer] in place of its MediaCodec video renderer (extensions unchanged). */
    class RenderersFactory(context: Context) : DefaultRenderersFactory(context) {
        override fun buildVideoRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
                                         enableDecoderFallback: Boolean, eventHandler: Handler,
                                         eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long,
                                         out: ArrayList<Renderer>) {
            val built = ArrayList<Renderer>()
            super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                eventHandler, eventListener, allowedVideoJoiningTimeMs, built)
            val mine = VideoRenderer(MediaCodecVideoRenderer.Builder(context)
                .setCodecAdapterFactory(codecAdapterFactory)
                .setMediaCodecSelector(mediaCodecSelector)
                .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                .setEnableDecoderFallback(enableDecoderFallback)
                .setEventHandler(eventHandler)
                .setEventListener(eventListener)
                .setMaxDroppedFramesToNotify(DefaultRenderersFactory.MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY))
            out += built.map { if (it is MediaCodecVideoRenderer && it !is VideoRenderer) mine else it }
        }
    }
}
