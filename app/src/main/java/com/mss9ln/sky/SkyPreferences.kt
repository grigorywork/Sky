package com.mss9ln.sky

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate

internal enum class Appearance(val title: String) {
    SYSTEM("Системная"), LIGHT("Светлая"), DARK("Тёмная"), SKY_BLUE("Голубая"),
}

internal class SkyPreferences(application: Application) {
    private val saved = application.getSharedPreferences("settings", 0)

    var guides by mutableStateOf(saved.getBoolean("guides", true))
        private set
    var quality by mutableStateOf(saved.getBoolean("quality", true))
        private set
    var mode by mutableStateOf(
        CaptureMode.entries.firstOrNull { it.name == saved.getString("captureMode", null) }
            ?: if (saved.getBoolean("book", false)) CaptureMode.BOOK else CaptureMode.PAGE,
    )
        private set
    var autoCrop by mutableStateOf(saved.getBoolean("autoCrop", true))
        private set
    var autoShutter by mutableStateOf(saved.getBoolean("autoShutter", false))
        private set
    var appearance by mutableStateOf(
        Appearance.entries.find { it.name == saved.getString("appearance", null) } ?: Appearance.SYSTEM,
    )
        private set
    var lens by mutableStateOf(saved.getString("lens", null))
        private set
    var paperSize by mutableStateOf(PaperSize.stored(saved.getString("paperSize", null)) ?: PaperSize.A4)
        private set
    var fileNameTemplate by mutableStateOf(
        PdfNameTemplate.entries.firstOrNull { it.name == saved.getString("pdfNameTemplate", null) } ?: PdfNameTemplate.SKY,
    )
        private set
    var galleryCopies by mutableStateOf(saved.getBoolean("galleryCopies", false) && GalleryCopy.canSave(application))
        private set
    var searchablePdf by mutableStateOf(saved.getBoolean("searchablePdf", false))
        private set
    var pageNumbers by mutableStateOf(saved.getBoolean("pageNumbers", false))
        private set

    val edge get() = if (quality) HIGH_EXPORT_EDGE else NORMAL_EXPORT_EDGE
    val exportOptions get() = ExportOptions(edge, paperSize, searchablePdf, pageNumbers)

    fun toggleGuides() {
        guides = !guides
        saved.edit().putBoolean("guides", guides).apply()
    }

    fun toggleQuality() {
        quality = !quality
        saved.edit().putBoolean("quality", quality).apply()
    }

    fun chooseMode(value: CaptureMode) {
        mode = value
        saved.edit().putString("captureMode", value.name).apply()
    }

    fun toggleAutoCrop() {
        autoCrop = !autoCrop
        saved.edit().putBoolean("autoCrop", autoCrop).apply()
    }

    fun toggleAutoShutter() {
        autoShutter = !autoShutter
        saved.edit().putBoolean("autoShutter", autoShutter).apply()
    }

    fun chooseAppearance(value: Appearance) {
        appearance = value
        saved.edit().putString("appearance", value.name).apply()
    }

    fun chooseLens(value: String) {
        lens = value
        saved.edit().putString("lens", value).apply()
    }

    fun choosePaperSize(value: PaperSize) {
        paperSize = value
        saved.edit().putString("paperSize", value.name).apply()
    }

    fun chooseFileName(value: PdfNameTemplate) {
        fileNameTemplate = value
        saved.edit().putString("pdfNameTemplate", value.name).apply()
    }

    fun nextFileStem(): String {
        val today = LocalDate.now()
        val day = today.toString()
        val serial = if (saved.getString("filenameDate", null) == day) saved.getInt("filenameSerial", 1) else 1
        if (fileNameTemplate == PdfNameTemplate.NUMBERED) {
            saved.edit().putString("filenameDate", day).putInt("filenameSerial", serial + 1).apply()
        }
        return fileNameTemplate.stem(today, serial)
    }

    fun keepGalleryCopies(value: Boolean) {
        galleryCopies = value
        saved.edit().putBoolean("galleryCopies", value).apply()
    }

    fun searchPdfText(value: Boolean) {
        searchablePdf = value
        saved.edit().putBoolean("searchablePdf", value).apply()
    }

    fun togglePageNumbers() {
        pageNumbers = !pageNumbers
        saved.edit().putBoolean("pageNumbers", pageNumbers).apply()
    }
}
