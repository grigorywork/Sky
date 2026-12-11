package com.mss9ln.sky

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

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
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var running = false
    private var worker: CameraSession? = null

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

    fun capture() {
        worker?.capture(rotationDegrees(display?.rotation ?: Surface.ROTATION_0))
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (running) start(surface)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        configureTransform()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stop()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun start(texture: SurfaceTexture) {
        if (worker != null) return
        configureTransform()
        worker = CameraSession(context, lens, onReady, onError, onPhoto).also { it.open(texture) }
    }

    private fun stop() {
        worker?.close()
        worker = null
        onReady(false)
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
        val horizontal = imageWidth * scale / width
        val vertical = imageHeight * scale / height
        val centerX = width / 2f
        val centerY = height / 2f
        val transform = Matrix().apply {
            setScale(horizontal, vertical, centerX, centerY)
            postRotate(-rotation.toFloat(), centerX, centerY)
        }
        setTransform(transform)
    }
}

private class CameraSession(
    private val context: Context,
    private val lens: Lens,
    private val onReady: (Boolean) -> Unit,
    private val onError: (String) -> Unit,
    private val onPhoto: (File) -> Unit,
) {
    private val thread = HandlerThread("SkyCamera").apply { start() }
    private val handler = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean(false)

    private var opening = false
    private var capturing = false
    private var captureGeneration = 0
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var imageReader: ImageReader? = null

    @SuppressLint("MissingPermission")
    fun open(texture: SurfaceTexture) {
        handler.post {
            if (closed.get()) return@post
            try {
                texture.setDefaultBufferSize(lens.preview.width, lens.preview.height)
                previewSurface = Surface(texture)
                imageReader = ImageReader.newInstance(lens.jpeg.width, lens.jpeg.height, ImageFormat.JPEG, 2).apply {
                    setOnImageAvailableListener(::takeImage, handler)
                }
                opening = true
                context.getSystemService(CameraManager::class.java).openCamera(lens.cameraId, stateCallback, handler)
            } catch (_: Exception) {
                opening = false
                fail("Камера не открылась")
            }
        }
    }

    private val stateCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            opening = false
            if (closed.get()) {
                camera.close()
                thread.quitSafely()
                return
            }
            device = camera
            configure(camera)
        }

        override fun onDisconnected(camera: CameraDevice) {
            opening = false
            camera.close()
            fail("Камера недоступна")
        }

        override fun onError(camera: CameraDevice, error: Int) {
            opening = false
            camera.close()
            fail("Камера не открылась")
        }
    }

    @Suppress("DEPRECATION")
    private fun configure(camera: CameraDevice) {
        val outputs = listOf(requireNotNull(previewSurface), requireNotNull(imageReader).surface)
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(configured: CameraCaptureSession) {
                if (closed.get()) {
                    configured.close()
                    return
                }
                session = configured
                try {
                    val preview = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(outputs.first())
                        if (lens.autofocus) set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    }
                    configured.setRepeatingRequest(preview.build(), null, handler)
                    ready(true)
                } catch (_: Exception) {
                    fail("Видоискатель недоступен")
                }
            }

            override fun onConfigureFailed(configured: CameraCaptureSession) {
                configured.close()
                fail("Объектив недоступен")
            }
        }
        try {
            val physical = lens.physicalId
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && physical != null) {
                val configuration = outputs.map { surface ->
                    OutputConfiguration(surface).apply { setPhysicalCameraId(physical) }
                }
                camera.createCaptureSession(SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR, configuration, { handler.post(it) }, callback,
                ))
            } else {
                camera.createCaptureSession(outputs, callback, handler)
            }
        } catch (_: Exception) {
            fail("Объектив недоступен")
        }
    }

    fun capture(deviceRotation: Int) {
        handler.post {
            val camera = device ?: return@post
            val active = session ?: return@post
            val reader = imageReader ?: return@post
            if (capturing || closed.get()) return@post
            capturing = true
            val generation = ++captureGeneration
            ready(false)
            try {
                val orientation = (lens.orientation + if (lens.isFront) deviceRotation else -deviceRotation) % 360
                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(reader.surface)
                    if (lens.autofocus) set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    set(CaptureRequest.JPEG_ORIENTATION, (orientation + 360) % 360)
                    set(CaptureRequest.JPEG_QUALITY, 92.toByte())
                }
                active.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                        if (capturing && generation == captureGeneration) reportCaptureError()
                    }
                }, handler)
                handler.postDelayed({ if (capturing && generation == captureGeneration) reportCaptureError() }, 5000)
            } catch (_: Exception) {
                reportCaptureError()
            }
        }
    }

    private fun takeImage(reader: ImageReader) {
        try {
            val image = reader.acquireNextImage() ?: return
            image.use {
                if (!capturing || closed.get()) return
                val photo = File.createTempFile("sky-capture-", ".jpg", context.cacheDir)
                try {
                    val bytes = image.planes[0].buffer
                    photo.outputStream().channel.use { channel ->
                        while (bytes.hasRemaining()) channel.write(bytes)
                    }
                    capturing = false
                    ready(true)
                    main.post {
                        if (closed.get()) photo.delete() else onPhoto(photo)
                    }
                } catch (error: Exception) {
                    photo.delete()
                    throw error
                }
            }
        } catch (_: Exception) {
            reportCaptureError()
        }
    }

    private fun reportCaptureError() {
        capturing = false
        ready(true)
        main.post { if (!closed.get()) onError("Снимок не получен") }
    }

    private fun ready(value: Boolean) {
        main.post { if (!closed.get()) onReady(value) }
    }

    private fun fail(text: String) {
        if (close()) main.post { onReady(false); onError(text) }
        else if (!opening) thread.quitSafely()
    }

    fun close(): Boolean {
        if (!closed.compareAndSet(false, true)) return false
        handler.post {
            session?.close()
            device?.close()
            imageReader?.close()
            previewSurface?.release()
            if (!opening) thread.quitSafely()
        }
        return true
    }
}
