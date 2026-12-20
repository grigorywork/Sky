package com.mss9ln.sky

import android.os.ParcelFileDescriptor
import android.util.Log
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentProperties
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object PdfPreviews {
    const val DIRECTORY = "pdf-previews"
    private const val MAX_FILES = 12
    private const val MAX_BYTES = 64L * 1024 * 1024
    private val cacheExtensions = setOf("pdf", "plain", "pages")

    data class Source(val descriptor: ParcelFileDescriptor, val pageIndex: Int)

    fun open(file: File, requested: Int, cache: File, checkpoint: () -> Unit): Source = synchronized(this) {
        val preview = prepare(file, requested, cache, checkpoint)
        try {
            checkpoint()
            try {
                Source(ParcelFileDescriptor.open(preview.file, ParcelFileDescriptor.MODE_READ_ONLY), preview.pageIndex)
            } catch (error: FileNotFoundException) {
                if (preview.file == file) throw error
                Source(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), requested)
            }
        } finally {
            if (preview.temporary) preview.file.delete()
        }
    }

    private fun prepare(source: File, requested: Int, cache: File, checkpoint: () -> Unit): Prepared {
        val directory = File(cache, DIRECTORY).apply { mkdirs() }
        val original = Prepared(source, requested)
        val base = "${source.name}-${source.length()}-${source.lastModified()}"
        val pageCache = File(directory, "$base.pages")
        val byPage = source.length() > MAX_BYTES || pageCache.isFile
        if (pageCache.isFile) markRecent(pageCache)
        val key = if (byPage) "$base-$requested" else base
        val baked = File(directory, "$key.pdf")
        val unchanged = File(directory, "$key.plain")
        if (baked.isFile) {
            markRecent(baked)
            return Prepared(baked, if (byPage) 0 else requested)
        }
        if (unchanged.isFile) {
            markRecent(unchanged)
            return original
        }
        checkpoint()
        val memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(cache)
        try {
            PDDocument.load(source, memory).use { document ->
                if (byPage) {
                    val page = document.getPage(requested)
                    if (bakePdfAppearances(document, page)) {
                        checkpoint()
                        PDDocument(memory).use { single ->
                            single.version = document.version
                            val cloner = PDFCloneUtility(single)
                            importPdfContent(single, page, cloner)
                            document.documentCatalog.ocProperties?.let { layers ->
                                single.documentCatalog.ocProperties = PDOptionalContentProperties(
                                    cloner.cloneForNewDocument(layers) as COSDictionary,
                                )
                            }
                            return save(single, baked, 0, checkpoint)
                        }
                    }
                } else {
                    var adjusted = false
                    for (page in document.pages) {
                        checkpoint()
                        if (bakePdfAppearances(document, page)) adjusted = true
                    }
                    if (adjusted) {
                        val result = save(document, baked, requested, checkpoint)
                        if (result.temporary) {
                            runCatching {
                                pageCache.createNewFile()
                                if (pageCache.isFile) prune(pageCache)
                            }
                        }
                        return result
                    }
                }
                unchanged.createNewFile()
                prune(unchanged)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("Sky", "Предпросмотр пометок PDF недоступен", error)
        }
        return original
    }

    private fun save(document: PDDocument, cached: File, pageIndex: Int, checkpoint: () -> Unit): Prepared {
        val directory = requireNotNull(cached.parentFile)
        val staged = File.createTempFile("view-", ".tmp", directory)
        var temporary = false
        try {
            checkpoint()
            document.save(staged)
            checkpoint()
            if (staged.length() > MAX_BYTES) {
                temporary = true
                return Prepared(staged, pageIndex, temporary = true)
            }
            Files.move(staged.toPath(), cached.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            prune(cached)
            return Prepared(cached, pageIndex)
        } finally {
            if (!temporary) staged.delete()
        }
    }

    private fun prune(retained: File) {
        var size = retained.length()
        var count = 1
        val others = retained.parentFile?.listFiles().orEmpty().filter { it != retained && it.extension in cacheExtensions }
        for (file in others.sortedByDescending(File::lastModified)) {
            val bytes = file.length()
            if (count >= MAX_FILES || size + bytes > MAX_BYTES) file.delete()
            else {
                count++
                size += bytes
            }
        }
    }

    private fun markRecent(file: File) {
        val now = System.currentTimeMillis()
        if (now - file.lastModified() >= 30_000) file.setLastModified(now)
    }

    private data class Prepared(val file: File, val pageIndex: Int, val temporary: Boolean = false)
}
