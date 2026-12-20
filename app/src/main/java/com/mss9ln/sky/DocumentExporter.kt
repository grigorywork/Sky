package com.mss9ln.sky

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentGroup
import com.tom_roush.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentProperties
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.io.Writer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.BitSet
import java.util.IdentityHashMap

internal enum class ExportFormat(val extension: String, val mime: String, val label: String) {
    PDF("pdf", "application/pdf", "PDF"),
    PNG("png", "image/png", "PNG"),
    JPEG("jpg", "image/jpeg", "JPEG"),
}

internal const val HIGH_EXPORT_EDGE = 2_600
internal const val NORMAL_EXPORT_EDGE = 1_500

internal data class ExportOptions(
    val edge: Int,
    val paperSize: PaperSize,
    val searchable: Boolean,
    val numbered: Boolean = false,
)

internal class ExportConflict : IOException("Файл изменён")

internal class DocumentExporter(private val store: DocumentStore, private val cacheDir: File, private val ocr: OfflineOcr) {
    fun save(
        resolver: ContentResolver,
        uri: Uri,
        pages: List<Page>,
        request: ExportRequest,
        payload: File? = null,
        resume: Boolean = false,
    ) {
        try {
            if (payload == null) {
                withTemporaryFile { file ->
                    prepareFile(file, pages, request)
                    copyToDestination(resolver, uri, file)
                }
            } else {
                if (!payload.isFile) withTemporaryFile(requireNotNull(payload.parentFile)) { temporary ->
                    prepareFile(temporary, pages, request)
                    RandomAccessFile(temporary, "rw").use { it.fd.sync() }
                    Files.move(temporary.toPath(), payload.toPath(), StandardCopyOption.ATOMIC_MOVE)
                }
                if (!resume || destinationNeedsCopy(resolver, uri, payload)) copyToDestination(resolver, uri, payload)
            }
        } catch (error: Exception) {
            if (!resume) removeNewDocument(resolver, uri)
            throw error
        }
    }

    private fun prepareFile(file: File, pages: List<Page>, request: ExportRequest) {
        val (format, _, options) = request
        if (format == ExportFormat.PDF) writePdf(pages, options, file)
        else file.outputStream().use { writeImage(pages.single(), format, options.edge, it) }
    }

    private fun copyToDestination(resolver: ContentResolver, uri: Uri, file: File) {
        val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Файл недоступен")
        output.use { stream -> file.inputStream().use { it.copyTo(stream) } }
    }

    private fun destinationNeedsCopy(resolver: ContentResolver, uri: Uri, file: File): Boolean {
        val target = resolver.openInputStream(uri) ?: throw IOException("Файл недоступен")
        target.use { destination ->
            DataInputStream(file.inputStream().buffered()).use { prepared ->
                val existing = ByteArray(DEFAULT_BUFFER_SIZE)
                val expected = ByteArray(existing.size)
                while (true) {
                    val count = destination.read(existing)
                    if (count < 0) return prepared.read() >= 0
                    try {
                        prepared.readFully(expected, 0, count)
                    } catch (_: EOFException) {
                        throw ExportConflict()
                    }
                    for (index in 0 until count) if (existing[index] != expected[index]) throw ExportConflict()
                }
            }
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

    fun share(pages: List<Page>, options: ExportOptions, name: String): File {
        val filename = requireNotNull(pdfFileName(name))
        val shared = File(cacheDir, SHARED).apply { mkdirs() }
        expiredShares(shared).forEach(File::deleteRecursively)
        val session = Files.createTempDirectory(shared.toPath(), "send-").toFile()
        val output = File(session, filename)
        try {
            writePdf(pages, options, output)
            return output
        } catch (error: Exception) {
            session.deleteRecursively()
            throw error
        }
    }

    fun pageText(page: Page, checkpoint: () -> Unit): String {
        val source = store.source(page)
        val pdfPage = page.pdfIndex
        if (pdfPage != null && page.preservesPdf) {
            val text = PDDocument.load(source, scratchMemory()).use { document ->
                PDFTextStripper().apply {
                    startPage = pdfPage + 1
                    endPage = pdfPage + 1
                }.getText(document).trim()
            }
            if (text.isNotEmpty()) return text
        }
        val image = PageImages.render(source, page, 1650, applyFilter = true, pdfCache = cacheDir, checkpoint = checkpoint)
        return try {
            ocr.readText(image, checkpoint)
        } finally {
            image.recycle()
        }
    }

    fun clearCache(): Boolean {
        val exports = listOf(LEGACY_CLOUD_CACHE, PdfPreviews.DIRECTORY)
            .flatMap { File(cacheDir, it).listFiles().orEmpty().toList() }
        val staging = cacheDir.listFiles().orEmpty().filter {
            it.name.startsWith(EXPORT_TEMP) || it.name.startsWith("sky-capture-") ||
                (it.name.startsWith("PDFBox") && it.extension == "tmp")
        }
        var removed = false
        var failed = false
        val entries = exports + expiredShares(File(cacheDir, SHARED)) + staging.filter(File::isFile)
        for (file in entries) {
            if (file.deleteRecursively()) removed = true
            else if (file.exists()) failed = true
        }
        if (failed) throw IOException("Временные файлы не удалены")
        return removed
    }

    private fun expiredShares(shared: File): List<File> {
        val cutoff = System.currentTimeMillis() - SHARE_RETENTION_MS
        return shared.listFiles().orEmpty().filter { it.lastModified() < cutoff }
    }

    private fun writePdf(pages: List<Page>, options: ExportOptions, file: File, checkpoint: () -> Unit = {}) {
        require(pages.isNotEmpty())
        val nativePages = if (options.searchable) {
            pages.filter(Page::preservesPdf).groupBy(Page::source) { requireNotNull(it.pdfIndex) }
                .mapValues { (_, indexes) -> indexes.toSet() }
        } else emptyMap()
        PDDocument(scratchMemory()).use { output ->
            var textLayer: TextLayer? = null
            try {
                OriginalPdf(output, nativePages).use { original ->
                    for ((index, page) in pages.withIndex()) {
                        checkpoint()
                        val source = store.source(page)
                        val native = page.preservesPdf
                        val layer = if (options.searchable && (!native || !original.hasText(source, page, checkpoint))) {
                            textLayer ?: ocr.open(output, checkpoint).also { textLayer = it }
                        } else null
                        val exported = if (native) {
                            original.copyPage(source, page, options.edge, layer, checkpoint)
                        } else {
                            val inherited = if (page.pdfIndex != null && page.paperSize == null) {
                                original.dimensions(source, page)
                            } else null
                            original.close()
                            writeBitmapPage(output, page, options, inherited, layer, checkpoint)
                        }
                        if (options.numbered) writePdfPageNumber(output, exported, index + 1)
                    }
                }
                checkpoint()
                output.save(file)
                checkpoint()
            } finally {
                textLayer?.close()
            }
        }
    }

    private fun scratchMemory() = MemoryUsageSetting.setupTempFileOnly().setTempDir(cacheDir)

    private inner class OriginalPdf(
        private val output: PDDocument,
        private val nativePages: Map<String, Set<Int>>,
    ) : Closeable {
        private var document: PDDocument? = null
        private var source: File? = null
        private var cloner: ResourceCloner? = null
        private var layersCopied = false
        private val layersBySource = mutableMapOf<File, List<PDOptionalContentGroup>>()
        private val searchablePages = mutableMapOf<File, BitSet>()
        private val bakedPages = mutableSetOf<Int>()

        private fun readPage(file: File, edit: Page): PDPage {
            if (source != file) {
                close()
                document = PDDocument.load(file, scratchMemory())
                source = file
                cloner = ResourceCloner(output)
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

        fun hasText(file: File, edit: Page, checkpoint: () -> Unit): Boolean {
            val indexes = searchablePages.getOrPut(file) {
                readPage(file, edit)
                val input = requireNotNull(document)
                val found = BitSet(input.numberOfPages)
                val required = nativePages.getValue(edit.source)
                val stripper = object : PDFTextStripper() {
                    override fun processPage(page: PDPage) {
                        checkpoint()
                        if (currentPageNo - 1 in required) super.processPage(page)
                    }

                    override fun processTextPosition(text: TextPosition) {
                        val index = currentPageNo - 1
                        if (!found[index] && text.unicode?.isNotBlank() == true) found.set(index)
                    }
                }
                stripper.setShouldSeparateByBeads(false)
                val discard = object : Writer() {
                    override fun write(buffer: CharArray, offset: Int, length: Int) = Unit
                    override fun flush() = Unit
                    override fun close() = Unit
                }
                stripper.writeText(input, discard)
                found
            }
            return indexes[requireNotNull(edit.pdfIndex)]
        }

        fun copyPage(file: File, edit: Page, edge: Int, text: TextLayer?, checkpoint: () -> Unit): PDPage {
            val page = readPage(file, edit)
            if (bakedPages.add(requireNotNull(edit.pdfIndex))) bakePdfAppearances(requireNotNull(document), page)
            copyLayers()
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
            val copy = requireNotNull(cloner)
            page.resources?.let { resources ->
                imported.resources = PDResources(copy.cloneForNewDocument(resources) as COSDictionary)
            }
            page.cosObject.getDictionaryObject(COSName.GROUP)?.let { group ->
                imported.cosObject.setItem(COSName.GROUP, copy.cloneForNewDocument(group))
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
            val nativeBounds = PaperBounds(crop.width * scale, crop.height * scale)
            val x = fit?.x ?: crop.lowerLeftX
            val y = fit?.y ?: crop.lowerLeftY
            if (text != null) {
                val image = PageImages.render(file, edit.copy(marks = emptyList()), edge, pdfCache = cacheDir, checkpoint = checkpoint)
                try {
                    writeNativeText(imported, image, text, nativeBounds, x, y)
                } finally {
                    image.recycle()
                }
            }
            writePageMarks(output, imported, edit.marks, nativeBounds, x, y)
            return imported
        }

        private fun copyLayers() {
            if (layersCopied) return
            layersCopied = true
            val input = requireNotNull(document)
            output.version = maxOf(output.version, input.version)
            val original = input.documentCatalog.ocProperties ?: return
            val file = requireNotNull(source)
            val copy = requireNotNull(cloner)
            val groups = original.optionalContentGroups
            val retained = layersBySource[file]
            if (retained != null) {
                groups.zip(retained).forEach { (group, existing) -> copy.reuse(group.cosObject, existing.cosObject) }
                return
            }
            val catalog = output.documentCatalog
            val target = catalog.ocProperties ?: PDOptionalContentProperties().apply {
                baseState = PDOptionalContentProperties.BaseState.ON
                catalog.ocProperties = this
            }
            layersBySource[file] = groups.map { group ->
                val layer = PDOptionalContentGroup(copy.cloneForNewDocument(group) as COSDictionary)
                target.addGroup(layer)
                target.setGroupEnabled(layer, original.isGroupEnabled(group))
                layer
            }
            output.version = maxOf(output.version, 1.5f)
        }

        private fun writeNativeText(
            page: PDPage,
            image: Bitmap,
            layer: TextLayer,
            bounds: PaperBounds,
            x: Float,
            y: Float,
        ) {
            val (width, height) = bounds
            val pixelWidth = image.width.toFloat()
            val pixelHeight = image.height.toFloat()
            val placement = when (page.rotation) {
                90 -> Matrix(0f, height / pixelWidth, -width / pixelHeight, 0f, x + width, y)
                180 -> Matrix(-width / pixelWidth, 0f, 0f, -height / pixelHeight, x + width, y + height)
                270 -> Matrix(0f, -height / pixelWidth, width / pixelHeight, 0f, x, y + height)
                else -> Matrix(width / pixelWidth, 0f, 0f, height / pixelHeight, x, y)
            }
            PDPageContentStream(output, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
                stream.saveGraphicsState()
                stream.transform(placement)
                layer.write(stream, image, PaperPlacement(1f, 0f, 0f))
                stream.restoreGraphicsState()
            }
        }

        override fun close() {
            document?.close()
            document = null
            source = null
            cloner = null
            layersCopied = false
            bakedPages.clear()
        }
    }

    private class ResourceCloner(output: PDDocument) : PDFCloneUtility(output) {
        private val retainedLayers = IdentityHashMap<COSDictionary, COSDictionary>()

        fun reuse(original: COSDictionary, retained: COSDictionary) {
            retainedLayers[original] = retained
        }

        override fun cloneForNewDocument(base: Any?): COSBase? =
            (base as? COSDictionary)?.let(retainedLayers::get) ?: super.cloneForNewDocument(base)
    }

    private fun writeBitmapPage(
        output: PDDocument,
        source: Page,
        options: ExportOptions,
        inherited: PaperBounds?,
        textLayer: TextLayer?,
        checkpoint: () -> Unit,
    ): PDPage {
        val image = PageImages.render(
            store.source(source), source, options.edge,
            applyFilter = true, pdfCache = cacheDir, checkpoint = checkpoint,
        )
        try {
            val bounds = inherited ?: (source.paperSize ?: options.paperSize).points(image.width > image.height)
            val fit = bounds.fit(image.width.toFloat(), image.height.toFloat())
            val page = PDPage(PDRectangle(bounds.width, bounds.height))
            output.addPage(page)
            val quality = if (options.edge >= HIGH_EXPORT_EDGE) 0.95f else 0.9f
            val jpeg = JPEGFactory.createFromImage(output, image, quality)
            PDPageContentStream(output, page).use { stream ->
                stream.drawImage(jpeg, fit.x, fit.y, image.width * fit.scale, image.height * fit.scale)
                textLayer?.write(stream, image, fit)
            }
            return page
        } finally {
            image.recycle()
        }
    }

    private fun writeImage(page: Page, format: ExportFormat, edge: Int, to: OutputStream) {
        val bitmap = PageImages.render(
            store.source(page), page, edge,
            applyFilter = true, whiteBackground = format == ExportFormat.JPEG,
            pdfCache = cacheDir,
        )
        try {
            val encoding = if (format == ExportFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val quality = if (edge >= HIGH_EXPORT_EDGE) 96 else 94
            if (!bitmap.compress(encoding, quality, to)) throw IOException("Изображение не сохранено")
        } finally {
            bitmap.recycle()
        }
    }

    private inline fun withTemporaryFile(directory: File = cacheDir, block: (File) -> Unit) {
        val file = File.createTempFile(EXPORT_TEMP, ".tmp", directory)
        try {
            block(file)
        } finally {
            file.delete()
        }
    }

    private companion object {
        const val SHARED = "shared"
        const val SHARE_RETENTION_MS = 24 * 60 * 60 * 1000L
        const val LEGACY_CLOUD_CACHE = "cloud"
        const val EXPORT_TEMP = "sky-export-"
    }
}
