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
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream

internal enum class ExportFormat(val extension: String, val mime: String, val label: String) {
    PDF("pdf", "application/pdf", "PDF"),
    PNG("png", "image/png", "PNG"),
    JPEG("jpg", "image/jpeg", "JPEG"),
}

internal class DocumentExporter(private val store: DocumentStore, private val cacheDir: File) {
    fun save(resolver: ContentResolver, uri: Uri, pages: List<Page>, format: ExportFormat, edge: Int) {
        withTemporaryFile { file ->
            if (format == ExportFormat.PDF) writePdf(pages, edge, file)
            else file.outputStream().use { writeImage(pages.single(), format, edge, it) }
            val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Файл недоступен")
            output.use { stream -> file.inputStream().use { it.copyTo(stream) } }
        }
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
            created.forEach { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
            throw error
        }
    }

    fun share(pages: List<Page>, edge: Int): File = preparePdf(pages, edge, "shared")

    fun upload(pages: List<Page>, edge: Int): File = preparePdf(pages, edge, "cloud")

    private fun preparePdf(pages: List<Page>, edge: Int, directory: String): File {
        val shared = File(cacheDir, directory).apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        shared.listFiles()?.filter { it.lastModified() < cutoff }?.forEach(File::delete)
        val output = File.createTempFile("Sky-", ".pdf", shared)
        try {
            writePdf(pages, edge, output)
            return output
        } catch (error: Exception) {
            output.delete()
            throw error
        }
    }

    private fun writePdf(pages: List<Page>, edge: Int, file: File) {
        require(pages.isNotEmpty())
        PDDocument(scratchMemory()).use { output ->
            OriginalPdf(output).use { original ->
                for (page in pages) {
                    if (page.preservesPdf) original.copyPage(store.source(page), page)
                    else {
                        original.close()
                        writeBitmapPage(output, page, edge)
                    }
                }
            }
            output.save(file)
        }
    }

    private fun scratchMemory() = MemoryUsageSetting.setupTempFileOnly().setTempDir(cacheDir)

    private inner class OriginalPdf(private val output: PDDocument) : Closeable {
        private var document: PDDocument? = null
        private var source: File? = null
        private var cloner: PDFCloneUtility? = null

        fun copyPage(file: File, edit: Page) {
            if (source != file) {
                close()
                document = PDDocument.load(file, scratchMemory())
                source = file
                cloner = PDFCloneUtility(output)
            }
            val page = requireNotNull(document).getPage(requireNotNull(edit.pdfIndex))
            val content = PDPage(page.mediaBox).apply {
                cropBox = page.cropBox
                rotation = ((page.rotation + edit.turns * 90) % 360 + 360) % 360
                setContents(page.contentStreams.asSequence().toList())
            }
            val imported = output.importPage(content)
            page.resources?.let { resources ->
                imported.resources = PDResources(requireNotNull(cloner).cloneForNewDocument(resources) as COSDictionary)
            }
        }

        override fun close() {
            document?.close()
            document = null
            source = null
            cloner = null
        }
    }

    private fun writeBitmapPage(output: PDDocument, source: Page, edge: Int) {
        val image = PageImages.render(store.source(source), source, edge, applyFilter = true)
        try {
            val scale = 842f / maxOf(image.width, image.height)
            val bounds = PDRectangle(image.width * scale, image.height * scale)
            val page = PDPage(bounds)
            output.addPage(page)
            val jpeg = JPEGFactory.createFromImage(output, image, 0.9f)
            PDPageContentStream(output, page).use { stream ->
                stream.drawImage(jpeg, 0f, 0f, bounds.width, bounds.height)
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
        val file = File.createTempFile("sky-export-", ".tmp", cacheDir)
        try {
            block(file)
        } finally {
            file.delete()
        }
    }
}
