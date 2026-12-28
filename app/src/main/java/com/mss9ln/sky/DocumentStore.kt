package com.mss9ln.sky

import android.content.ContentResolver
import android.net.Uri
import android.system.ErrnoException
import android.system.Os
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.CancellationException

internal class DocumentStore(directory: File) {
    private val sources = File(directory, "sources").apply { mkdirs() }
    private val index = DraftIndex(directory, sources)

    fun source(page: Page): File = File(sources, page.source)

    fun load(): List<Page> {
        val pages = index.load(::decode)
        val retained = pages.mapTo(mutableSetOf(), Page::source)
        val unused = unusedSources(retained)
        if (unused.isNotEmpty() && index.canDiscardUnusedSources(retained)) {
            unused.forEach(File::delete)
        }
        return pages
    }

    private fun decode(bytes: ByteArray): List<Page> {
        val entries = JSONArray(bytes.toString(Charsets.UTF_8))
        return List(entries.length()) { position ->
            val entry = entries.getJSONObject(position)
            val sourceName = entry.getString("source")
            require(isOriginalName(sourceName))
            Page(
                source = sourceName,
                pdfIndex = if (entry.isNull("pdf")) null else entry.getInt("pdf"),
                id = entry.getString("id"),
                turns = entry.getInt("turns"),
                crop = entry.getJSONArray("crop").toCrop(),
                filter = PageFilter.valueOf(entry.getString("filter")),
                region = entry.optJSONArray("region")?.toCrop() ?: Crop.Full,
                paperSize = PaperSize.stored(entry.optString("paperSize")),
                perspective = entry.optJSONArray("perspective")?.let { points ->
                    fun corner(i: Int) = PageCorner(points.getDouble(i).toFloat(), points.getDouble(i + 1).toFloat())
                    PageQuad(corner(0), corner(2), corner(4), corner(6))
                },
                tones = entry.optJSONArray("tones")?.let { ToneAdjustments(it.getInt(0), it.getInt(1)) }
                    ?: ToneAdjustments.Neutral,
                spots = entry.optJSONArray("spots")?.let { items ->
                    List(items.length()) { i ->
                        val point = items.getJSONArray(i)
                        PageSpot(
                            point.getDouble(0).toFloat(), point.getDouble(1).toFloat(),
                            point.getDouble(2).toFloat(), point.getDouble(3).toFloat(), point.getInt(4),
                        )
                    }
                }.orEmpty(),
                bookCurve = entry.optJSONArray("bookCurve")?.let { items ->
                    BookCurve(List(items.length()) { i -> items.getDouble(i).toFloat() })
                },
                marks = entry.optJSONArray("marks")?.let { items ->
                    List(items.length()) { i ->
                        val mark = items.getJSONArray(i)
                        PageMark(
                            MarkTool.valueOf(mark.getString(0)),
                            PageCorner(mark.getDouble(1).toFloat(), mark.getDouble(2).toFloat()),
                            PageCorner(mark.getDouble(3).toFloat(), mark.getDouble(4).toFloat()),
                        )
                    }
                }.orEmpty(),
            )
        }
    }

    fun save(pages: List<Page>, added: List<Page> = emptyList(), keepSources: Set<String> = emptySet()): Boolean {
        val durable = try {
            index.save(encode(pages))
        } catch (error: Exception) {
            added.distinctBy(Page::source).forEach { source(it).delete() }
            throw error
        }
        if (durable) {
            val retain = pages.mapTo(keepSources.toMutableSet(), Page::source)
            unusedSources(retain).forEach(File::delete)
        }
        return durable
    }

    fun discardRetained(names: Set<String>) {
        names.filter(::isOriginalName).forEach { File(sources, it).delete() }
    }

    private fun unusedSources(retained: Set<String>): List<File> = sources.listFiles().orEmpty()
        .filter { it.isFile && isOriginalName(it.name) && it.name !in retained }

    private fun encode(pages: List<Page>): ByteArray {
        val entries = JSONArray()
        pages.forEach { page ->
            entries.put(JSONObject().apply {
                put("source", page.source)
                put("pdf", page.pdfIndex ?: JSONObject.NULL)
                put("id", page.id)
                put("turns", page.turns)
                put("filter", page.filter.name)
                put("crop", page.crop.toJson())
                if (page.region != Crop.Full) put("region", page.region.toJson())
                page.paperSize?.let { put("paperSize", it.name) }
                page.perspective?.let { shape ->
                    put("perspective", JSONArray().apply {
                        shape.corners.forEach { corner ->
                            put(corner.x.toDouble())
                            put(corner.y.toDouble())
                        }
                    })
                }
                if (page.tones != ToneAdjustments.Neutral) {
                    put("tones", JSONArray().put(page.tones.brightness).put(page.tones.contrast))
                }
                if (page.spots.isNotEmpty()) {
                    put("spots", JSONArray().apply {
                        page.spots.forEach { point ->
                            put(JSONArray().put(point.x.toDouble()).put(point.y.toDouble())
                                .put(point.rx.toDouble()).put(point.ry.toDouble()).put(point.color))
                        }
                    })
                }
                page.bookCurve?.let { curve -> put("bookCurve", JSONArray(curve.offsets)) }
                if (page.marks.isNotEmpty()) {
                    put("marks", JSONArray().apply {
                        page.marks.forEach { mark ->
                            put(JSONArray().put(mark.tool.name).put(mark.start.x.toDouble()).put(mark.start.y.toDouble())
                                .put(mark.end.x.toDouble()).put(mark.end.y.toDouble()))
                        }
                    })
                }
            })
        }
        return entries.toString().toByteArray(Charsets.UTF_8)
    }

    fun capture(file: File, book: Boolean): List<Page> {
        val original = newSource()
        try {
            if (!ImageContainer.complete(file, "image/jpeg")) throw ImportError("Снимок записан не полностью")
            if (!moveCapture(file, original)) {
                file.inputStream().use { copyOriginal(it, original) }
            }
            index.syncSources()
            return capturedPages(original.name, book)
        } catch (error: Exception) {
            original.delete()
            throw error
        } finally {
            file.delete()
        }
    }

    private fun moveCapture(file: File, original: File): Boolean = try {
        RandomAccessFile(file, "rw").use { input ->
            val group = Os.stat(sources.path).st_gid
            // A file moved out of cache must have the same storage group as other originals.
            if (Os.fstat(input.fd).st_gid != group) Os.fchown(input.fd, -1, group)
            input.fd.sync()
        }
        file.renameTo(original)
    } catch (_: ErrnoException) {
        false
    } catch (_: IOException) {
        false
    }

    fun import(resolver: ContentResolver, uris: List<Uri>): List<Page> {
        val originals = mutableListOf<File>()
        return try {
            uris.flatMap { uri ->
                if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw ImportError("Файл недоступен")
                val original = newSource()
                originals.add(original)
                val input = resolver.openInputStream(uri) ?: throw ImportError("Файл недоступен")
                input.use { copyOriginal(it, original) }
                when {
                    PageImages.isImage(original) -> listOf(Page(original.name))
                    hasPdfHeader(original) || resolver.declaresPdf(uri) -> readPdf(original)
                    else -> throw ImportError("Фото не открывается")
                }
            }.also { index.syncSources() }
        } catch (error: Exception) {
            originals.forEach(File::delete)
            throw error
        }
    }

    private fun newSource() = File(sources, UUID.randomUUID().toString())

    private fun copyOriginal(input: InputStream, file: File) {
        file.outputStream().use { output ->
            input.copyTo(output)
            output.fd.sync()
        }
    }

    private fun isOriginalName(name: String): Boolean =
        runCatching { UUID.fromString(name).toString() == name }.getOrDefault(false)

    private fun JSONArray.toCrop() = Crop(
        getDouble(0).toFloat(), getDouble(1).toFloat(), getDouble(2).toFloat(), getDouble(3).toFloat(),
    )

    private fun Crop.toJson() = JSONArray(listOf(left, top, right, bottom))

    private fun ContentResolver.declaresPdf(uri: Uri): Boolean = try {
        getType(uri) == "application/pdf"
    } catch (error: CancellationException) {
        throw error
    } catch (_: RuntimeException) {
        // A provider can allow reading the stream but deny access to its metadata.
        false
    }

    private fun hasPdfHeader(file: File): Boolean {
        val header = ByteArray(1024)
        val count = file.inputStream().use { it.read(header) }.coerceAtLeast(0)
        return String(header, 0, count, Charsets.ISO_8859_1).contains("%PDF-")
    }

    private fun readPdf(file: File): List<Page> = try {
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { document ->
            if (document.isEncrypted) throw ImportError("PDF защищён")
            if (document.numberOfPages == 0) throw ImportError("PDF пуст")
            List(document.numberOfPages) { Page(file.name, pdfIndex = it) }
        }
    } catch (error: InvalidPasswordException) {
        throw ImportError("PDF защищён паролем", error)
    } catch (error: IOException) {
        if (error is ImportError) throw error
        throw ImportError("PDF повреждён", error)
    }
}

internal class ImportError(message: String, cause: Throwable? = null) : IOException(message, cause)
