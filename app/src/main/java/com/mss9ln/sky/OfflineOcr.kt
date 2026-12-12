package com.mss9ln.sky

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal class OcrError(message: String) : IOException(message)

internal class OfflineOcr(private val context: Context) {
    private val home = File(context.filesDir, "ocr")
    private val data = File(home, "tessdata")

    fun prepare(checkpoint: () -> Unit) {
        if (!data.isDirectory && !data.mkdirs()) throw OcrError("Модели поиска недоступны")
        for (model in MODELS) {
            checkpoint()
            val name = model.language + ".traineddata"
            val destination = File(data, name)
            if (destination.isFile && destination.canRead() && destination.length() == model.bytes &&
                destination.digest(checkpoint) == model.sha256
            ) continue
            val pending = File(data, "$name.part")
            try {
                copyModel(name, pending, checkpoint)
                if (pending.length() != model.bytes || pending.digest(checkpoint) != model.sha256) {
                    throw OcrError("Модель поиска повреждена")
                }
                Files.move(pending.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                pending.delete()
            }
        }
    }

    fun open(pdf: PDDocument, checkpoint: () -> Unit = {}): TextLayer {
        val font = context.assets.open("ocr/DejaVuSans.ttf").use { PDType0Font.load(pdf, it, true) }
        return TextLayer(engine(checkpoint), font)
    }

    fun readText(image: Bitmap, checkpoint: () -> Unit): String {
        val engine = engine(checkpoint)
        return try {
            engine.setImage(image)
            engine.getUTF8Text().orEmpty().trim().also { checkpoint() }
        } finally {
            engine.recycle()
        }
    }

    private fun engine(checkpoint: () -> Unit): TessBaseAPI {
        prepare(checkpoint)
        checkpoint()
        val engine = try {
            TessBaseAPI()
        } catch (_: LinkageError) {
            throw OcrError("Поиск текста недоступен на устройстве")
        }
        try {
            if (!engine.init(home.path, "rus+eng")) throw OcrError("Модели поиска недоступны")
            checkpoint()
            engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            return engine
        } catch (error: Exception) {
            engine.recycle()
            throw error
        }
    }

    private fun copyModel(name: String, target: File, checkpoint: () -> Unit) {
        context.assets.open("ocr/tessdata/$name").use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkpoint()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
    }

    private fun File.digest(checkpoint: () -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                checkpoint()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private data class Model(val language: String, val bytes: Long, val sha256: String)

    private companion object {
        val MODELS = listOf(
            Model("rus", 3_861_738, "e16e5e036cce1d9ec2b00063cf8b54472625b9e14d893a169e2b0dedeb4df225"),
            Model("eng", 4_113_088, "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2"),
        )
    }
}

internal class TextLayer(
    private val engine: TessBaseAPI,
    private val font: PDType0Font,
) : Closeable {
    private data class Word(val text: String, val bounds: IntArray)

    fun write(stream: PDPageContentStream, image: Bitmap, placement: PaperPlacement) {
        val words = read(image)
        if (words.isEmpty()) return
        stream.beginText()
        try {
            stream.setRenderingMode(RenderingMode.NEITHER)
            for (word in words) {
                val (left, top, right, bottom) = word.bounds
                if (bottom <= top || right <= left) continue
                val size = (bottom - top) * placement.scale * .86f
                val advance = try {
                    font.getStringWidth(word.text) * size / 1000f
                } catch (_: IllegalArgumentException) {
                    continue
                }
                if (advance <= 0f) continue
                val x = placement.x + left * placement.scale
                val y = placement.y + (image.height - bottom) * placement.scale
                stream.setFont(font, size)
                stream.setTextMatrix(Matrix.getTranslateInstance(x, y))
                stream.setHorizontalScaling((100f * (right - left) * placement.scale / advance).coerceIn(10f, 1000f))
                stream.showText(word.text)
            }
        } finally {
            stream.endText()
        }
    }

    private fun read(image: Bitmap): List<Word> {
        engine.setImage(image)
        try {
            if (engine.getUTF8Text().isNullOrBlank()) return emptyList()
            val iterator = engine.resultIterator ?: return emptyList()
            val level = TessBaseAPI.PageIteratorLevel.RIL_WORD
            return try {
                buildList {
                    iterator.begin()
                    do {
                        val value = iterator.getUTF8Text(level)?.trim().orEmpty()
                        val position = iterator.getBoundingBox(level)
                        if (value.isNotEmpty() && position != null && position.size == 4) add(Word(value, position))
                    } while (iterator.next(level))
                }
            } finally {
                iterator.delete()
            }
        } finally {
            engine.clear()
        }
    }

    override fun close() = engine.recycle()
}
