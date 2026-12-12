package com.mss9ln.sky

import android.os.ParcelFileDescriptor
import android.util.Log
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object PdfPreviews {
    const val DIRECTORY = "pdf-previews"
    private const val MAX_FILES = 12
    private const val MAX_BYTES = 64L * 1024 * 1024

    fun open(source: File, cache: File, checkpoint: () -> Unit): ParcelFileDescriptor = synchronized(this) {
        val preview = prepare(source, cache, checkpoint)
        try {
            checkpoint()
            try {
                ParcelFileDescriptor.open(preview.file, ParcelFileDescriptor.MODE_READ_ONLY)
            } catch (error: FileNotFoundException) {
                if (preview.file == source) throw error
                ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        } finally {
            if (preview.temporary) preview.file.delete()
        }
    }

    private fun prepare(source: File, cache: File, checkpoint: () -> Unit): Prepared {
        val directory = File(cache, DIRECTORY).apply { mkdirs() }
        val key = "${source.name}-${source.length()}-${source.lastModified()}"
        val baked = File(directory, "$key.pdf")
        val unchanged = File(directory, "$key.plain")
        if (baked.isFile) {
            markRecent(baked)
            return Prepared(baked)
        }
        if (unchanged.isFile) {
            markRecent(unchanged)
            return Prepared(source)
        }
        checkpoint()
        var staged: File? = null
        try {
            PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly().setTempDir(cache)).use { document ->
                var adjusted = false
                for (page in document.pages) {
                    checkpoint()
                    if (bakePdfAppearances(document, page)) adjusted = true
                }
                if (!adjusted) {
                    unchanged.createNewFile()
                    prune(directory, unchanged)
                    return Prepared(source)
                }
                staged = File.createTempFile("view-", ".tmp", directory)
                val output = requireNotNull(staged)
                checkpoint()
                document.save(output)
                checkpoint()
                if (output.length() > MAX_BYTES) {
                    staged = null
                    return Prepared(output, temporary = true)
                }
                Files.move(output.toPath(), baked.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                prune(directory, baked)
                return Prepared(baked)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("Sky", "Предпросмотр пометок PDF недоступен", error)
            return Prepared(source)
        } finally {
            staged?.delete()
        }
    }

    private fun prune(directory: File, retained: File) {
        var size = retained.length()
        var count = 1
        val others = directory.listFiles().orEmpty().filter { it != retained && (it.extension == "pdf" || it.extension == "plain") }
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

    private data class Prepared(val file: File, val temporary: Boolean = false)
}
