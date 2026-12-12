package com.mss9ln.sky

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri

internal fun openPdfShare(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = ExportFormat.PDF.mime
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("Sky PDF", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, null))
}
