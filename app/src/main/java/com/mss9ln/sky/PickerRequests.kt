package com.mss9ln.sky

import android.net.Uri
import android.os.Bundle
import androidx.core.os.BundleCompat

internal data class ImportRequest(val uris: List<Uri>, val append: Boolean, val after: String? = null) {
    private fun save() = Bundle().apply {
        putParcelableArrayList("uris", ArrayList(uris))
        putBoolean("append", append)
        putString("after", after)
    }

    companion object {
        fun saveQueue(requests: List<ImportRequest>) = Bundle().apply {
            putParcelableArrayList("requests", ArrayList(requests.map(ImportRequest::save)))
        }

        fun restoreQueue(state: Bundle?): List<ImportRequest> {
            if (state == null) return emptyList()
            val requests = BundleCompat.getParcelableArrayList(state, "requests", Bundle::class.java)
            return requests?.mapNotNull(::restore) ?: listOfNotNull(restore(state))
        }

        private fun restore(state: Bundle): ImportRequest? {
            val uris = BundleCompat.getParcelableArrayList(state, "uris", Uri::class.java).orEmpty()
            return if (uris.isEmpty()) null else ImportRequest(uris, state.getBoolean("append"), state.getString("after"))
        }
    }
}

internal data class ExportRequest(val format: ExportFormat, val pageId: String?, val options: ExportOptions, val draftId: String) {
    val intoFolder get() = format != ExportFormat.PDF && pageId == null

    fun save() = Bundle().apply {
        putString("format", format.name)
        putString("page", pageId)
        putInt("edge", options.edge)
        putString("paper", options.paperSize.name)
        putBoolean("searchable", options.searchable)
        putBoolean("numbered", options.numbered)
        putString("draft", draftId)
    }

    companion object {
        fun restore(state: Bundle?): ExportRequest? {
            if (state == null) return null
            val format = ExportFormat.entries.find { it.name == state.getString("format") } ?: return null
            val paper = PaperSize.stored(state.getString("paper")) ?: return null
            val edge = state.getInt("edge").takeIf { it > 0 } ?: return null
            return ExportRequest(
                format, state.getString("page"),
                ExportOptions(edge, paper, state.getBoolean("searchable"), state.getBoolean("numbered")),
                state.getString("draft") ?: DraftLibrary.FIRST,
            )
        }
    }
}
