package com.mss9ln.sky

import android.annotation.SuppressLint
import android.app.Application
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import java.io.File

internal data class PendingFileExport(val uri: Uri, val request: ExportRequest, val releaseFlags: Int)

internal class ExportRecovery(application: Application) {
    private val settings = application.getSharedPreferences("pending-export", 0)
    private val resolver = application.contentResolver
    val payload = File(application.noBackupFilesDir, "pending-export/document")
    private var finishing: PendingFileExport? = null

    fun pending(): PendingFileExport? {
        val uri = settings.getString("uri", null)?.let(Uri::parse) ?: return null
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        val request = ExportRequest.restore(Bundle().apply {
            putString("format", settings.getString("format", null))
            putString("page", settings.getString("page", null))
            putInt("edge", settings.getInt("edge", 0))
            putString("paper", settings.getString("paper", null))
            putBoolean("searchable", settings.getBoolean("searchable", false))
            putBoolean("numbered", settings.getBoolean("numbered", false))
            putString("draft", settings.getString("draft", null))
        })?.takeUnless { it.intoFolder } ?: return null
        val export = PendingFileExport(uri, request, settings.getInt("release", 0))
        if (settings.getBoolean(FINISHED, false)) {
            finish(export)
            return null
        }
        return export
    }

    fun begin(uri: Uri, request: ExportRequest): PendingFileExport? {
        require(!request.intoFolder && uri.scheme == ContentResolver.SCHEME_CONTENT)
        if (!clearFinished()) return null
        val directory = requireNotNull(payload.parentFile)
        directory.mkdirs()
        if (!directory.isDirectory) return null
        cleanStaging()
        if (payload.exists() && !payload.delete()) return null

        val existing = resolver.persistedUriPermissions.firstOrNull { it.uri == uri }
        val added = (if (existing?.isReadPermission == true) 0 else READ) or
            (if (existing?.isWritePermission == true) 0 else WRITE)
        try {
            resolver.takePersistableUriPermission(uri, READ or WRITE)
        } catch (_: SecurityException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }

        val options = request.options
        val written = settings.edit().clear()
            .putString("uri", uri.toString())
            .putString("format", request.format.name)
            .putString("page", request.pageId)
            .putInt("edge", options.edge)
            .putString("paper", options.paperSize.name)
            .putBoolean("searchable", options.searchable)
            .putBoolean("numbered", options.numbered)
            .putString("draft", request.draftId)
            .putInt("release", added)
            .commit()
        if (written) return PendingFileExport(uri, request, added)
        release(uri, added)
        return null
    }

    fun finish(export: PendingFileExport) {
        finishing = export
        clearFinished()
    }

    @SuppressLint("ApplySharedPref")
    private fun clearFinished(): Boolean {
        val export = finishing ?: return true
        // The on-disk journal must show completion before its data or URI permission is released.
        if (!settings.edit().putBoolean(FINISHED, true).commit()) return false
        release(export.uri, export.releaseFlags)
        if (payload.exists() && !payload.delete()) return false
        cleanStaging()
        settings.edit().clear().commit()
        finishing = null
        return true
    }

    private fun cleanStaging() {
        payload.parentFile?.listFiles()?.filter { it.name.endsWith(".tmp") }?.forEach(File::delete)
    }

    private fun release(uri: Uri, flags: Int) {
        if (flags != 0) runCatching { resolver.releasePersistableUriPermission(uri, flags) }
    }

    private companion object {
        const val FINISHED = "finished"
        const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
        const val WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
