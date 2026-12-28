package com.mss9ln.sky

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

// Include 4208 × 3120 stills without raising the editor's full-frame decoding budget.
private const val MAX_CAPTURE_JPEG_PIXELS = 13_200_000L
// Some cameras offer only a 20 MP regular stream. Never fall back to unbinned 48–200 MP frames.
private const val MAX_ONLY_REGULAR_JPEG_PIXELS = 24_000_000L
private const val MAX_COMPACT_STILL_PIXELS = 4_500_000L
private const val ULTRAWIDE_RATIO = 0.85f
private const val TELEPHOTO_RATIO = 1.25f

internal fun looksLikeMacro(ratio: Float?, focusDiopters: Float?, primaryDiopters: Float?): Boolean {
    if (ratio != null && ratio !in ULTRAWIDE_RATIO..TELEPHOTO_RATIO) return false
    return (focusDiopters ?: 0f) >= maxOf(10f, (primaryDiopters ?: 0f) * 1.4f)
}

internal fun <T> preferredCaptureSizes(
    sizes: List<T>,
    pixels: (T) -> Long,
    highResolution: List<T> = emptyList(),
): List<T> {
    val regular = sizes.filter { pixels(it) in 1..MAX_ONLY_REGULAR_JPEG_PIXELS }
    fun largestAtMost(limit: Long) = regular.filter { pixels(it) <= limit }.maxByOrNull(pixels)
    val preferred = largestAtMost(MAX_CAPTURE_JPEG_PIXELS)
    // Slow high-resolution streams are optional. Always keep the normal output for this camera.
    val high = highResolution.filter { pixels(it) in 1..MAX_CAPTURE_JPEG_PIXELS }
        .maxByOrNull(pixels)?.takeIf { preferred == null || pixels(it) > pixels(preferred) }
    val normal = preferred ?: regular.minByOrNull(pixels) ?: return listOfNotNull(high)
    // Try one output per tier, never every size reported by the HAL.
    val compatible = largestAtMost(minOf(12_500_000L, pixels(normal) - 1))
    val medium = largestAtMost(minOf(8_500_000L, pixels(compatible ?: normal) - 1))
    val compact = largestAtMost(minOf(MAX_COMPACT_STILL_PIXELS, pixels(medium ?: compatible ?: normal) - 1))
    return listOfNotNull(high, normal, compatible, medium, compact)
}

internal fun <T> preferredYuvSize(
    sizes: List<T>, aspect: Float?, width: (T) -> Int, height: (T) -> Int,
): T? {
    fun pixels(size: T) = width(size).toLong() * height(size)
    val valid = sizes.filter {
        width(it) > 0 && height(it) > 0 && width(it) % 2 == 0 && height(it) % 2 == 0 &&
            pixels(it) <= MAX_COMPACT_STILL_PIXELS
    }
    val largest = valid.maxByOrNull(::pixels) ?: return null
    if (aspect == null) return largest
    // Avoid dropping to VGA just because its aspect matches the preview exactly.
    return valid.filter {
        pixels(it) * 4 >= pixels(largest) * 3 && abs(width(it).toFloat() / height(it) - aspect) <= .03f
    }.maxByOrNull(::pixels) ?: largest
}

// Prefer the smallest matching stream that covers the viewport. Keep the highest
// available resolution if all matching streams are smaller than the screen.
internal fun <T> preferredPreview(
    sizes: List<T>, aspect: Float, screenEdge: Int, width: (T) -> Int, height: (T) -> Int,
): T? {
    fun pixels(size: T) = width(size).toLong() * height(size)
    val candidates = sizes.filter { pixels(it) <= 1920 * 1080 }
    return candidates.minWithOrNull(
        compareBy<T> { abs(width(it).toFloat() / height(it) - aspect) }
            .thenBy { maxOf(width(it), height(it)) < screenEdge }
            .thenBy { if (maxOf(width(it), height(it)) >= screenEdge) pixels(it) else -pixels(it) },
    ) ?: sizes.minByOrNull(::pixels)
}

internal data class StillOutput(val format: Int, val size: Size)

internal data class Lens(
    val cameraId: String,
    val physicalId: String?,
    val orientation: Int,
    val sensorFocal: Float?,
    val focusDiopters: Float?,
    val preview: Size,
    val stillOutputs: List<StillOutput>,
    val focusMode: Int?,
    val flash: Boolean,
    val primary: Boolean = false,
    val title: String = "",
) {
    val id get() = if (physicalId == null) cameraId else cameraId + "/" + physicalId
}

internal fun Context.hasCameraPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

internal fun List<Lens>.preferredLens(id: String?): Lens? =
    firstOrNull { it.id == id }
        ?: firstOrNull(Lens::primary)
        ?: firstOrNull()

@Composable
internal fun availableCameraLenses(allowed: Boolean, refresh: Int): State<List<Lens>?> {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val display = context.resources.displayMetrics
    val screenEdge = maxOf(display.widthPixels, display.heightPixels, 640)
    return produceState(null, context, allowed, lifecycle, screenEdge, refresh) {
        if (!allowed) {
            value = null
            return@produceState
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val manager = context.getSystemService(CameraManager::class.java)
            manager.availabilityChanges().first {
                val lenses = withContext(Dispatchers.IO) {
                    runCatching { CameraCatalog.read(manager, screenEdge) }.getOrDefault(emptyList())
                }
                value = lenses
                lenses.isNotEmpty()
            }
        }
    }
}

private fun CameraManager.availabilityChanges() = callbackFlow {
    val callback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            trySend(Unit)
        }
    }
    registerAvailabilityCallback(callback, Handler(Looper.getMainLooper()))
    trySend(Unit)
    awaitClose { unregisterAvailabilityCallback(callback) }
}.conflate().flowOn(Dispatchers.IO)

internal object CameraCatalog {
    fun read(manager: CameraManager, screenEdge: Int): List<Lens> {
        val topLevel = manager.cameraIdList.toList()
        val logical = topLevel.mapNotNull { id -> read(manager, id, null, screenEdge) }
        val main = logical.firstOrNull() ?: return emptyList()
        val physical = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            logical.flatMap { parent ->
                val ids = try {
                    manager.getCameraCharacteristics(parent.cameraId).physicalCameraIds
                } catch (_: CameraAccessException) {
                    emptySet()
                } catch (_: IllegalArgumentException) {
                    emptySet()
                }
                ids.sorted().filterNot(topLevel::contains).mapNotNull { physicalId ->
                    read(manager, parent.cameraId, physicalId, screenEdge)
                }
            }
        } else {
            emptyList()
        }
        fun ratio(lens: Lens) = main.sensorFocal?.let { reference -> lens.sensorFocal?.div(reference) }
        val candidates = logical + physical
        val macro = candidates.filter { lens ->
            lens.id != main.id && looksLikeMacro(ratio(lens), lens.focusDiopters, main.focusDiopters)
        }.maxByOrNull { it.focusDiopters ?: 0f }
        val ordered = candidates.sortedWith(compareBy<Lens> { it.id == macro?.id }.thenBy { it.sensorFocal ?: Float.POSITIVE_INFINITY })
        val named = ordered.mapIndexed { index, lens ->
            val ratio = ratio(lens)
            val title = when {
                lens.id == main.id -> "1× · Основная"
                lens.id == macro?.id -> "Макро"
                ratio == null -> "Камера " + (index + 1)
                else -> {
                    val zoom = String.format(Locale.forLanguageTag("ru"), "%.1f", ratio).removeSuffix(",0")
                    when {
                        ratio < ULTRAWIDE_RATIO -> zoom + "× · Сверхширокая"
                        ratio > TELEPHOTO_RATIO -> zoom + "× · Теле"
                        else -> zoom + "× · Камера " + (index + 1)
                    }
                }
            }
            lens.copy(primary = lens.id == main.id, title = title)
        }
        val counts = named.groupingBy(Lens::title).eachCount()
        return named.mapIndexed { index, lens ->
            if (counts.getValue(lens.title) == 1) lens else lens.copy(title = lens.title + " · " + (index + 1))
        }
    }

    private fun read(manager: CameraManager, id: String, physical: String?, screenEdge: Int): Lens? {
        val characteristics = try {
            manager.getCameraCharacteristics(physical ?: id)
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: CameraAccessException) {
            return null
        }
        if (characteristics.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) return null
        val capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
        if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE !in capabilities) return null
        val formats = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
        val photos = formats.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        val highResolution = try {
            formats.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        } catch (_: RuntimeException) {
            // A broken optional size table must not hide a working regular camera.
            emptyList()
        }
        val jpegSizes = preferredCaptureSizes(photos, { it.pixels }, highResolution)
        val yuv = if (physical != null) preferredYuvSize(
            formats.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty(),
            jpegSizes.firstOrNull()?.aspect, Size::getWidth, Size::getHeight,
        ) else null
        val stillOutputs = buildList {
            jpegSizes.forEach { add(StillOutput(ImageFormat.JPEG, it)) }
            yuv?.let { add(StillOutput(ImageFormat.YUV_420_888, it)) }
        }
        val photo = stillOutputs.firstOrNull()?.size ?: return null
        val previews = formats.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        val preview = preferredPreview(previews, photo.aspect, screenEdge, Size::getWidth, Size::getHeight)
            ?: return null
        val sensor = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
        val focal = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.firstOrNull { it.isFinite() && it > 0f }
        val focusModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
        val focusMode = listOf(
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
            CaptureRequest.CONTROL_AF_MODE_AUTO,
            CaptureRequest.CONTROL_AF_MODE_MACRO,
        ).firstOrNull { focusModes?.contains(it) == true }
        return Lens(
            id, physical,
            characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0,
            if (sensor != null && sensor.isFinite() && sensor > 0f && focal != null) focal * 36f / sensor else null,
            characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
            preview, stillOutputs,
            focusMode,
            characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
        )
    }

    private val Size.aspect get() = width.toFloat() / height
    private val Size.pixels get() = if (width > 0 && height > 0) width.toLong() * height else 0L
}
