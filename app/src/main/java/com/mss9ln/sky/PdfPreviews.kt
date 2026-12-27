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
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

internal object PdfPreviews {
    const val DIRECTORY = "pdf-previews"
    private const val MAX_FILES = 12
    private const val MAX_BYTES = 64L * 1024 * 1024
    private const val PREPARATION_CHECK_MS = 40L
    private val cacheExtensions = setOf("pdf", "plain", "pages")
    private val preparationLock = ReentrantLock()

    data class Source(val descriptor: ParcelFileDescriptor, val pageIndex: Int)

    fun open(file: File, requested: Int, cache: File, checkpoint: () -> Unit): Source {
        val directory = File(cache, DIRECTORY)
        // A ready page can open while another document is preparing its first thumbnail.
        val cached = CacheFiles(file, requested, directory).find()
        if (cached != null) {
            checkpoint()
            try {
                return cached.open()
            } catch (error: FileNotFoundException) {
                if (cached.file == file) throw error
            }
        }
        // A canceled page must release its preview worker even when another document is preparing.
        // Recheck the cache under the lock in case an entry was evicted before it opened.
        checkpoint()
        while (!preparationLock.tryLock(PREPARATION_CHECK_MS, TimeUnit.MILLISECONDS)) checkpoint()
        try {
            val preview = prepare(file, requested, cache, directory, checkpoint)
            try {
                checkpoint()
                return try {
                    preview.open()
                } catch (error: FileNotFoundException) {
                    if (preview.file == file) throw error
                    Prepared(file, requested).open()
                }
            } finally {
                if (preview.temporary) preview.file.delete()
            }
        } finally {
            preparationLock.unlock()
        }
    }

    private fun prepare(source: File, requested: Int, cache: File, directory: File, checkpoint: () -> Unit): Prepared {
        checkpoint()
        directory.mkdirs()
        val files = CacheFiles(source, requested, directory)
        files.find()?.let { return it }
        val memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(cache)
        try {
            PDDocument.load(source, memory).use { document ->
                if (files.byPage) {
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
                            return save(single, files.baked, 0, checkpoint)
                        }
                    }
                } else {
                    var adjusted = false
                    for (page in document.pages) {
                        checkpoint()
                        if (bakePdfAppearances(document, page)) adjusted = true
                    }
                    if (adjusted) {
                        val result = save(document, files.baked, requested, checkpoint)
                        if (result.temporary) {
                            runCatching {
                                files.pageCache.createNewFile()
                                if (files.pageCache.isFile) prune(files.pageCache)
                            }
                        }
                        return result
                    }
                }
                files.unchanged.createNewFile()
                prune(files.unchanged)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("Sky", "Предпросмотр пометок PDF недоступен", error)
        }
        return Prepared(source, requested)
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

    private class CacheFiles(private val source: File, private val requested: Int, directory: File) {
        private val bytes = source.length()
        private val base = "${source.name}-$bytes-${source.lastModified()}"
        val pageCache = File(directory, "$base.pages")
        val byPage = bytes > MAX_BYTES || pageCache.isFile
        private val key = if (byPage) "$base-$requested" else base
        val baked = File(directory, "$key.pdf")
        val unchanged = File(directory, "$key.plain")

        fun find(): Prepared? {
            if (pageCache.isFile) markRecent(pageCache)
            return when {
                baked.isFile -> Prepared(baked, if (byPage) 0 else requested).also { markRecent(baked) }
                unchanged.isFile -> Prepared(source, requested).also { markRecent(unchanged) }
                else -> null
            }
        }
    }

    private data class Prepared(val file: File, val pageIndex: Int, val temporary: Boolean = false) {
        fun open() = Source(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), pageIndex)
    }
}
