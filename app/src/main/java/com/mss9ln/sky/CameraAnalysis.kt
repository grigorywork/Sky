package com.mss9ln.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.roundToInt

internal const val AUTO_SAMPLE_PERIOD_MS = 340L

// Keep a gap even if copying the frame took longer than the target interval.
internal fun nextSampleDelay(processingMs: Long): Long =
    (AUTO_SAMPLE_PERIOD_MS - processingMs).coerceIn(90L, AUTO_SAMPLE_PERIOD_MS)

internal data class AnalysisTarget(
    val surface: Surface,
    val width: Int,
    val height: Int,
    val transform: Matrix,
)

internal class CameraAnalysis {
    private val callbacks = Handler(Looper.getMainLooper())
    private val transform = Matrix()
    private val samplingTransform = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val workspace = DocumentEdges.Workspace()
    private var pixels = IntArray(0)
    private var raw: Bitmap? = null
    private var aligned: Bitmap? = null
    private var copyFailures = 0

    suspend fun evaluate(camera: CameraPreview, next: AutoCaptureGate): Boolean? {
        val target = camera.analysisTarget(transform) ?: return null
        val scale = 224f / maxOf(target.width, target.height)
        val width = (target.width * scale).roundToInt().coerceAtLeast(1)
        val height = (target.height * scale).roundToInt().coerceAtLeast(1)
        if (copyFailures < 3) {
            val result = withContext(Dispatchers.Default) {
                readPixels(target, width, height)?.let(next::ready)
            }
            if (result != null) {
                copyFailures = 0
                return result
            }
            if (++copyFailures < 3) return null
            Log.i("SkyCamera", "Using compatible auto capture sampling")
        }

        // Some camera surfaces do not support PixelCopy. Keep those devices usable.
        val buffer = bitmap(raw, width, height).also { raw = it }
        val frame = runCatching { camera.getBitmap(buffer) }.getOrNull() ?: return null
        return withContext(Dispatchers.Default) { next.ready(analyze(frame)) }
    }

    private suspend fun readPixels(target: AnalysisTarget, width: Int, height: Int): CaptureSample? {
        val buffer = bitmap(raw, width, height).also { raw = it }
        val copied = withContext(NonCancellable) {
            // Android 8 can block inside request(). The callback also owns the buffer until
            // the copy completes, including when leaving the camera or switching lenses.
            suspendCoroutine { continuation ->
                try {
                    PixelCopy.request(target.surface, buffer, { status ->
                        continuation.resume(status == PixelCopy.SUCCESS)
                    }, callbacks)
                } catch (_: IllegalArgumentException) {
                    continuation.resume(false)
                }
            }
        }
        if (!copied) return null
        if (target.transform.isIdentity) return analyze(buffer)

        // PixelCopy sees the producer's buffer. Match the view's center crop in the
        // smaller sample so auto capture reacts to what the user sees.
        val frame = bitmap(aligned, width, height).also { aligned = it }
        val sx = width.toFloat() / target.width
        val sy = height.toFloat() / target.height
        samplingTransform.setScale(sx, sy)
        samplingTransform.preConcat(target.transform)
        samplingTransform.preScale(1f / sx, 1f / sy)
        frame.eraseColor(Color.BLACK)
        Canvas(frame).drawBitmap(buffer, samplingTransform, paint)
        return analyze(frame)
    }

    private fun analyze(frame: Bitmap): CaptureSample {
        val area = frame.width * frame.height
        if (pixels.size != area) pixels = IntArray(area)
        return CaptureSample.from(PageImages.frameLight(frame, pixels), frame.width, frame.height, workspace)
    }

    private fun bitmap(previous: Bitmap?, width: Int, height: Int): Bitmap {
        if (previous != null && previous.width == width && previous.height == height) return previous
        previous?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }

    fun close() {
        raw?.recycle()
        aligned?.recycle()
    }
}
