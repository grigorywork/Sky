package com.mss9ln.sky

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import java.io.File
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.roundToInt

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
    var frameNumber = 0L
        private set
    private val reconnect = Runnable {
        if (running && isAvailable) surfaceTexture?.let(::start)
    }

    init {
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

    fun analysisFrame(previous: Bitmap?): Bitmap? {
        if (!running || !isAvailable || width <= 0 || height <= 0) return null
        // Keep enough pixels across the sheet even in a narrow portrait preview.
        val scale = 224f / maxOf(width, height)
        val sampleWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val sampleHeight = (height * scale).roundToInt().coerceAtLeast(1)
        return if (previous != null && previous.width == sampleWidth && previous.height == sampleHeight) {
            getBitmap(previous)
        } else {
            getBitmap(sampleWidth, sampleHeight)
        }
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
        frameNumber++
    }

    private fun start(texture: SurfaceTexture) {
        if (worker != null) return
        configureTransform()
        val owner = WeakReference(this)
        lateinit var next: CameraSession
        var streamReady = false
        fun currentView() = owner.get()?.takeIf { it.worker === next }
        next = CameraSession(
            context.applicationContext as Application, lens, texture,
            onReady = { ready ->
                currentView()?.let { view ->
                    if (ready) {
                        if (!streamReady) {
                            streamReady = true
                            view.onTorch(false)
                        }
                        view.retries = 0
                    }
                    view.onReady(ready)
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
                    view.worker = null
                    view.onTorch(false)
                    view.failPendingShot()
                    if (shouldReconnect) view.scheduleReconnect()
                }
            },
        )
        worker = next
        CameraQueue.request(next)
    }

    private fun stop() {
        removeCallbacks(reconnect)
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
        val rotation = rotationDegrees(display?.rotation ?: Surface.ROTATION_0)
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
