package com.mss9ln.sky

import android.graphics.Bitmap
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
private val PreviewDispatcher = Dispatchers.IO.limitedParallelism(2)

@Composable
internal fun pageBitmap(file: File, page: Page, edge: Int): State<Result<Bitmap>?> {
    val cache = LocalContext.current.cacheDir
    return key(file, page.pdfIndex, page.turns, page.crop, page.region, page.perspective, page.spots, page.bookCurve, page.marks) {
        produceState<Result<Bitmap>?>(null, edge, cache) {
            val render = withContext(PreviewDispatcher) {
                try {
                    val context = currentCoroutineContext()
                    Result.success(PageImages.render(
                        file, page, edge, pdfCache = cache, detailedPreview = true, checkpoint = context::ensureActive,
                    ))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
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
    original: Boolean = false,
    beforeCleanup: Bitmap? = null,
    onImageSize: ((IntSize) -> Unit)? = null,
) {
    val result by pageBitmap(file, if (page.marks.isEmpty()) page else page.copy(marks = emptyList()), edge)
    val bitmap = result?.getOrNull()
    val mono by key(bitmap, page.filter) {
        produceState<Bitmap?>(null) {
            if (bitmap == null || page.filter != PageFilter.MONO) return@produceState
            value = withContext(PreviewDispatcher) {
                val context = currentCoroutineContext()
                try {
                    PageImages.monochrome(bitmap, whiteBackground = false, checkpoint = context::ensureActive)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
    val previewModifier = if (edge >= 480) {
        val opacity by animateFloatAsState(
            if (bitmap != null) 1f else 0f, tween(180, easing = FastOutSlowInEasing), label = "Page preview",
        )
        modifier.graphicsLayer { alpha = opacity }
    } else modifier
    if (bitmap != null) {
        if (onImageSize != null) SideEffect { onImageSize(IntSize(bitmap.width, bitmap.height)) }
        val color = remember(bitmap, mono, page.filter, page.tones) {
            PageImages.filterMatrix(bitmap, if (mono != null) PageFilter.ORIGINAL else page.filter, page.tones)?.let {
                ColorFilter.colorMatrix(ColorMatrix(it))
            }
        }
        val contentModifier = if (original || page.marks.isEmpty()) previewModifier else previewModifier.drawWithContent {
            drawContent()
            val scale = minOf(size.width / bitmap.width, size.height / bitmap.height)
            val width = bitmap.width * scale
            val height = bitmap.height * scale
            drawIntoCanvas { surface ->
                val canvas = surface.nativeCanvas
                val state = canvas.save()
                try {
                    canvas.translate((size.width - width) / 2f, (size.height - height) / 2f)
                    canvas.clipRect(0f, 0f, width, height)
                    drawPageMarks(canvas, page.marks, page.crop, width, height)
                } finally {
                    canvas.restoreToCount(state)
                }
            }
        }
        val displayed = if (original) beforeCleanup ?: bitmap else mono ?: bitmap
        Image(
            displayed.asImageBitmap(), contentDescription = null, modifier = contentModifier,
            contentScale = ContentScale.Fit, colorFilter = if (original) null else color,
        )
    } else if (result?.isFailure == true && edge >= 480) {
        Box(modifier, contentAlignment = Alignment.Center) { Text("Страница не открылась") }
    }
}
