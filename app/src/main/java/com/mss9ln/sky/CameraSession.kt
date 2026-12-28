package com.mss9ln.sky

import android.annotation.SuppressLint
import android.app.Application
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

private const val CAPTURE_START_TIMEOUT_MS = 5_000L
private const val CAPTURE_OUTPUT_TIMEOUT_MS = 8_000L
private const val METERING_TIMEOUT_MS = 750L

private fun CameraAccessException.canReconnect(): Boolean = when (reason) {
    CameraAccessException.CAMERA_DISCONNECTED, CameraAccessException.CAMERA_ERROR,
    CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> true
    else -> false
}

// CameraDevice.close() is asynchronous. Calls to the queue run on the main thread.
internal object CameraQueue {
    private var active: CameraSession? = null
    private var pending: CameraSession? = null

    fun request(session: CameraSession) {
        pending?.abandon()
        pending = session
        val previous = active
        if (previous == null) openNext() else previous.close()
    }

    fun cancel(session: CameraSession) {
        if (active === session) session.close()
        if (pending === session) {
            pending = null
            session.abandon()
        }
    }

    fun releaseAfterClose(texture: SurfaceTexture): Boolean {
        val owner = active?.takeIf { it.texture === texture } ?: return false
        owner.releaseTextureAfterClose = true
        return true
    }

    fun closed(session: CameraSession) {
        if (active !== session) return
        active = null
        openNext()
    }

    private fun openNext() {
        val next = pending ?: return
        pending = null
        active = next
        next.open()
    }
}

internal class CameraSession(
    private val application: Application,
    private val lens: Lens,
    val texture: SurfaceTexture,
    private val onReady: (Boolean) -> Unit,
    private val onError: (String) -> Unit,
    private val onPhoto: (File) -> Unit,
    private val onCaptureFailed: () -> Unit,
    private val onStopped: (shouldReconnect: Boolean) -> Unit,
) {
    private val thread = HandlerThread("SkyCamera")
    private val stillOutputs = lens.stillOutputs.iterator()
    private lateinit var handler: Handler
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean(false)

    var releaseTextureAfterClose = false
    private var opening = false
    private var deviceClosing = false
    private var released = false
    private var reconnect = false
    private var capturing = false
    private var waitingForMetering = false
    private var focusTriggered = false
    private var captureGeneration = 0
    private var captureOrientation = 0
    private var captureTimestamp: Long? = null
    private var physicalTimestamp: Long? = null
    private var awaitingPhysicalTimestamp = false
    private var earlyImage: Image? = null
    private val captureTimeout = Runnable(::reportCaptureError)
    private val meteringTimeout = Runnable(::finishMetering)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    @Volatile
    var previewSurface: Surface? = null
        private set
    private var imageReader: ImageReader? = null
    private var torch = false

    @SuppressLint("MissingPermission")
    fun open() {
        thread.start()
        handler = Handler(thread.looper)
        handler.post {
            if (closed.get()) return@post
            try {
                texture.setDefaultBufferSize(lens.preview.width, lens.preview.height)
                previewSurface = Surface(texture)
                imageReader = checkNotNull(nextImageReader())
                opening = true
                application.getSystemService(CameraManager::class.java).openCamera(lens.cameraId, stateCallback, handler)
            } catch (error: Exception) {
                // A restarting camera provider can temporarily remove an otherwise valid camera ID.
                val shouldReconnect = (error is CameraAccessException && error.canReconnect()) ||
                    (opening && error is IllegalArgumentException)
                opening = false
                fail("Камера не открылась", shouldReconnect)
            }
        }
    }

    private fun nextImageReader(): ImageReader? {
        while (stillOutputs.hasNext()) {
            val output = stillOutputs.next()
            val reader = try {
                ImageReader.newInstance(output.size.width, output.size.height, output.format, 2)
            } catch (_: RuntimeException) {
                // The runtime can reject a still size advertised by the camera.
                continue
            }
            try {
                reader.setOnImageAvailableListener(::takeImage, handler)
                return reader
            } catch (_: RuntimeException) {
                reader.close()
            }
        }
        return null
    }

    private val stateCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            opening = false
            device = camera
            if (closed.get()) {
                closeDevice()
            } else {
                configure(camera)
            }
        }

        override fun onDisconnected(camera: CameraDevice) {
            opening = false
            device = camera
            fail("Камера недоступна", shouldReconnect = true)
            closeDevice()
        }

        override fun onError(camera: CameraDevice, error: Int) {
            opening = false
            device = camera
            fail("Камера не открылась", shouldReconnect = error != ERROR_CAMERA_DISABLED)
            closeDevice()
        }

        override fun onClosed(camera: CameraDevice) = release()
    }

    @Suppress("DEPRECATION")
    private fun configure(camera: CameraDevice) {
        val reader = requireNotNull(imageReader)
        val outputs = listOf(requireNotNull(previewSurface), reader.surface)
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(configured: CameraCaptureSession) {
                if (closed.get() || imageReader !== reader) {
                    configured.close()
                    return
                }
                session = configured
                try {
                    repeatPreview(camera, configured)
                    ready(true)
                } catch (error: Exception) {
                    fail("Видоискатель недоступен", error is CameraAccessException && error.canReconnect())
                }
            }

            override fun onConfigureFailed(configured: CameraCaptureSession) {
                configured.close()
                if (imageReader === reader) retryConfiguration(camera)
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
        } catch (_: IllegalArgumentException) {
            retryConfiguration(camera)
        } catch (error: Exception) {
            fail("Объектив недоступен", error is CameraAccessException && error.canReconnect())
        }
    }

    private fun retryConfiguration(camera: CameraDevice) {
        if (closed.get()) return
        val replacement = nextImageReader()
        if (replacement == null) {
            fail("Объектив недоступен")
            return
        }
        imageReader?.close()
        imageReader = replacement
        configure(camera)
    }

    private fun previewRequest(camera: CameraDevice, focusTrigger: Int? = null): CaptureRequest =
        camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(requireNotNull(previewSurface))
            configureFocusAndLight()
            focusTrigger?.let { set(CaptureRequest.CONTROL_AF_TRIGGER, it) }
        }.build()

    private fun repeatPreview(camera: CameraDevice, active: CameraCaptureSession) {
        active.setRepeatingRequest(previewRequest(camera), null, handler)
    }

    private fun CaptureRequest.Builder.configureFocusAndLight() {
        lens.focusMode?.let { set(CaptureRequest.CONTROL_AF_MODE, it) }
        if (lens.flash) set(CaptureRequest.FLASH_MODE, if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
    }

    fun setTorch(enabled: Boolean, onSet: (Boolean) -> Unit) {
        if (!::handler.isInitialized || closed.get()) return
        handler.post {
            val camera = device ?: return@post
            val active = session ?: return@post
            if (!lens.flash || closed.get() || capturing) return@post
            val previous = torch
            torch = enabled
            try {
                repeatPreview(camera, active)
            } catch (_: Exception) {
                torch = previous
                main.post { if (!closed.get()) onError("Подсветка недоступна") }
            }
            val status = torch
            main.post { if (!closed.get()) onSet(status) }
        }
    }

    fun capture(deviceRotation: Int): Boolean {
        if (!::handler.isInitialized || closed.get()) return false
        return handler.post {
            if (closed.get()) return@post
            val camera = device
            val active = session
            if (camera == null || active == null || imageReader == null || capturing) {
                main.post { if (!closed.get()) onCaptureFailed() }
                return@post
            }
            capturing = true
            captureOrientation = (lens.orientation - deviceRotation + 360) % 360
            val generation = ++captureGeneration
            ready(false)
            waitingForMetering = true
            handler.postDelayed(meteringTimeout, METERING_TIMEOUT_MS)
            try {
                active.setRepeatingRequest(previewRequest(camera), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult,
                    ) {
                        if (!waitingForMetering || closed.get() || generation != captureGeneration) return
                        val metering = physicalResult(result) ?: result
                        val focus = metering.get(CaptureResult.CONTROL_AF_STATE)
                        val exposure = metering.get(CaptureResult.CONTROL_AE_STATE)
                        if (!focusTriggered && shouldTriggerCaptureFocus(lens.focusMode, focus)) {
                            focusTriggered = true
                            runCatching {
                                active.capture(previewRequest(camera, CaptureRequest.CONTROL_AF_TRIGGER_START), this, handler)
                            }
                        } else if (captureMeteringSettled(lens.focusMode, focusTriggered, focus, exposure)) {
                            finishMetering()
                        }
                    }
                }, handler)
            } catch (_: Exception) {
                finishMetering()
            }
        }
    }

    private fun finishMetering() {
        if (!waitingForMetering || closed.get()) return
        waitingForMetering = false
        handler.removeCallbacks(meteringTimeout)
        val camera = device ?: return reportCaptureError()
        val active = session ?: return reportCaptureError()
        val reader = imageReader ?: return reportCaptureError()
        val generation = captureGeneration
        awaitingPhysicalTimestamp = lens.physicalId != null
        try {
            repeatPreview(camera, active)
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                configureFocusAndLight()
                if (reader.imageFormat == ImageFormat.JPEG) {
                    set(CaptureRequest.JPEG_ORIENTATION, captureOrientation)
                    set(CaptureRequest.JPEG_QUALITY, CAMERA_JPEG_QUALITY.toByte())
                }
            }
            active.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureStarted(
                    session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long,
                ) {
                    if (!capturing || closed.get() || generation != captureGeneration) return
                    captureTimestamp = timestamp
                    tryEarlyImage()
                    if (capturing) waitForPhoto()
                }

                override fun onCaptureCompleted(
                    session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult,
                ) {
                    if (!capturing || closed.get() || generation != captureGeneration) return
                    if (captureTimestamp == null) captureTimestamp = result.get(CaptureResult.SENSOR_TIMESTAMP)
                    markResult(physicalResult(result)?.get(CaptureResult.SENSOR_TIMESTAMP))
                    // A completed capture result can precede the JPEG encoder's output.
                    if (capturing) waitForPhoto()
                }

                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    if (capturing && generation == captureGeneration) {
                        if (failure.wasImageCaptured()) waitForPhoto() else reportCaptureError()
                    }
                }
            }, handler)
            waitForPhoto(CAPTURE_START_TIMEOUT_MS)
        } catch (_: Exception) {
            reportCaptureError()
        }
    }

    private fun takeImage(reader: ImageReader) {
        if (closed.get() || reader !== imageReader) return
        try {
            val image = reader.acquireNextImage() ?: return
            matchImage(image)
        } catch (_: Exception) {
            reportCaptureError()
        }
    }

    @Suppress("DEPRECATION")
    private fun physicalResult(result: TotalCaptureResult): CaptureResult? {
        val id = lens.physicalId ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return result.physicalCameraResults[id]
    }

    private fun markResult(timestamp: Long?) {
        physicalTimestamp = timestamp
        awaitingPhysicalTimestamp = false
        tryEarlyImage()
    }

    private fun tryEarlyImage() {
        val image = earlyImage ?: return
        earlyImage = null
        matchImage(image)
    }

    private fun matchImage(image: Image) {
        if (!capturing || waitingForMetering || closed.get()) {
            image.close()
            return
        }
        val timestamp = try {
            image.timestamp
        } catch (_: IllegalStateException) {
            image.close()
            reportCaptureError()
            return
        }
        when {
            timestamp == captureTimestamp || timestamp == physicalTimestamp -> acceptImage(image)
            captureTimestamp == null || awaitingPhysicalTimestamp -> {
                // JPEG delivery and capture callbacks are queued independently.
                earlyImage?.close()
                earlyImage = image
            }
            else -> image.close()
        }
    }

    private fun acceptImage(image: Image) {
        try {
            image.use {
                if (closed.get()) return
                val photo = File.createTempFile("sky-capture-", ".jpg", application.cacheDir)
                try {
                    image.writeCameraJpeg(photo, captureOrientation)
                    clearCapture()
                    main.post {
                        if (closed.get()) photo.delete()
                        else {
                            onPhoto(photo)
                            onReady(true)
                        }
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
        if (!capturing || closed.get()) return
        clearCapture()
        ready(true)
        main.post {
            if (!closed.get()) {
                onCaptureFailed()
                onError("Снимок не получен")
            }
        }
    }

    private fun clearCapture() {
        handler.removeCallbacks(captureTimeout)
        handler.removeCallbacks(meteringTimeout)
        waitingForMetering = false
        if (focusTriggered) {
            focusTriggered = false
            val camera = device
            val active = session
            if (!closed.get() && camera != null && active != null) {
                runCatching {
                    active.capture(previewRequest(camera, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL), null, handler)
                }
            }
        }
        capturing = false
        captureTimestamp = null
        physicalTimestamp = null
        awaitingPhysicalTimestamp = false
        earlyImage?.close()
        earlyImage = null
    }

    private fun waitForPhoto(timeout: Long = CAPTURE_OUTPUT_TIMEOUT_MS) {
        handler.removeCallbacks(captureTimeout)
        handler.postDelayed(captureTimeout, timeout)
    }

    private fun ready(value: Boolean) {
        main.post { if (!closed.get()) onReady(value) }
    }

    private fun fail(text: String, shouldReconnect: Boolean = false) {
        if (close()) {
            reconnect = shouldReconnect
            main.post {
                onReady(false)
                onError(text)
            }
        }
    }

    fun abandon() = onStopped(false)

    fun close(): Boolean {
        if (!closed.compareAndSet(false, true)) return false
        handler.post(::closeDevice)
        return true
    }

    private fun closeDevice() {
        if (opening || deviceClosing || released) return
        session?.close()
        val camera = device
        if (camera == null) {
            release()
        } else {
            deviceClosing = true
            camera.close()
        }
    }

    private fun release() {
        if (released) return
        released = true
        closed.set(true)
        clearCapture()
        imageReader?.close()
        previewSurface?.release()
        thread.quitSafely()
        main.post {
            if (releaseTextureAfterClose) texture.release()
            onStopped(reconnect)
            CameraQueue.closed(this)
        }
    }
}
