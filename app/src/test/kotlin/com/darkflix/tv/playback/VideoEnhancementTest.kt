package com.darkflix.tv.playback

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import com.darkflix.tv.ui.settings.SettingsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEnhancementTest {
    @Test
    fun `off standard and automatic modes are available with french labels`() {
        assertEquals(
            listOf("OFF", "STANDARD", "AUTO"),
            SettingsViewModel.VIDEO_ENHANCEMENT_CHOICES.map { it.value.name },
        )
        assertEquals(
            listOf("Désactivée", "Standard · expérimental", "Automatique"),
            SettingsViewModel.VIDEO_ENHANCEMENT_CHOICES.map { it.label },
        )
    }

    @Test
    fun `standard runs on a supported device and known SDR video`() {
        assertTrue(
            VideoEnhancementPolicy.shouldApply(
                VideoEnhancement.STANDARD,
                deviceSupported = true,
                colorTransfer = C.COLOR_TRANSFER_SDR,
                processingFailed = false,
            ),
        )
        assertTrue(
            VideoEnhancementPolicy.shouldApply(
                VideoEnhancement.STANDARD,
                deviceSupported = true,
                colorTransfer = C.COLOR_TRANSFER_SRGB,
                processingFailed = false,
            ),
        )
    }

    @Test
    fun `auto runs only on supported known SDR video and can be suppressed`() {
        assertTrue(policy(VideoEnhancement.AUTO, true, C.COLOR_TRANSFER_SDR))
        assertTrue(policy(VideoEnhancement.AUTO, true, C.COLOR_TRANSFER_SRGB))
        assertFalse(policy(VideoEnhancement.AUTO, false, C.COLOR_TRANSFER_SDR))
        assertFalse(policy(VideoEnhancement.AUTO, true, null))
        assertFalse(policy(VideoEnhancement.AUTO, true, C.COLOR_TRANSFER_ST2084))
        assertFalse(policy(VideoEnhancement.AUTO, true, C.COLOR_TRANSFER_HLG))
        assertFalse(
            VideoEnhancementPolicy.shouldApply(
                VideoEnhancement.AUTO,
                deviceSupported = true,
                colorTransfer = C.COLOR_TRANSFER_SDR,
                processingFailed = true,
            ),
        )
        assertFalse(
            VideoEnhancementPolicy.shouldApply(
                VideoEnhancement.AUTO,
                deviceSupported = true,
                colorTransfer = C.COLOR_TRANSFER_SDR,
                processingFailed = false,
                autoSuppressed = true,
            ),
        )
    }

    @Test
    fun `off unsupported unknown HDR and failed-processing cases remain unmodified`() {
        assertFalse(policy(VideoEnhancement.OFF, true, C.COLOR_TRANSFER_SDR))
        assertFalse(policy(VideoEnhancement.STANDARD, false, C.COLOR_TRANSFER_SDR))
        assertFalse(policy(VideoEnhancement.STANDARD, true, null))
        assertFalse(policy(VideoEnhancement.STANDARD, true, C.COLOR_TRANSFER_ST2084))
        assertFalse(policy(VideoEnhancement.STANDARD, true, C.COLOR_TRANSFER_HLG))
        assertFalse(
            VideoEnhancementPolicy.shouldApply(
                VideoEnhancement.STANDARD,
                deviceSupported = true,
                colorTransfer = C.COLOR_TRANSFER_SDR,
                processingFailed = true,
            ),
        )
    }

    @Test
    fun `picture profiles run only on a supported device with known SDR video`() {
        assertTrue(
            VideoEnhancementPolicy.shouldApplyPicture(
                VideoPictureMode.CINEMA,
                deviceSupported = true,
                colorTransfer = C.COLOR_TRANSFER_SDR,
                processingFailed = false,
            ),
        )
        assertTrue(
            VideoEnhancementPolicy.shouldApplyPicture(
                VideoPictureMode.VIVID,
                deviceSupported = true,
                colorTransfer = C.COLOR_TRANSFER_SRGB,
                processingFailed = false,
            ),
        )
        assertFalse(picturePolicy(VideoPictureMode.OFF, true, C.COLOR_TRANSFER_SDR))
        assertFalse(picturePolicy(VideoPictureMode.NATURAL, false, C.COLOR_TRANSFER_SDR))
        assertFalse(picturePolicy(VideoPictureMode.NATURAL, true, null))
        assertFalse(picturePolicy(VideoPictureMode.NATURAL, true, C.COLOR_TRANSFER_ST2084))
        assertFalse(picturePolicy(VideoPictureMode.NATURAL, true, C.COLOR_TRANSFER_HLG))
        assertFalse(
            VideoEnhancementPolicy.shouldApplyPicture(
                VideoPictureMode.CUSTOM,
                deviceSupported = true,
                colorTransfer = C.COLOR_TRANSFER_SDR,
                processingFailed = true,
            ),
        )
    }

    @Test
    fun `built in and custom picture profiles produce bounded adjustments`() {
        assertEquals(
            VideoPictureAdjustment(1.04f, 1.08f, 1.01f, 0f),
            VideoPictureProfiles.adjustment(VideoPictureMode.NATURAL, VideoPictureAdjustment()),
        )
        assertEquals(
            VideoPictureAdjustment(),
            VideoPictureProfiles.adjustment(VideoPictureMode.OFF, VideoPictureAdjustment(1.2f, 1.4f, 1.1f, 0.2f)),
        )
        assertEquals(
            VideoPictureAdjustment(1.5f, 0f, 0.7f, 0.5f),
            VideoPictureProfiles.adjustment(
                VideoPictureMode.CUSTOM,
                VideoPictureAdjustment(1.8f, -1f, 0.6f, 0.7f),
            ),
        )
    }

    @Test
    fun `device is compatible only when it reports GLES 2 or newer`() {
        assertFalse(VideoEnhancementCapability.supportsOpenGlEs2(0x00010000))
        assertTrue(VideoEnhancementCapability.supportsOpenGlEs2(0x00020000))
        assertTrue(VideoEnhancementCapability.supportsOpenGlEs2(0x00030000))
    }

    @Test
    fun `five tap blur kernel preserves a constant image`() {
        assertEquals(1f, UnsharpMaskKernel.weightSum(), 0.0001f)
        assertEquals(0.18f, UnsharpMaskKernel.STRENGTH, 0.0001f)
    }

    @Test
    fun `performance monitor suspends after five drops within thirty seconds`() {
        val monitor = VideoEnhancementPerformanceMonitor()

        assertFalse(monitor.record(droppedFrames = 2, elapsedMs = 10_000))
        assertFalse(monitor.record(droppedFrames = 2, elapsedMs = 10_000))
        assertTrue(monitor.record(droppedFrames = 1, elapsedMs = 1_000))
        assertTrue(monitor.record(droppedFrames = 5, elapsedMs = 1_000))
    }

    @Test
    fun `performance monitor resets at the observation window and ignores negative reports`() {
        val monitor = VideoEnhancementPerformanceMonitor()

        assertFalse(monitor.record(droppedFrames = 4, elapsedMs = 29_999))
        assertFalse(monitor.record(droppedFrames = -10, elapsedMs = 1))
        assertFalse(monitor.record(droppedFrames = 4, elapsedMs = 1))
        assertTrue(monitor.record(droppedFrames = 1, elapsedMs = 1))
    }

    @Test
    fun `performance monitor ignores drops reported outside the window`() {
        val monitor = VideoEnhancementPerformanceMonitor()

        assertFalse(monitor.record(droppedFrames = 5, elapsedMs = 111_103))
        assertFalse(monitor.record(droppedFrames = 4, elapsedMs = 20_000))
        assertFalse(monitor.record(droppedFrames = 1, elapsedMs = 11_000))

        val timelyMonitor = VideoEnhancementPerformanceMonitor()
        assertFalse(timelyMonitor.record(droppedFrames = 4, elapsedMs = 10_000))
        assertTrue(timelyMonitor.record(droppedFrames = 1, elapsedMs = 10_000))
    }

    @Test
    fun `a stream that declares no colour is treated as SDR once its format is known`() {
        val plain = Format.Builder().setWidth(1920).setHeight(1080).build()
        val unsetTransfer = Format.Builder().setColorInfo(ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT709).build()).build()

        assertEquals(Format.NO_VALUE, VideoEnhancementPolicy.colorTransferOf(plain))
        assertTrue(VideoEnhancementPolicy.isKnownSdr(VideoEnhancementPolicy.colorTransferOf(plain)))
        assertTrue(VideoEnhancementPolicy.isKnownSdr(VideoEnhancementPolicy.colorTransferOf(unsetTransfer)))
        assertTrue(policy(VideoEnhancement.STANDARD, true, Format.NO_VALUE))
        assertTrue(picturePolicy(VideoPictureMode.NATURAL, true, Format.NO_VALUE))
    }

    @Test
    fun `the format still unknown, or wide-gamut without a transfer, is never processed`() {
        val wideGamut = Format.Builder().setColorInfo(ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT2020).build()).build()

        assertEquals(null, VideoEnhancementPolicy.colorTransferOf(null))
        assertFalse(VideoEnhancementPolicy.isKnownSdr(VideoEnhancementPolicy.colorTransferOf(null)))
        assertFalse(VideoEnhancementPolicy.isKnownSdr(VideoEnhancementPolicy.colorTransferOf(wideGamut)))
    }

    private fun policy(mode: VideoEnhancement, supported: Boolean, transfer: Int?): Boolean =
        VideoEnhancementPolicy.shouldApply(mode, supported, transfer, processingFailed = false)

    private fun picturePolicy(mode: VideoPictureMode, supported: Boolean, transfer: Int?): Boolean =
        VideoEnhancementPolicy.shouldApplyPicture(mode, supported, transfer, processingFailed = false)
}
