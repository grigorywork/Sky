package com.mss9ln.sky

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import android.view.animation.DecelerateInterpolator
import java.io.File
import java.lang.ref.WeakReference
import kotlin.math.max

private val CAMERA_RETRY_DELAYS_MS = longArrayOf(500, 1_500, 3_000, 6_000)

internal fun rotationDegrees(rotation: Int): Int = when (rotation) {
    Surface.ROTATION_90 -> 90
    Surface.ROTATION_180 -> 180
    Surface.ROTATION_270 -> 270
    else -> 0
}

// The preview is constructed by AndroidView with callbacks and is never inflated from XML.
@SuppressLint("ViewConstructor")
internal class CameraPreview(
    context: Context,
    private val lens: Lens,
    private val onReady: (Boolean) -> Unit,
    private val onError: (String) -> Unit,
    private val onPhoto: (File) -> Unit,
    private val onTorch: (Boolean) -> Unit,
    private val onCaptureFailed: () -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var running = false
    private var worker: CameraSession? = null
    private var shotRequested = false
    private var retries = 0
    private var framesSinceOpen = 0
    private var sessionReady = false
    private var configuredRotation = -1
    var frameNumber = 0L
        private set
    private val reconnect = Runnable {
        if (running && isAvailable) surfaceTexture?.let(::start)
    }
    private val firstFrameTimeout = Runnable {
        if (running && worker != null && framesSinceOpen == 0) onError("Нет изображения")
    }

    init {
        alpha = .18f
        surfaceTextureListener = this
    }

    fun resume() {
        running = true
        surfaceTexture?.takeIf { isAvailable }?.let(::start)
    }

    fun pause() {
        running = false
        stop()
    }

    fun capture(): Boolean {
        val active = worker ?: return false
        if (shotRequested) return false
        shotRequested = active.capture(rotationDegrees(display?.rotation ?: Surface.ROTATION_0))
        return shotRequested
    }

    fun setTorch(enabled: Boolean) {
        val active = worker ?: return
        active.setTorch(enabled) { value ->
            if (worker === active) onTorch(value)
        }
    }

    fun analysisTarget(transform: Matrix): AnalysisTarget? {
        if (!running || !isAvailable || width <= 0 || height <= 0) return null
        val surface = worker?.previewSurface ?: return null
        return AnalysisTarget(surface, width, height, getTransform(transform))
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (running) start(surface)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        configureTransform()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stop()
        return !CameraQueue.releaseAfterClose(surface)
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        // After pause/resume the old owner can still deliver a frame to this texture
        // while the new session waits for CameraDevice.onClosed in CameraQueue.
        if (worker == null || !sessionReady) return
        // A 180° rotation need not resize the TextureView.
        if (configuredRotation != display?.rotation) configureTransform()
        frameNumber++
        if (framesSinceOpen < 3) framesSinceOpen++
        if (framesSinceOpen == 1) {
            removeCallbacks(firstFrameTimeout)
            animate().alpha(1f).setDuration(170).setInterpolator(DecelerateInterpolator()).start()
            onReady(true)
        }
        // A provider can report onConfigured and disconnect before sending an image.
        if (framesSinceOpen == 3 && retries > 0) retries = 0
    }

    private fun start(texture: SurfaceTexture) {
        if (worker != null) return
        animate().cancel()
        alpha = .18f
        framesSinceOpen = 0
        sessionReady = false
        configureTransform()
        val owner = WeakReference(this)
        lateinit var next: CameraSession
        fun currentView() = owner.get()?.takeIf { it.worker === next }
        next = CameraSession(
            context.applicationContext as Application, lens, texture,
            onReady = { ready ->
                currentView()?.let { view ->
                    view.sessionReady = ready
                    view.onReady(ready && view.framesSinceOpen > 0)
                }
            },
            onError = { currentView()?.onError?.invoke(it) },
            onPhoto = { file ->
                val view = currentView()
                if (view == null) file.delete() else {
                    view.shotRequested = false
                    view.onPhoto(file)
                }
            },
            onCaptureFailed = { currentView()?.failPendingShot() },
            onStopped = { shouldReconnect ->
                currentView()?.let { view ->
                    view.removeCallbacks(view.firstFrameTimeout)
                    view.worker = null
                    view.onTorch(false)
                    view.failPendingShot()
                    if (shouldReconnect) view.scheduleReconnect()
                }
            },
        )
        worker = next
        postDelayed(firstFrameTimeout, 10_000)
        CameraQueue.request(next)
    }

    private fun stop() {
        removeCallbacks(reconnect)
        removeCallbacks(firstFrameTimeout)
        retries = 0
        val old = worker
        worker = null
        old?.let(CameraQueue::cancel)
        onReady(false)
        onTorch(false)
        failPendingShot()
    }

    private fun failPendingShot() {
        if (!shotRequested) return
        shotRequested = false
        onCaptureFailed()
    }

    private fun scheduleReconnect() {
        if (!running || !isAvailable) return
        val delay = CAMERA_RETRY_DELAYS_MS.getOrNull(retries) ?: return
        retries++
        removeCallbacks(reconnect)
        postDelayed(reconnect, delay)
    }

    private fun configureTransform() {
        if (width == 0 || height == 0) return
        configuredRotation = display?.rotation ?: Surface.ROTATION_0
        val rotation = rotationDegrees(configuredRotation)
        val relative = (lens.orientation - rotation + 360) % 180
        val (imageWidth, imageHeight) = if (relative == 90) {
            lens.preview.height to lens.preview.width
        } else {
            lens.preview.width to lens.preview.height
        }
        val scale = max(width.toFloat() / imageWidth, height.toFloat() / imageHeight)
        val sideways = rotation % 180 != 0
        val sourceWidth = if (sideways) imageHeight else imageWidth
        val sourceHeight = if (sideways) imageWidth else imageHeight
        val horizontal = sourceWidth * scale / width
        val vertical = sourceHeight * scale / height
        val centerX = width / 2f
        val centerY = height / 2f
        val transform = Matrix().apply {
            setScale(horizontal, vertical, centerX, centerY)
            postRotate(-rotation.toFloat(), centerX, centerY)
        }
        setTransform(transform)
    }
}
