package com.mss9ln.sky

import android.annotation.SuppressLint
import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile

/** Holds the destination permission for the batch and stages one output at a time. */
internal class ImageExportRecovery(application: Application) {
    private val cache = application.cacheDir
    private val directory = File(application.noBackupFilesDir, "pending-image-export")
    private val journal = application.getSharedPreferences("pending-image-export", 0)
    private val resolver = application.contentResolver

    @Synchronized
    fun writeBatch(tree: Uri, format: ExportFormat, count: Int, render: (Int, File) -> Unit) {
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val width = count.toString().length.coerceAtLeast(2)
        recover()
        val durable = begin(tree)
        try {
            repeat(count) { index ->
                val number = (index + 1).toString().padStart(width, '0')
                write(folder, format.mime, "Sky_$number.${format.extension}", durable) { render(index, it) }
            }
        } finally {
            if (durable) recover()
        }
    }

    private fun write(folder: Uri, mime: String, name: String, durable: Boolean, render: (File) -> Unit) {
        val payload = File.createTempFile(PREFIX, ".tmp", if (durable) directory else cache)
        var destination: Uri? = null
        var recorded = false
        try {
            render(payload)
            if (durable) RandomAccessFile(payload, "rw").use { it.fd.sync() }
            val uri = DocumentsContract.createDocument(resolver, folder, mime, name)
                ?: throw IOException("Папка недоступна")
            destination = uri
            if (durable) {
                recorded = recordImage(PendingImage(uri, payload))
                if (!recorded) throw IOException("Журнал экспорта недоступен")
            }
            resolver.writeExportBytes(uri, payload)
            verifySize(uri, payload.length())
            if (recorded) finishImage(payload)
        } catch (error: Exception) {
            if (!recorded) destination?.let { uri ->
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            }
            throw error
        } finally {
            if (!recorded) payload.delete()
        }
    }

    @Synchronized
    fun recover(): Boolean {
        val pending = pending()
        directory.listFiles().orEmpty().filter { it != pending?.payload && it.name.startsWith(PREFIX) }
            .forEach(File::delete)
        val lease = lease() ?: return false
        try {
            val removed = pending != null && !journal.getBoolean(FINISHED, false) && pending.payload.isFile &&
                isIncomplete(pending) && deleteIncomplete(pending.destination)
            if (pending != null) finishImage(pending.payload)
            finishBatch(lease)
            return removed
        } catch (error: Exception) {
            Log.w("Sky", "Не удалось проверить прерванный экспорт", error)
            return false
        }
    }

    private fun isIncomplete(pending: PendingImage): Boolean {
        val current = try {
            resolver.openInputStream(pending.destination) ?: throw IOException("Файл недоступен")
        } catch (error: FileNotFoundException) {
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            if (resolver.query(pending.destination, columns, null, null, null)?.use { !it.moveToFirst() } == true) {
                return false
            }
            throw error
        }
        return current.buffered().use { existing ->
            pending.payload.inputStream().buffered().use { expected ->
                compareExportBytes(existing, expected) == ExportBytesMatch.PREFIX
            }
        }
    }

    private fun deleteIncomplete(uri: Uri): Boolean {
        if (!DocumentsContract.deleteDocument(resolver, uri)) throw IOException("Файл не удалён")
        return true
    }

    private fun verifySize(uri: Uri, expected: Long) {
        // A pipe-backed provider can finish persisting a write shortly after the stream closes.
        repeat(6) { attempt ->
            val size = try {
                resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: return
            } catch (_: FileNotFoundException) {
                return
            } catch (_: SecurityException) {
                return
            }
            if (size == expected || size < 0) return
            if (attempt < 5) Thread.sleep(250)
        }
        throw IOException("Изображение записано не полностью")
    }

    @SuppressLint("ApplySharedPref")
    private fun begin(tree: Uri): Boolean {
        if (journal.contains("tree") || (!directory.isDirectory && !directory.mkdirs())) return false
        val release = resolver.retainExportAccess(tree) ?: return false
        val saved = journal.edit().clear().putString("tree", tree.toString()).putInt("release", release).commit()
        if (!saved) {
            resolver.releaseExportAccess(tree, release)
            journal.edit().clear().commit()
        }
        return saved
    }

    private fun lease(): ExportLease? {
        val tree = journal.getString("tree", null)?.let(Uri::parse) ?: return null
        if (tree.scheme != ContentResolver.SCHEME_CONTENT) return null
        return ExportLease(tree, journal.getInt("release", 0))
    }

    private fun pending(): PendingImage? {
        val destination = journal.getString("destination", null)?.let(Uri::parse) ?: return null
        if (destination.scheme != ContentResolver.SCHEME_CONTENT) return null
        val filename = journal.getString("payload", null) ?: return null
        if (filename != File(filename).name || !filename.startsWith(PREFIX)) return null
        return PendingImage(destination, File(directory, filename))
    }

    @SuppressLint("ApplySharedPref")
    private fun recordImage(pending: PendingImage): Boolean = journal.edit()
        .putString("destination", pending.destination.toString()).putString("payload", pending.payload.name)
        .remove(FINISHED).commit()

    @SuppressLint("ApplySharedPref")
    private fun finishImage(payload: File) {
        // A restart must keep the completed image if cleanup was interrupted.
        if (!journal.edit().putBoolean(FINISHED, true).commit()) throw IOException("Журнал экспорта недоступен")
        if (payload.exists() && !payload.delete()) throw IOException("Временный файл экспорта не удалён")
        if (!journal.edit().remove("destination").remove("payload").remove(FINISHED).commit()) {
            throw IOException("Не удалось закрыть журнал экспорта")
        }
    }

    @SuppressLint("ApplySharedPref")
    private fun finishBatch(lease: ExportLease) {
        resolver.releaseExportAccess(lease.tree, lease.releaseFlags)
        if (!journal.edit().clear().commit()) throw IOException("Не удалось закрыть журнал экспорта")
    }

    private data class ExportLease(val tree: Uri, val releaseFlags: Int)
    private data class PendingImage(val destination: Uri, val payload: File)

    private companion object {
        const val PREFIX = "sky-export-image-"
        const val FINISHED = "finished"
    }
}
