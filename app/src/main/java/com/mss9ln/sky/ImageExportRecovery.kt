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

/** Owns the staged bytes and Android permission for the one image currently being written. */
internal class ImageExportRecovery(application: Application) {
    private val cache = application.cacheDir
    private val directory = File(application.noBackupFilesDir, "pending-image-export")
    private val journal = application.getSharedPreferences("pending-image-export", 0)
    private val resolver = application.contentResolver

    @Synchronized
    fun write(tree: Uri, folder: Uri, mime: String, name: String, render: (File) -> Unit) {
        val journalAvailable = !journal.contains("destination") && (directory.isDirectory || directory.mkdirs())
        val payload = File.createTempFile(PREFIX, ".tmp", if (journalAvailable) directory else cache)
        var releaseFlags: Int? = null
        var destination: Uri? = null
        var recorded = false
        try {
            render(payload)
            if (journalAvailable) {
                RandomAccessFile(payload, "rw").use { it.fd.sync() }
                releaseFlags = resolver.retainExportAccess(tree)
            }
            val uri = DocumentsContract.createDocument(resolver, folder, mime, name)
                ?: throw IOException("Папка недоступна")
            destination = uri
            if (releaseFlags != null) {
                recorded = record(PendingImage(tree, uri, payload, releaseFlags))
            }
            resolver.writeExportBytes(uri, payload)
            verifySize(uri, payload.length())
            if (recorded) finish(PendingImage(tree, uri, payload, requireNotNull(releaseFlags)))
        } catch (error: Exception) {
            if (recorded) recover() else destination?.let { uri ->
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            }
            throw error
        } finally {
            if (!recorded) {
                releaseFlags?.let { resolver.releaseExportAccess(tree, it) }
                payload.delete()
            }
        }
    }

    @Synchronized
    fun recover(): Boolean {
        val pending = pending()
        directory.listFiles().orEmpty().filter { it != pending?.payload && it.name.startsWith(PREFIX) }
            .forEach(File::delete)
        if (pending == null) return false
        try {
            val removed = !journal.getBoolean(FINISHED, false) && pending.payload.isFile &&
                isIncomplete(pending) && deleteIncomplete(pending.destination)
            finish(pending)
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

    private fun pending(): PendingImage? {
        val tree = journal.getString("tree", null)?.let(Uri::parse) ?: return null
        val destination = journal.getString("destination", null)?.let(Uri::parse) ?: return null
        if (tree.scheme != ContentResolver.SCHEME_CONTENT || destination.scheme != ContentResolver.SCHEME_CONTENT) {
            return null
        }
        val filename = journal.getString("payload", null) ?: return null
        if (filename != File(filename).name || !filename.startsWith(PREFIX)) return null
        return PendingImage(tree, destination, File(directory, filename), journal.getInt("release", 0))
    }

    @SuppressLint("ApplySharedPref")
    private fun record(pending: PendingImage): Boolean {
        val saved = journal.edit().clear()
            .putString("tree", pending.tree.toString())
            .putString("destination", pending.destination.toString())
            .putString("payload", pending.payload.name)
            .putInt("release", pending.releaseFlags)
            .commit()
        if (!saved) journal.edit().clear().commit()
        return saved
    }

    @SuppressLint("ApplySharedPref")
    private fun finish(pending: PendingImage) {
        if (!journal.edit().putBoolean(FINISHED, true).commit()) return
        resolver.releaseExportAccess(pending.tree, pending.releaseFlags)
        if (pending.payload.exists() && !pending.payload.delete()) return
        journal.edit().clear().commit()
    }

    private data class PendingImage(val tree: Uri, val destination: Uri, val payload: File, val releaseFlags: Int)

    private companion object {
        const val PREFIX = "sky-export-image-"
        const val FINISHED = "finished"
    }
}
