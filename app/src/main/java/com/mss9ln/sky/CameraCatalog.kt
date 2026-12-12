package com.mss9ln.sky

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

internal data class Lens(
    val cameraId: String,
    val physicalId: String?,
    val facing: Int,
    val orientation: Int,
    val sensorFocal: Float?,
    val focusDiopters: Float?,
    val preview: Size,
    val jpeg: Size,
    val smallerJpeg: Size?,
    val autofocus: Boolean,
    val flash: Boolean,
    val title: String = "",
) {
    val id get() = if (physicalId == null) cameraId else cameraId + "/" + physicalId
    val isFront get() = facing == CameraCharacteristics.LENS_FACING_FRONT
}

internal fun Context.hasCameraPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

internal fun List<Lens>.preferredLens(id: String?): Lens? =
    firstOrNull { it.id == id }
        ?: firstOrNull { it.facing == CameraCharacteristics.LENS_FACING_BACK && it.physicalId == null }
        ?: firstOrNull { !it.isFront }
        ?: firstOrNull()

@Composable
internal fun availableCameraLenses(allowed: Boolean): State<List<Lens>?> {
    val context = LocalContext.current
    return produceState(null, context, allowed) {
        value = if (allowed) withContext(Dispatchers.IO) {
            runCatching { CameraCatalog.read(context) }.getOrDefault(emptyList())
        } else null
    }
}

internal object CameraCatalog {
    fun read(context: Context): List<Lens> {
        val manager = context.getSystemService(CameraManager::class.java)
        val topLevel = manager.cameraIdList.toList()
        val logical = topLevel.mapNotNull { id -> read(manager, id, null) }
        val main = logical.firstOrNull { it.facing == CameraCharacteristics.LENS_FACING_BACK }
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
                    read(manager, parent.cameraId, physicalId)
                }
            }
        } else {
            emptyList()
        }
        val reference = main?.sensorFocal
        val candidates = logical + physical
        val macro = candidates.filter { lens ->
            lens.id != main?.id && lens.facing == CameraCharacteristics.LENS_FACING_BACK &&
                (lens.focusDiopters ?: 0f) >= maxOf(10f, (main?.focusDiopters ?: 0f) * 1.4f)
        }.maxByOrNull { it.focusDiopters ?: 0f }
        val named = candidates.mapIndexed { index, lens ->
            val ratio = if (reference != null) lens.sensorFocal?.div(reference) else null
            val title = when {
                lens.id == main?.id -> "1× · Основная"
                lens.id == macro?.id -> "Макро"
                lens.isFront -> "Фронтальная"
                ratio == null -> "Камера " + (index + 1)
                else -> {
                    val zoom = String.format(Locale.forLanguageTag("ru"), "%.1f", ratio).removeSuffix(",0")
                    when {
                        ratio < 0.85f -> zoom + "× · Сверхширокая"
                        ratio > 1.25f -> zoom + "× · Теле"
                        else -> zoom + "× · Камера " + (index + 1)
                    }
                }
            }
            lens.copy(title = title)
        }
        val counts = named.groupingBy(Lens::title).eachCount()
        return named.mapIndexed { index, lens ->
            if (counts.getValue(lens.title) == 1) lens else lens.copy(title = lens.title + " · " + (index + 1))
        }
    }

    private fun read(manager: CameraManager, id: String, physical: String?): Lens? {
        val characteristics = try {
            manager.getCameraCharacteristics(physical ?: id)
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: CameraAccessException) {
            return null
        }
        val capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
        if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE !in capabilities) return null
        val formats = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
        val photos = formats.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        val jpeg = photos.filter { it.pixels <= 12_500_000 }.maxByOrNull { it.pixels }
            ?: photos.minByOrNull { it.pixels } ?: return null
        val smallerJpeg = photos.filter { it.pixels < jpeg.pixels && it.pixels <= 4_500_000 }
            .minWithOrNull(compareBy<Size> { abs(it.aspect - jpeg.aspect) > .03f }.thenByDescending { it.pixels })
        val previews = formats.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        val preview = previews.filter { it.pixels <= 1920 * 1080 }
            .minWithOrNull(compareBy<Size> { abs(it.aspect - jpeg.aspect) }.thenByDescending { it.pixels })
            ?: previews.minByOrNull { it.pixels } ?: return null
        val sensor = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
        val focal = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        return Lens(
            id, physical,
            characteristics.get(CameraCharacteristics.LENS_FACING) ?: return null,
            characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0,
            if (sensor != null && sensor > 0f && focal != null) focal * 36f / sensor else null,
            characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
            preview, jpeg, smallerJpeg,
            characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                ?.contains(android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true,
            characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
        )
    }

    private val Size.aspect get() = width.toFloat() / height
    private val Size.pixels get() = width.toLong() * height
}
