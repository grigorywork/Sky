package com.mss9ln.sky

internal fun pdfFileName(input: String): String? {
    val value = input.trim()
    val stem = if (value.endsWith(".pdf", ignoreCase = true)) value.dropLast(4).trimEnd() else value
    if (stem.isEmpty() || stem.startsWith('.') || stem.endsWith('.') ||
        stem.toByteArray(Charsets.UTF_8).size > 160 ||
        stem.any { it.isISOControl() || it in "/\\:*?\"<>|" }
    ) return null
    return stem + ".pdf"
}
