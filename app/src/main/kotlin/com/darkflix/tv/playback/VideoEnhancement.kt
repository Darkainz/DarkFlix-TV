package com.darkflix.tv.playback

import android.app.ActivityManager
import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi

/** Device and format checks shared by settings and the native playback path. */
object VideoEnhancementCapability {
    private const val OPENGL_ES_2 = 0x00020000

    fun supportsOpenGlEs2(version: Int): Boolean = version >= OPENGL_ES_2

    fun isSupported(context: Context): Boolean {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        return supportsOpenGlEs2(activityManager.deviceConfigurationInfo.reqGlEsVersion)
    }
}

/**
 * The effect only runs once the input format is known and is not HDR. HDR is always signalled (PQ or HLG
 * transfer, or BT.2020 primaries), so a stream that declares no colour at all is ordinary SDR: many plain H.264
 * files and HLS streams carry no colour information.
 */
@UnstableApi
object VideoEnhancementPolicy {
    /** The transfer to judge for [format]; null while the format is still unknown. */
    fun colorTransferOf(format: Format?): Int? {
        format ?: return null
        val info = format.colorInfo ?: return Format.NO_VALUE
        // BT.2020 without a transfer function is wide-gamut HDR in practice: leave it alone.
        if (info.colorTransfer == Format.NO_VALUE && info.colorSpace == C.COLOR_SPACE_BT2020) {
            return C.COLOR_TRANSFER_ST2084
        }
        return info.colorTransfer
    }

    fun isKnownSdr(colorTransfer: Int?): Boolean =
        colorTransfer == C.COLOR_TRANSFER_SDR || colorTransfer == C.COLOR_TRANSFER_SRGB ||
            colorTransfer == Format.NO_VALUE

    fun shouldApplyPicture(
        mode: VideoPictureMode,
        deviceSupported: Boolean,
        colorTransfer: Int?,
        processingFailed: Boolean,
    ): Boolean =
        mode != VideoPictureMode.OFF &&
            deviceSupported &&
            !processingFailed &&
            isKnownSdr(colorTransfer)

    fun shouldApply(
        mode: VideoEnhancement,
        deviceSupported: Boolean,
        colorTransfer: Int?,
        processingFailed: Boolean,
        autoSuppressed: Boolean = false,
    ): Boolean {
        if (!deviceSupported || processingFailed || !isKnownSdr(colorTransfer)) return false
        return when (mode) {
            VideoEnhancement.OFF -> false
            VideoEnhancement.STANDARD -> true
            VideoEnhancement.AUTO -> !autoSuppressed
        }
    }
}

/** Suspends enhancement after repeated frame drops while it is active. */
internal class VideoEnhancementPerformanceMonitor(
    private val observationWindowMs: Long = OBSERVATION_WINDOW_MS,
    private val droppedFrameLimit: Int = DROPPED_FRAME_LIMIT,
) {
    private var elapsedMs = 0L
    private var droppedFrames = 0L

    fun record(droppedFrames: Int, elapsedMs: Long): Boolean {
        val intervalMs = elapsedMs.coerceAtLeast(0L)
        if (intervalMs >= observationWindowMs || this.elapsedMs + intervalMs >= observationWindowMs) {
            reset()
            return false
        }
        this.droppedFrames += droppedFrames.coerceAtLeast(0).toLong()
        this.elapsedMs += intervalMs
        val shouldSuspend = this.droppedFrames >= droppedFrameLimit
        if (shouldSuspend) reset()
        return shouldSuspend
    }

    fun reset() {
        elapsedMs = 0L
        droppedFrames = 0L
    }

    private companion object {
        const val OBSERVATION_WINDOW_MS = 30_000L
        const val DROPPED_FRAME_LIMIT = 5
    }
}
