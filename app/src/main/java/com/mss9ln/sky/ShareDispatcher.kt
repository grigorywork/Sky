package com.mss9ln.sky

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

internal enum class ShareDestination(val label: String, val packages: List<String> = emptyList()) {
    TELEGRAM("Telegram", listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram")),
    MAX("MAX", listOf("ru.oneme.app")),
    EMAIL("Почта"),
    OTHER("Другие приложения"),
}

internal fun shareIntent(uri: Uri): Intent = Intent(Intent.ACTION_SEND).apply {
    type = ExportFormat.PDF.mime
    putExtra(Intent.EXTRA_STREAM, uri)
    clipData = ClipData.newRawUri("Sky PDF", uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

@Suppress("DEPRECATION")
internal fun emailTargets(context: Context, uri: Uri): List<Pair<String, Intent>> {
    val manager = context.packageManager
    val email = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
    return manager.queryIntentActivities(email, PackageManager.MATCH_DEFAULT_ONLY)
        .distinctBy { it.activityInfo.packageName }
        .mapNotNull { activity ->
            val send = shareIntent(uri).setPackage(activity.activityInfo.packageName)
            if (send.resolveActivity(manager) == null) null else activity.loadLabel(manager).toString() to send
        }
        .sortedBy { it.first }
}

internal fun openShare(context: Context, request: PreparedShare) {
    val send = shareIntent(request.uri)
    when (request.destination) {
        ShareDestination.OTHER -> context.startActivity(Intent.createChooser(send, null))
        ShareDestination.EMAIL -> throw IllegalArgumentException("Select an email target first")
        ShareDestination.TELEGRAM, ShareDestination.MAX -> {
            for (recipient in request.destination.packages) {
                try {
                    context.startActivity(Intent(send).setPackage(recipient))
                    return
                } catch (_: ActivityNotFoundException) {
                    // Try another installed edition of the same application.
                }
            }
            throw ActivityNotFoundException()
        }
    }
}
