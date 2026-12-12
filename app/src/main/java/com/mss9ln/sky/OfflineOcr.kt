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
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal class OcrError(message: String) : IOException(message)

internal class OfflineOcr(private val context: Context) {
    private val home = File(context.filesDir, "ocr")
    private val data = File(home, "tessdata")

    fun prepare(checkpoint: () -> Unit) {
        if (!data.isDirectory && !data.mkdirs()) throw OcrError("Модели поиска недоступны")
        for (model in MODELS) {
            checkpoint()
            val destination = File(data, model.language + ".traineddata")
            if (destination.isFile && destination.length() <= MODEL_LIMIT && destination.digest() == model.sha256) continue
            val pending = File.createTempFile(model.language, ".part", data)
            try {
                download(model, pending, checkpoint)
                if (pending.digest() != model.sha256) throw OcrError("Модель поиска повреждена")
                Files.move(pending.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                pending.delete()
            }
        }
    }

    fun open(pdf: PDDocument): TextLayer {
        val font = context.assets.open("ocr/DejaVuSans.ttf").use { PDType0Font.load(pdf, it, true) }
        val engine = try {
            TessBaseAPI()
        } catch (_: LinkageError) {
            throw OcrError("Поиск текста недоступен на устройстве")
        }
        try {
            if (!engine.init(home.path, "rus+eng")) throw OcrError("Загрузите модели поиска в настройках PDF")
            engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            return TextLayer(engine, font)
        } catch (error: Exception) {
            engine.recycle()
            throw error
        }
    }

    private fun download(model: Model, target: File, checkpoint: () -> Unit) {
        val connection = URL(MODELS_BASE + model.language + ".traineddata").openConnection() as HttpsURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 12_000
        connection.readTimeout = 20_000
        try {
            if (connection.responseCode != 200 || connection.contentLengthLong > MODEL_LIMIT) {
                throw OcrError("Модель поиска не загрузилась")
            }
            connection.inputStream.buffered().use { input ->
                target.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        checkpoint()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MODEL_LIMIT) throw OcrError("Модель поиска слишком большая")
                        output.write(buffer, 0, count)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun File.digest(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private data class Model(val language: String, val sha256: String)

    private companion object {
        const val MODELS_BASE = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/"
        const val MODEL_LIMIT = 6L * 1024L * 1024L
        val MODELS = listOf(
            Model("rus", "e16e5e036cce1d9ec2b00063cf8b54472625b9e14d893a169e2b0dedeb4df225"),
            Model("eng", "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2"),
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
