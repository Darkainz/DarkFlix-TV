package com.darkflix.tv.playback

import android.content.Context
import android.opengl.GLES20
import android.util.Log
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Mild 5-tap unsharp mask. All frame sampling and processing stays on the GPU. */
@UnstableApi
internal class UnsharpMaskEffect(private val enabled: AtomicBoolean) : GlEffect {
    private val submittedDrawCount = AtomicLong()

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        UnsharpMaskShaderProgram(enabled, allowSharpening = !useHdr, submittedDrawCount)
}

internal object UnsharpMaskKernel {
    const val CENTER_WEIGHT = 0.5f
    const val NEIGHBOR_WEIGHT = 0.125f
    const val STRENGTH = 0.18f

    fun weightSum(): Float = CENTER_WEIGHT + 4 * NEIGHBOR_WEIGHT
}

@UnstableApi
private class UnsharpMaskShaderProgram(
    private val enabled: AtomicBoolean,
    private val allowSharpening: Boolean,
    private val submittedDrawCount: AtomicLong,
) : BaseGlShaderProgram(
    /* useHighPrecisionColorComponents= */ true,
    /* texturePoolCapacity= */ 1,
) {
    private var program: GlProgram? = null
    private val texelSize = floatArrayOf(0f, 0f)
    private var batchStartNanos = 0L
    private var batchSubmissionCount = 0
    private var batchCpuNanos = 0L
    private var batchMaxCpuNanos = 0L

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texelSize[0] = 1f / inputWidth
        texelSize[1] = 1f / inputHeight
        if (program == null) {
            val newProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            try {
                newProgram.setBufferAttribute("aFramePosition", FRAME_POSITIONS, 2)
                newProgram.setBufferAttribute("aTexCoords", TEXTURE_COORDINATES, 2)
            } catch (error: RuntimeException) {
                try {
                    newProgram.delete()
                } catch (releaseError: RuntimeException) {
                    error.addSuppressed(releaseError)
                }
                throw error
            }
            program = newProgram
        }
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        if (batchSubmissionCount == 0) batchStartNanos = System.nanoTime()
        val cpuStartNanos = System.nanoTime()
        val shader = checkNotNull(program)
        shader.use()
        shader.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        shader.setFloatsUniform("uTexelSize", texelSize)
        val sharpeningEnabled = allowSharpening && enabled.get()
        shader.setFloatUniform("uStrength", if (sharpeningEnabled) UnsharpMaskKernel.STRENGTH else 0f)
        shader.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
        val submitCpuNanos = System.nanoTime() - cpuStartNanos
        batchSubmissionCount++
        batchCpuNanos += submitCpuNanos
        batchMaxCpuNanos = maxOf(batchMaxCpuNanos, submitCpuNanos)

        val submissionCount = submittedDrawCount.incrementAndGet()
        if (submissionCount == 1L || submissionCount % FRAME_LOG_INTERVAL == 0L) {
            val elapsedNanos = (System.nanoTime() - batchStartNanos).coerceAtLeast(1L)
            val submissionFps = if (submissionCount == 1L) {
                "n/a"
            } else {
                String.format(
                    Locale.US,
                    "%.1f",
                    batchSubmissionCount * NANOS_PER_SECOND.toDouble() / elapsedNanos,
                )
            }
            val averageCpuMs = batchCpuNanos / batchSubmissionCount / NANOS_PER_MILLISECOND
            val maxCpuMs = batchMaxCpuNanos / NANOS_PER_MILLISECOND
            Log.i(
                LOG_TAG,
                "GL draw submission #$submissionCount; sharpening=$sharpeningEnabled; " +
                    "drawSubmissionFps=$submissionFps; " +
                    "glSubmitCpuMs(avg/max)=${String.format(Locale.US, "%.3f/%.3f", averageCpuMs, maxCpuMs)}; " +
                    "gpuCompletion/displayedFrames=unavailable",
            )
            batchStartNanos = 0L
            batchSubmissionCount = 0
            batchCpuNanos = 0L
            batchMaxCpuNanos = 0L
        }
    }

    override fun release() {
        try {
            program?.delete()
        } finally {
            program = null
            super.release()
        }
    }

    private companion object {
        const val FRAME_LOG_INTERVAL = 300L
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val NANOS_PER_MILLISECOND = 1_000_000.0
        const val LOG_TAG = "DarkFlixVideoEffect"
        val FRAME_POSITIONS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val TEXTURE_COORDINATES = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

        const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            attribute vec2 aTexCoords;
            varying vec2 vTexCoords;
            void main() {
                gl_Position = aFramePosition;
                vTexCoords = aTexCoords;
            }
        """

        val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uStrength;
            varying vec2 vTexCoords;
            void main() {
                vec4 center = texture2D(uTexSampler, vTexCoords);
                if (uStrength <= 0.0) {
                    gl_FragColor = center;
                    return;
                }
                vec3 blur = center.rgb * ${UnsharpMaskKernel.CENTER_WEIGHT} +
                    texture2D(uTexSampler, vTexCoords + vec2(-uTexelSize.x, 0.0)).rgb * ${UnsharpMaskKernel.NEIGHBOR_WEIGHT} +
                    texture2D(uTexSampler, vTexCoords + vec2(uTexelSize.x, 0.0)).rgb * ${UnsharpMaskKernel.NEIGHBOR_WEIGHT} +
                    texture2D(uTexSampler, vTexCoords + vec2(0.0, -uTexelSize.y)).rgb * ${UnsharpMaskKernel.NEIGHBOR_WEIGHT} +
                    texture2D(uTexSampler, vTexCoords + vec2(0.0, uTexelSize.y)).rgb * ${UnsharpMaskKernel.NEIGHBOR_WEIGHT};
                vec3 sharpened = clamp(center.rgb + (center.rgb - blur) * uStrength, 0.0, 1.0);
                gl_FragColor = vec4(sharpened, center.a);
            }
        """
    }
}
