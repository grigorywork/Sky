package com.mss9ln.sky

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal const val DRAFT_INDEX = "pages.json"
internal const val LEGACY_DRAFT_INDEX = "pages.json.bak"

internal class DraftIndex(private val directory: File, private val sources: File) {
    private val current = File(directory, DRAFT_INDEX).toPath()
    private val legacy = File(directory, LEGACY_DRAFT_INDEX).toPath()

    fun load(decode: (ByteArray) -> List<Page>): List<Page> {
        val previous = try {
            read(legacy)?.let { bytes ->
                val pages = decode(bytes)
                if (pages.map(Page::source).distinct().all(::available)) {
                    Snapshot(bytes, pages)
                } else null
            }
        } catch (_: Exception) {
            // A damaged legacy backup must never replace a readable primary.
            null
        }
        if (previous != null) {
            if (!replace(previous.bytes)) throw IOException("Резервный черновик не восстановлен")
            Files.deleteIfExists(legacy)
            return previous.pages
        }

        read(current)?.let { return decode(it) }
        if (!Files.notExists(legacy) || sources.listFiles()?.isEmpty() != true) {
            throw IOException("Индекс черновика отсутствует")
        }
        // Establish an empty index before creating the first original.
        if (!replace("[]".toByteArray(Charsets.UTF_8))) throw IOException("Черновик недоступен")
        return emptyList()
    }

    fun save(bytes: ByteArray): Boolean {
        // An old backup must not take precedence over this new commit on the next launch.
        Files.deleteIfExists(legacy)
        return replace(bytes)
    }

    fun syncSources() = syncDirectory(sources)

    fun canDiscardUnusedSources(retained: Set<String>): Boolean =
        Files.notExists(legacy) && retained.all(::available) && syncIndexDirectory()

    private fun replace(bytes: ByteArray): Boolean {
        val pending = Files.createTempFile(directory.toPath(), "pages-", ".tmp").toFile()
        try {
            pending.outputStream().use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            Files.move(pending.toPath(), current, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
        return syncIndexDirectory()
    }

    private fun syncIndexDirectory(): Boolean = try {
        syncDirectory(directory)
        true
    } catch (error: IOException) {
        // Keep old originals until the draft index is durable.
        Log.w("Sky", "Не удалось синхронизировать каталог черновика", error)
        false
    }

    private fun available(name: String): Boolean {
        val file = File(sources, name)
        return file.isFile && file.canRead()
    }

    private fun read(path: Path): ByteArray? = try {
        Files.readAllBytes(path)
    } catch (_: NoSuchFileException) {
        null
    }

    private fun syncDirectory(path: File) {
        try {
            val descriptor = Os.open(path.path, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(descriptor)
            } finally {
                Os.close(descriptor)
            }
        } catch (error: ErrnoException) {
            throw IOException("Каталог черновика недоступен", error)
        }
    }

    private data class Snapshot(val bytes: ByteArray, val pages: List<Page>)
}
