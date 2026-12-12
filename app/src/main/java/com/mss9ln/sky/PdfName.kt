package com.mss9ln.sky

import java.time.LocalDate

internal enum class PdfNameTemplate(val title: String) {
    SKY("Sky"), DATE("Дата"), NUMBERED("Дата и номер");

    fun stem(date: LocalDate, sequence: Int): String = when (this) {
        SKY -> "Sky"
        DATE -> "Sky-$date"
        NUMBERED -> "Sky-$date-" + sequence.toString().padStart(3, '0')
    }
}

internal fun pdfFileName(input: String): String? {
    val value = input.trim()
    val stem = if (value.endsWith(".pdf", ignoreCase = true)) value.dropLast(4).trimEnd() else value
    if (stem.isEmpty() || stem.startsWith('.') || stem.endsWith('.') ||
        stem.toByteArray(Charsets.UTF_8).size > 160 ||
        stem.any { it.isISOControl() || it in "/\\:*?\"<>|" }
    ) return null
    return stem + ".pdf"
}
