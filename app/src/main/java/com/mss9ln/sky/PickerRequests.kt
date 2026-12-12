package com.mss9ln.sky

import android.net.Uri
import android.os.Bundle
import androidx.core.os.BundleCompat

internal data class ImportRequest(val uris: List<Uri>, val append: Boolean) {
    fun save() = Bundle().apply {
        putParcelableArrayList("uris", ArrayList(uris))
        putBoolean("append", append)
    }

    companion object {
        fun restore(state: Bundle?): ImportRequest? {
            if (state == null) return null
            val uris = BundleCompat.getParcelableArrayList(state, "uris", Uri::class.java).orEmpty()
            return if (uris.isEmpty()) null else ImportRequest(uris, state.getBoolean("append"))
        }
    }
}

internal data class ExportRequest(val format: ExportFormat, val pageId: String?, val options: ExportOptions) {
    val intoFolder get() = format != ExportFormat.PDF && pageId == null

    fun save() = Bundle().apply {
        putString("format", format.name)
        putString("page", pageId)
        putInt("edge", options.edge)
        putString("paper", options.paperSize.name)
        putBoolean("searchable", options.searchable)
    }

    companion object {
        fun restore(state: Bundle?): ExportRequest? {
            if (state == null) return null
            val format = ExportFormat.entries.find { it.name == state.getString("format") } ?: return null
            val paper = PaperSize.stored(state.getString("paper")) ?: return null
            val edge = state.getInt("edge").takeIf { it > 0 } ?: return null
            return ExportRequest(format, state.getString("page"), ExportOptions(edge, paper, state.getBoolean("searchable")))
        }
    }
}
