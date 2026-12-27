package com.mss9ln.sky

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

internal enum class ExportBytesMatch { COMPLETE, PREFIX, CHANGED }

internal fun compareExportBytes(existing: InputStream, expected: InputStream): ExportBytesMatch {
    val prepared = DataInputStream(expected)
    val actualBytes = ByteArray(DEFAULT_BUFFER_SIZE)
    val expectedBytes = ByteArray(actualBytes.size)
    while (true) {
        val count = existing.read(actualBytes)
        if (count < 0) {
            return if (prepared.read() < 0) ExportBytesMatch.COMPLETE else ExportBytesMatch.PREFIX
        }
        try {
            prepared.readFully(expectedBytes, 0, count)
        } catch (_: EOFException) {
            return ExportBytesMatch.CHANGED
        }
        for (index in 0 until count) {
            if (actualBytes[index] != expectedBytes[index]) return ExportBytesMatch.CHANGED
        }
    }
}

internal fun ContentResolver.writeExportBytes(uri: Uri, file: File) {
    val output = openOutputStream(uri, "wt") ?: throw IOException("Файл недоступен")
    output.use { stream -> file.inputStream().use { it.copyTo(stream) } }
    verifyExportSize(uri, file.length())
}

private fun ContentResolver.verifyExportSize(uri: Uri, expected: Long) {
    // A provider can finish persisting a pipe-backed write just after the stream closes.
    repeat(6) { attempt ->
        val size = try {
            openFileDescriptor(uri, "r")?.use { it.statSize } ?: return
        } catch (_: FileNotFoundException) {
            return
        } catch (_: SecurityException) {
            return
        }
        if (size == expected || size < 0) return
        if (attempt < 5) Thread.sleep(250)
    }
    throw IOException("Файл записан не полностью")
}

internal fun ContentResolver.retainExportAccess(uri: Uri): Int? {
    val existing = persistedUriPermissions.firstOrNull { it.uri == uri }
    val added = (if (existing?.isReadPermission == true) 0 else READ) or
        (if (existing?.isWritePermission == true) 0 else WRITE)
    return try {
        takePersistableUriPermission(uri, READ or WRITE)
        added
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal fun ContentResolver.releaseExportAccess(uri: Uri, flags: Int) {
    if (flags != 0) runCatching { releasePersistableUriPermission(uri, flags) }
}

private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
private const val WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
