package com.mss9ln.sky

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
internal enum class PreviewRole {
    MAIN, THUMBNAIL;

    // A row of thumbnails must leave a worker free for the selected page.
    val dispatcher = Dispatchers.IO.limitedParallelism(1)
}

internal class EditorRasterCache(limit: Int = 12 * 1024 * 1024) {
    private val cache = object : LruCache<Triple<File, Page, Int>, Bitmap>(limit) {
        override fun sizeOf(key: Triple<File, Page, Int>, value: Bitmap): Int = value.allocationByteCount
    }

    fun get(file: File, page: Page, edge: Int): Bitmap? = cache.get(Triple(file, page, edge))

    fun put(file: File, page: Page, edge: Int, bitmap: Bitmap) {
        if (bitmap.allocationByteCount <= cache.maxSize()) cache.put(Triple(file, page, edge), bitmap)
    }
}

private suspend fun PreviewRole.decodeBitmap(create: suspend () -> Bitmap): Bitmap {
    var pending: Bitmap? = null
    try {
        return withContext(dispatcher) { create().also { pending = it } }
            .also { pending = null }
    } finally {
        // A canceled dispatcher handoff can drop a decoded raster before Compose receives it.
        pending?.recycle()
    }
}

@Composable
internal fun pageBitmap(
    file: File,
    page: Page,
    edge: Int,
    role: PreviewRole = PreviewRole.MAIN,
    rasters: EditorRasterCache? = null,
): State<Result<Bitmap>?> {
    val host = LocalContext.current
    val rasterPage = remember(page) {
        page.copy(id = "", filter = PageFilter.ORIGINAL, tones = ToneAdjustments.Neutral, paperSize = null)
    }
    return key(file, rasterPage) {
        val cached = remember(edge, rasters) { rasters?.get(file, rasterPage, edge) }
        produceState<Result<Bitmap>?>(cached?.let { Result.success(it) }, edge, host, role, rasters) {
            if (cached != null) {
                value = Result.success(cached)
                return@produceState
            }
            val render = try {
                Result.success(role.decodeBitmap {
                    val context = currentCoroutineContext()
                    // Resolving cacheDir can touch disk. Only PDF rendering uses it.
                    val cache = if (rasterPage.pdfIndex != null) host.cacheDir else null
                    PageImages.render(
                        file, rasterPage, edge, pdfCache = cache, detailedPreview = true, checkpoint = context::ensureActive,
                    ).also(Bitmap::prepareToDraw)
                })
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
            render.getOrNull()?.let { rasters?.put(file, rasterPage, edge, it) }
            if (render.isSuccess || value?.isSuccess != true) value = render
        }
    }
}

@Composable
internal fun PreviewImage(
    file: File,
    page: Page,
    edge: Int,
    modifier: Modifier,
    role: PreviewRole = PreviewRole.MAIN,
    rasters: EditorRasterCache? = null,
) {
    val frame = previewFrame(file, page, edge, role = role, rasters = rasters)?.getOrNull() ?: return
    DrawPreviewFrame(frame, modifier)
}

internal data class PreviewFrame(
    val pageId: String,
    val image: Bitmap,
    val color: ColorFilter?,
    val crop: Crop,
    val marks: List<PageMark>,
)

@Composable
internal fun previewFrame(
    file: File,
    page: Page,
    edge: Int,
    original: Boolean = false,
    beforeCleanup: Bitmap? = null,
    role: PreviewRole = PreviewRole.MAIN,
    rasters: EditorRasterCache? = null,
): Result<PreviewFrame>? {
    val rasterPage = remember(page) { if (page.marks.isEmpty()) page else page.copy(marks = emptyList()) }
    val result by pageBitmap(file, rasterPage, edge, role, rasters)
    val bitmap = result?.getOrNull() ?: return result?.exceptionOrNull()?.let { Result.failure(it) }
    val mono = if (page.filter == PageFilter.MONO) key(bitmap) {
        produceState<Bitmap?>(null, role) {
            value = try {
                role.decodeBitmap {
                    val context = currentCoroutineContext()
                    PageImages.monochrome(bitmap, whiteBackground = false, checkpoint = context::ensureActive)
                        .also(Bitmap::prepareToDraw)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }.value
    } else null
    val filter = if (mono != null) PageFilter.ORIGINAL else page.filter
    val baseColor = remember(bitmap, filter) { PageImages.filterBaseMatrix(bitmap, filter) }
    val color = remember(baseColor, page.tones, original) {
        if (original) null else page.tones.applyTo(baseColor)?.let { ColorFilter.colorMatrix(ColorMatrix(it)) }
    }
    val displayed = if (original) beforeCleanup ?: bitmap else mono ?: bitmap
    val marks = if (original) emptyList() else page.marks
    return remember(page.id, displayed, color, page.crop, marks) {
        Result.success(PreviewFrame(page.id, displayed, color, page.crop, marks))
    }
}

@Composable
internal fun DrawPreviewFrame(frame: PreviewFrame, modifier: Modifier) {
    val contentModifier = if (frame.marks.isEmpty()) modifier else modifier.drawWithContent {
        drawContent()
        val scale = minOf(size.width / frame.image.width, size.height / frame.image.height)
        val width = frame.image.width * scale
        val height = frame.image.height * scale
        drawIntoCanvas { surface ->
            val canvas = surface.nativeCanvas
            val state = canvas.save()
            try {
                canvas.translate((size.width - width) / 2f, (size.height - height) / 2f)
                canvas.clipRect(0f, 0f, width, height)
                drawPageMarks(canvas, frame.marks, frame.crop, width, height)
            } finally {
                canvas.restoreToCount(state)
            }
        }
    }
    val image = remember(frame.image) { frame.image.asImageBitmap() }
    Image(
        image, contentDescription = null, modifier = contentModifier,
        contentScale = ContentScale.Fit, colorFilter = frame.color,
    )
}
