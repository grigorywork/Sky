package com.mss9ln.sky

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.Writer
import java.nio.file.Files

internal enum class ExportFormat(val extension: String, val mime: String, val label: String) {
    PDF("pdf", "application/pdf", "PDF"),
    PNG("png", "image/png", "PNG"),
    JPEG("jpg", "image/jpeg", "JPEG"),
}

internal data class ExportOptions(val edge: Int, val paperSize: PaperSize, val searchable: Boolean)

internal class DocumentExporter(private val store: DocumentStore, private val cacheDir: File, private val ocr: OfflineOcr) {
    fun save(resolver: ContentResolver, uri: Uri, pages: List<Page>, format: ExportFormat, options: ExportOptions) {
        try {
            withTemporaryFile { file ->
                if (format == ExportFormat.PDF) writePdf(pages, options, file)
                else file.outputStream().use { writeImage(pages.single(), format, options.edge, it) }
                val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Файл недоступен")
                output.use { stream -> file.inputStream().use { it.copyTo(stream) } }
            }
        } catch (error: Exception) {
            removeNewDocument(resolver, uri)
            throw error
        }
    }

    fun removeNewDocument(resolver: ContentResolver, uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(resolver, uri) }
    }

    fun saveImages(resolver: ContentResolver, tree: Uri, pages: List<Page>, format: ExportFormat, edge: Int) {
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val created = mutableListOf<Uri>()
        val width = pages.size.toString().length.coerceAtLeast(2)
        try {
            pages.forEachIndexed { index, page ->
                val number = (index + 1).toString().padStart(width, '0')
                val name = "Sky_" + number + "." + format.extension
                val file = DocumentsContract.createDocument(resolver, folder, format.mime, name)
                    ?: throw IOException("Папка недоступна")
                created.add(file)
                val output = resolver.openOutputStream(file, "wt") ?: throw IOException("Файл недоступен")
                output.use { writeImage(page, format, edge, it) }
            }
        } catch (error: Exception) {
            created.forEach { removeNewDocument(resolver, it) }
            throw error
        }
    }

    fun share(pages: List<Page>, options: ExportOptions, name: String): File =
        preparePdf(pages, options, SHARED, requireNotNull(pdfFileName(name)))

    fun upload(pages: List<Page>, options: ExportOptions): File = preparePdf(pages, options, CLOUD)

    fun clearCache(): Boolean {
        val exports = listOf(SHARED, CLOUD).flatMap { File(cacheDir, it).listFiles().orEmpty().toList() }
        val staging = cacheDir.listFiles().orEmpty().filter {
            it.name.startsWith(EXPORT_TEMP) || it.name.startsWith("sky-capture-") ||
                (it.name.startsWith("PDFBox") && it.extension == "tmp")
        }
        var removed = false
        var failed = false
        val entries = exports + staging.filter(File::isFile)
        for (file in entries) {
            if (file.deleteRecursively()) removed = true
            else if (file.exists()) failed = true
        }
        if (failed) throw IOException("Временные файлы не удалены")
        return removed
    }

    private fun preparePdf(pages: List<Page>, options: ExportOptions, directory: String, name: String? = null): File {
        val shared = File(cacheDir, directory).apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        shared.listFiles()?.filter { it.lastModified() < cutoff }?.forEach(File::deleteRecursively)
        val session = name?.let { Files.createTempDirectory(shared.toPath(), "send-").toFile() }
        val output = if (session == null) File.createTempFile("Sky-", ".pdf", shared) else File(session, requireNotNull(name))
        try {
            writePdf(pages, options, output)
            return output
        } catch (error: Exception) {
            if (session != null) session.deleteRecursively() else output.delete()
            throw error
        }
    }

    private fun writePdf(pages: List<Page>, options: ExportOptions, file: File) {
        require(pages.isNotEmpty())
        PDDocument(scratchMemory()).use { output ->
            var textLayer: TextLayer? = null
            try {
                OriginalPdf(output).use { original ->
                    for (page in pages) {
                        val source = store.source(page)
                        if (page.preservesPdf && (!options.searchable || original.hasText(source, page))) {
                            original.copyPage(source, page)
                        } else {
                            val inherited = if (page.pdfIndex != null && page.paperSize == null) {
                                original.dimensions(source, page)
                            } else null
                            original.close()
                            if (options.searchable && textLayer == null) textLayer = ocr.open(output)
                            writeBitmapPage(output, page, options, inherited, textLayer)
                        }
                    }
                }
                output.save(file)
            } finally {
                textLayer?.close()
            }
        }
    }

    private fun scratchMemory() = MemoryUsageSetting.setupTempFileOnly().setTempDir(cacheDir)

    private inner class OriginalPdf(private val output: PDDocument) : Closeable {
        private var document: PDDocument? = null
        private var source: File? = null
        private var cloner: PDFCloneUtility? = null
        private val searchablePages = mutableMapOf<File, Set<Int>>()

        private fun readPage(file: File, edit: Page): PDPage {
            if (source != file) {
                close()
                document = PDDocument.load(file, scratchMemory())
                source = file
                cloner = PDFCloneUtility(output)
            }
            return requireNotNull(document).getPage(requireNotNull(edit.pdfIndex))
        }

        fun dimensions(file: File, edit: Page): PaperBounds {
            val page = readPage(file, edit)
            val box = page.cropBox
            val width = box.width * page.userUnit
            val height = box.height * page.userUnit
            val rotation = page.rotation + edit.turns * 90
            return if (rotation % 180 == 0) PaperBounds(width, height) else PaperBounds(height, width)
        }

        fun hasText(file: File, edit: Page): Boolean {
            val indexes = searchablePages.getOrPut(file) {
                readPage(file, edit)
                val found = mutableSetOf<Int>()
                val stripper = object : PDFTextStripper() {
                    override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
                        if (text.isNotBlank()) found.add(currentPageNo - 1)
                    }
                }
                val discard = object : Writer() {
                    override fun write(buffer: CharArray, offset: Int, length: Int) = Unit
                    override fun flush() = Unit
                    override fun close() = Unit
                }
                stripper.writeText(requireNotNull(document), discard)
                found
            }
            return edit.pdfIndex in indexes
        }

        fun copyPage(file: File, edit: Page) {
            val page = readPage(file, edit)
            val crop = page.cropBox
            val bounds = edit.paperSize?.points(crop.width > crop.height)
            val target = bounds?.let { PDRectangle(it.width, it.height) }
            val content = PDPage(target ?: page.mediaBox).apply {
                cropBox = target ?: crop
                rotation = ((page.rotation + edit.turns * 90) % 360 + 360) % 360
                if (target == null && page.userUnit != 1f) userUnit = page.userUnit
                setContents(page.contentStreams.asSequence().toList())
            }
            val imported = output.importPage(content)
            page.resources?.let { resources ->
                imported.resources = PDResources(requireNotNull(cloner).cloneForNewDocument(resources) as COSDictionary)
            }
            val fit = bounds?.fit(crop.width, crop.height)
            if (fit != null) {
                PDPageContentStream(output, imported, PDPageContentStream.AppendMode.PREPEND, true).use { stream ->
                    stream.transform(Matrix(
                        fit.scale, 0f, 0f, fit.scale,
                        fit.x - crop.lowerLeftX * fit.scale, fit.y - crop.lowerLeftY * fit.scale,
                    ))
                    stream.addRect(crop.lowerLeftX, crop.lowerLeftY, crop.width, crop.height)
                    stream.clip()
                }
            }
            val scale = fit?.scale ?: 1f
            writePageMarks(
                output, imported, edit.marks, PaperBounds(crop.width * scale, crop.height * scale),
                fit?.x ?: crop.lowerLeftX, fit?.y ?: crop.lowerLeftY,
            )
        }

        override fun close() {
            document?.close()
            document = null
            source = null
            cloner = null
        }
    }

    private fun writeBitmapPage(
        output: PDDocument,
        source: Page,
        options: ExportOptions,
        inherited: PaperBounds?,
        textLayer: TextLayer?,
    ) {
        val image = PageImages.render(store.source(source), source, options.edge, applyFilter = true)
        try {
            val bounds = inherited ?: (source.paperSize ?: options.paperSize).points(image.width > image.height)
            val fit = bounds.fit(image.width.toFloat(), image.height.toFloat())
            val page = PDPage(PDRectangle(bounds.width, bounds.height))
            output.addPage(page)
            val jpeg = JPEGFactory.createFromImage(output, image, 0.9f)
            PDPageContentStream(output, page).use { stream ->
                stream.drawImage(jpeg, fit.x, fit.y, image.width * fit.scale, image.height * fit.scale)
                textLayer?.write(stream, image, fit)
            }
        } finally {
            image.recycle()
        }
    }

    private fun writeImage(page: Page, format: ExportFormat, edge: Int, to: OutputStream) {
        val bitmap = PageImages.render(
            store.source(page), page, edge,
            applyFilter = true, whiteBackground = format == ExportFormat.JPEG,
        )
        try {
            val encoding = if (format == ExportFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            if (!bitmap.compress(encoding, 94, to)) throw IOException("Изображение не сохранено")
        } finally {
            bitmap.recycle()
        }
    }

    private inline fun withTemporaryFile(block: (File) -> Unit) {
        val file = File.createTempFile(EXPORT_TEMP, ".tmp", cacheDir)
        try {
            block(file)
        } finally {
            file.delete()
        }
    }

    private companion object {
        const val SHARED = "shared"
        const val CLOUD = "cloud"
        const val EXPORT_TEMP = "sky-export-"
    }
}
