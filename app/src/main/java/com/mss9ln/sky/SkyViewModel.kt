package com.mss9ln.sky

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.IntentCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate

internal enum class SkyScreen { CAMERA, EDITOR, CROP, CLEANUP, MARKUP, SETTINGS }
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

internal data class CaptureReview(val pageId: String, val image: Bitmap?, val returnToEditor: Boolean)

internal class EditUndo(
    val message: String,
    val before: List<Page>,
    val after: List<Page>,
    val previousSelection: String?,
    val store: DocumentStore,
    val discardableSources: Set<String>,
) {
    fun withMessage(message: String) = EditUndo(message, before, after, previousSelection, store, discardableSources)
}

private data class OpenDraft(val id: String, val store: DocumentStore, val pages: List<Page>, val selection: String?)

internal class SkyViewModel(
    private val application: Application,
    private val savedState: SavedStateHandle,
) : AndroidViewModel(application) {
    private val draftLibrary = DraftLibrary(application)
    var activeDraft by mutableStateOf(draftLibrary.active())
        private set
    private var store = draftLibrary.open(activeDraft)
    private val ocr = OfflineOcr(application)
    private var exporter = DocumentExporter(store, application.cacheDir, ocr)
    private val exportRecovery = ExportRecovery(application)
    private val imageExportRecovery = ImageExportRecovery(application)
    val preferences = SkyPreferences(application)

    private var importQueue by mutableStateOf(ImportRequest.restoreQueue(savedState[IMPORT_REQUEST]))
    private var pendingAppendAfter by mutableStateOf(savedState.get<String>(APPEND_AFTER))
    val pendingImport get() = importQueue.firstOrNull()
    var pendingExport by mutableStateOf(ExportRequest.restore(savedState[EXPORT_REQUEST]))
        private set
    var screen by mutableStateOf(
        // After process death never silently turn a retake or insertion into automatic capture.
        if (pendingImport != null || pendingExport != null || pendingAppendAfter != null ||
            savedState.get<String>(EDITOR_CAMERA) == activeDraft
        ) SkyScreen.EDITOR else SkyScreen.CAMERA,
    )
        private set
    private var pendingPageEdit by mutableStateOf<PageEditSession?>(null)
    val pageEdit get() = pendingPageEdit?.takeIf { it.matches(activeDraft, current) }
    var editingToolsOpen by mutableStateOf(false)
        private set
    var pages by mutableStateOf<List<Page>>(emptyList())
        private set
    var selection by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private var lastUndo by mutableStateOf<EditUndo?>(null)
    private var pendingUndo by mutableStateOf<EditUndo?>(null)
    val editUndo get() = lastUndo?.takeIf { it.after === pages && it !== pendingUndo }
    var preparedShare by mutableStateOf<Uri?>(null)
        private set
    var captureReview by mutableStateOf<CaptureReview?>(null)
        private set
    private var settingsBack = SkyScreen.CAMERA
    var cameraBack = false
        private set
    private var cameraInsertAfter: String? = null
    var cardBackSide by mutableStateOf(false)
        private set
    private var replacement: String? = null
    private var failedLoad = false
    private var loading = true

    val current get() = pages.find { it.id == selection }
    val canSwitchCaptureMode get() = replacement == null
    val readyForImport get() = !busy && pendingExport == null && preparedShare == null && pendingAppendAfter == null
    val canSwitchDraft get() = readyForImport && pendingImport == null && captureReview == null

    init {
        PDFBoxResourceLoader.init(application)
        viewModelScope.launch {
            snapshotFlow { pendingUndo.takeIf { readyForImport } }.collect { change ->
                if (change != null) restoreEdit(change)
            }
        }
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO) { imageExportRecovery.recover() }
            if (removed && message == null) message = "Экспорт не завершён"
        }
        var interrupted: PendingFileExport? = null
        task("Черновик не открылся", onError = { failedLoad = true }, onSettled = {
            loading = false
            val recovering = interrupted
            if (recovering != null) {
                show(SkyScreen.EDITOR)
                writeExport(recovering.uri, recovering)
            } else {
                savedState.get<Uri>(EXPORT_RESULT)?.let { writeExport(it) }
            }
        }) {
            pages = withContext(Dispatchers.IO) {
                draftLibrary.discardAbandoned()
                interrupted = exportRecovery.pending()
                store.load()
            }
            selection = (interrupted?.request ?: pendingExport)?.pageId?.takeIf { id -> pages.any { it.id == id } }
                ?: draftLibrary.position(activeDraft)?.takeIf { id -> pages.any { it.id == id } }
                ?: pages.firstOrNull()?.id
            rememberDraftPosition()
        }
    }

    fun source(page: Page) = store.source(page)

    suspend fun drafts(): List<DraftSummary> = withContext(Dispatchers.IO) { draftLibrary.list() }

    fun newDraft() = openDraft(null)

    fun switchDraft(id: String) {
        if (id != activeDraft) openDraft(id)
    }

    private fun openDraft(requested: String?) {
        if (!canSwitchDraft) return
        if (!failedLoad) rememberDraftPosition()
        task("Черновик не открылся") {
            val opened = withContext(Dispatchers.IO) {
                val id = requested ?: draftLibrary.create()
                try {
                    val target = draftLibrary.open(id)
                    val entries = target.load()
                    val page = draftLibrary.position(id)?.takeIf { saved -> entries.any { it.id == saved } }
                        ?: entries.firstOrNull()?.id
                    draftLibrary.activate(id, page, entries.size)
                    OpenDraft(id, target, entries, page)
                } catch (error: Exception) {
                    if (requested == null) draftLibrary.discardUnwritten(id)
                    throw error
                }
            }
            showDraft(opened)
        }
    }

    private fun showDraft(opened: OpenDraft) {
        if (opened.id != activeDraft) {
            activeDraft = opened.id
            store = opened.store
            exporter = DocumentExporter(store, application.cacheDir, ocr)
            lastUndo?.let(::dismissEditUndo)
        }
        pages = opened.pages
        selection = opened.selection
        failedLoad = false
        rememberDraftPosition()
        show(SkyScreen.EDITOR)
    }

    private fun rememberDraftPosition() {
        draftLibrary.remember(activeDraft, selection, pages.size)
    }

    fun show(destination: SkyScreen) {
        pendingPageEdit = when (destination) {
            SkyScreen.CLEANUP -> PageEditSession.Cleanup(activeDraft, current ?: return)
            SkyScreen.MARKUP -> PageEditSession.Markup(activeDraft, current ?: return)
            else -> null
        }
        captureReview = null
        if (destination == SkyScreen.SETTINGS) {
            settingsBack = screen
            screen = destination
            return
        }
        replacement = null
        cameraInsertAfter = null
        cardBackSide = false
        cameraBack = false
        savedState.remove<String>(EDITOR_CAMERA)
        screen = destination
    }

    fun backFromSettings() {
        screen = settingsBack
    }

    fun showAddPage() {
        show(SkyScreen.CAMERA)
        savedState[EDITOR_CAMERA] = activeDraft
        cameraBack = true
        cameraInsertAfter = selection
    }

    fun showReplacement() {
        replacement = selection ?: return
        savedState[EDITOR_CAMERA] = activeDraft
        cameraBack = true
        screen = SkyScreen.CAMERA
    }

    fun backFromCamera() {
        replacement = null
        show(SkyScreen.EDITOR)
    }

    fun select(id: String) {
        if (selection != id && pages.any { it.id == id }) {
            pendingPageEdit = null
            selection = id
            rememberDraftPosition()
        }
    }

    fun toggleEditingTools() {
        editingToolsOpen = !editingToolsOpen
    }

    fun incoming(intent: Intent) {
        val explicit = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        val clip = intent.clipData
        val uris = explicit.ifEmpty { List(clip?.itemCount ?: 0) { clip?.getItemAt(it)?.uri }.filterNotNull() }
        if (uris.isNotEmpty()) show(SkyScreen.EDITOR)
        queueImport(uris)
    }

    fun queueImport(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val request = ImportRequest(uris.distinct(), append = false)
        updateImportQueue(importQueue + request)
    }

    fun stageAppend(): Boolean {
        val anchor = selection ?: return false
        if (!canEdit()) return false
        pendingAppendAfter = anchor
        savedState[APPEND_AFTER] = anchor
        return true
    }

    fun finishAppend(uris: List<Uri>) {
        val after = pendingAppendAfter
        if (uris.isNotEmpty()) {
            val request = ImportRequest(uris.distinct(), append = true, after = after)
            updateImportQueue(importQueue + request)
        }
        cancelAppend()
    }

    fun cancelAppend() {
        pendingAppendAfter = null
        savedState.remove<String>(APPEND_AFTER)
    }

    fun cancelImport() {
        updateImportQueue(importQueue.drop(1))
    }

    private fun updateImportQueue(requests: List<ImportRequest>) {
        importQueue = requests
        if (requests.isEmpty()) savedState.remove<Bundle>(IMPORT_REQUEST)
        else savedState[IMPORT_REQUEST] = ImportRequest.saveQueue(requests)
    }

    fun import(add: Boolean) {
        val request = pendingImport ?: return
        if (!readyForImport) return
        cancelImport()
        val existing = pages
        val sourceDraft = activeDraft
        // An unreadable index can still own originals. Even a restored append must leave them untouched.
        val newDocument = failedLoad || (!add && existing.isNotEmpty())
        task("Файл не открылся") {
            val opened = withContext(Dispatchers.IO) {
                val id = if (newDocument) draftLibrary.create() else sourceDraft
                try {
                    val destination = if (newDocument) draftLibrary.open(id) else store
                    val imported = destination.import(application.contentResolver, request.uris)
                    val result = if (newDocument) imported else existing.withPagesAfter(request.after, imported)
                    val selected = imported.first().id
                    destination.save(result, imported)
                    if (newDocument) draftLibrary.activate(id, selected, result.size)
                    OpenDraft(id, destination, result, selected)
                } catch (error: Exception) {
                    if (newDocument) draftLibrary.discardUnwritten(id)
                    throw error
                }
            }
            showDraft(opened)
        }
    }

    fun chooseCaptureMode(mode: CaptureMode) {
        if (!canSwitchCaptureMode || busy || captureReview != null) return
        if (preferences.mode != mode) cardBackSide = false
        preferences.chooseMode(mode)
    }

    fun captured(file: File, mode: CaptureMode, onSaved: () -> Unit, onFailed: () -> Unit) {
        if (!canEdit() || captureReview != null) {
            file.delete()
            onFailed()
            return
        }
        val replaceId = replacement
        val anchor = cameraInsertAfter
        val existing = pages
        val replace = replaceId != null
        if (replace && existing.none { it.id == replaceId }) {
            file.delete()
            onFailed()
            backFromCamera()
            message = "Страница не найдена"
            return
        }
        val card = !replace && mode == CaptureMode.CARD
        val returnToEditor = replace || card && cardBackSide
        val detect = preferences.autoCrop && mode in listOf(CaptureMode.PAGE, CaptureMode.CARD)
        val gallery = preferences.galleryCopies
        task("Фото не сохранилось", onError = onFailed) {
            var retake: EditUndo? = null
            var galleryInput: InputStream? = null
            var preview: Bitmap? = null
            try {
                val (next, images) = withContext(Dispatchers.IO) {
                    val captured = store.capture(file, mode == CaptureMode.BOOK && !replace)
                    val source = store.source(captured.first())
                    val frame = runCatching {
                        PageRasterSource.readCapturePreview(source, 1100).also(Bitmap::prepareToDraw)
                    }.getOrNull()
                    preview = frame
                    val processed = when {
                        detect -> {
                            val page = captured.single()
                            val corners = runCatching {
                                if (frame == null) PageImages.edges(source, page) else PageImages.edges(frame)
                            }.getOrNull()
                            listOf(page.copy(perspective = corners))
                        }
                        mode == CaptureMode.BOARD -> listOf(captured.single().copy(filter = PageFilter.AUTO))
                        else -> captured
                    }
                    val result = if (replace) {
                        existing.map {
                            if (it.id == replaceId) processed.single().copy(id = it.id, paperSize = it.paperSize)
                            else it
                        }
                    } else {
                        existing.withPagesAfter(anchor, processed)
                    }
                    val keep = if (replace) existing.sourcesRemovedBy(result) else emptySet()
                    val durable = store.save(result, processed, keep)
                    if (replace) {
                        retake = EditUndo(
                            "Страница заменена", existing, result, replaceId, store,
                            if (durable) keep else emptySet(),
                        )
                    }
                    if (gallery) {
                        // Hold the original open even if the user deletes its page before the gallery copy finishes.
                        galleryInput = runCatching { source.inputStream() }.getOrNull()
                    }
                    result to processed
                }
                val first = images.first()
                pages = next
                lastUndo = retake
                selection = if (replace) replaceId else first.id
                rememberDraftPosition()
                if (anchor != null && cameraInsertAfter == anchor) cameraInsertAfter = images.last().id
                if (screen == SkyScreen.CAMERA) {
                    if (card) cardBackSide = !cardBackSide
                    captureReview = CaptureReview(first.id, preview, returnToEditor)
                    preview = null
                }
                onSaved()
                if (gallery) {
                    val input = galleryInput
                    if (input == null) message = "Копия в галерее не сохранилась" else {
                        saveGalleryCopy(input)
                        galleryInput = null
                    }
                }
            } finally {
                preview?.recycle()
                runCatching { galleryInput?.close() }
            }
        }
    }

    private fun saveGalleryCopy(input: InputStream) {
        viewModelScope.launch {
            val copied = withContext(Dispatchers.IO) { runCatching { GalleryCopy.save(application, input) }.isSuccess }
            if (!copied && message == null) message = "Копия в галерее не сохранилась"
        }.invokeOnCompletion { runCatching { input.close() } }
    }

    fun finishCaptureReview(id: String) {
        val review = captureReview?.takeIf { it.pageId == id } ?: return
        captureReview = null
        if (review.returnToEditor) show(SkyScreen.EDITOR)
    }

    fun filter(filter: PageFilter) = edit { it.copy(filter = filter) }
    fun crop(crop: Crop, perspective: PageQuad?) = edit { it.copy(crop = crop, perspective = perspective) }
    fun paperSize(size: PaperSize?) = edit { it.copy(paperSize = size) }

    fun showTones() {
        if (screen != SkyScreen.EDITOR || !canEdit()) return
        pendingPageEdit = PageEditSession.Tones(activeDraft, current ?: return)
    }

    fun finishPageEdit(session: PageEditSession, save: Boolean) {
        if (session !== pageEdit) return
        if (save) {
            if (!canEdit()) return
            edit { session.result() }
        }
        show(SkyScreen.EDITOR)
    }

    fun copyPageText() {
        val page = current ?: return
        if (!canEdit()) return
        task("Текст не скопирован") {
            val text = withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                exporter.pageText(page, context::ensureActive)
            }
            when {
                text.isBlank() -> message = "Текст не найден"
                text.length > 100_000 -> message = "Текст слишком длинный"
                else -> {
                    val clipboard = application.getSystemService(ClipboardManager::class.java)
                        ?: throw IOException("Буфер обмена недоступен")
                    val clip = ClipData.newPlainText("Sky", text)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        clip.description.extras = PersistableBundle().apply {
                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                        }
                    }
                    clipboard.setPrimaryClip(clip)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) message = "Текст скопирован"
                }
            }
        }
    }

    fun applyAppearanceToAll() {
        val selected = current ?: return
        val after = pages.map { it.copy(filter = selected.filter, tones = selected.tones) }
        update(after, selected.id, undoMessage = "Применено ко всем")
    }

    fun undoEdit(change: EditUndo) {
        if (editUndo === change) pendingUndo = change
    }

    private fun restoreEdit(change: EditUndo) {
        if (!readyForImport) return
        if (lastUndo !== change || change.after !== pages || change.store !== store || failedLoad) {
            pendingUndo = null
            return
        }
        val errorMessage = "Отмена не сохранилась"
        task(
            errorMessage,
            onError = { lastUndo = change.withMessage(errorMessage) },
            onSettled = { pendingUndo = null },
            showError = false,
        ) {
            withContext(Dispatchers.IO) { change.store.save(change.before) }
            pages = change.before
            selection = selection ?: change.previousSelection
            lastUndo = null
            rememberDraftPosition()
        }
    }

    fun dismissEditUndo(change: EditUndo) {
        if (lastUndo !== change) return
        lastUndo = null
        if (change.discardableSources.isNotEmpty() && (pages === change.after || store !== change.store)) {
            viewModelScope.launch(Dispatchers.IO) { change.store.discardRetained(change.discardableSources) }
        }
    }

    fun toggleBookCurve() {
        val selected = current ?: return
        if (selected.region == Crop.Full || !canEdit()) return
        if (selected.bookCurve != null) {
            edit { it.copy(bookCurve = null) }
            return
        }
        val before = pages
        task("Не удалось выпрямить страницу") {
            val after = withContext(Dispatchers.IO) {
                val curve = PageImages.bookCurve(store.source(selected), selected) ?: return@withContext null
                before.map { if (it.id == selected.id) it.copy(bookCurve = curve) else it }.also { store.save(it) }
            }
            if (after != null) pages = after else message = "Изгиб не найден"
        }
    }

    fun rotatePages(ids: Set<String>) = update(pages.map { if (it.id in ids) it.rotate() else it }, selection)

    fun removePages(ids: Set<String>) {
        val oldIndex = pages.indexOfFirst { it.id == selection }
        val remaining = pages.filterNot { it.id in ids }
        val retained = selection?.takeIf { id -> remaining.any { it.id == id } }
        val next = retained ?: remaining.getOrNull(oldIndex.coerceIn(0, maxOf(0, remaining.lastIndex)))?.id
        update(
            remaining, next,
            undoMessage = if (ids.size == 1) "Страница удалена" else "Страницы удалены",
            keepSources = pages.sourcesRemovedBy(remaining),
        )
    }

    fun move(id: String, by: Int) {
        val from = pages.indexOfFirst { it.id == id }
        if (from !in pages.indices) return
        val to = (from + by).coerceIn(0, pages.lastIndex)
        if (from == to) return
        val result = pages.toMutableList().apply { add(to, removeAt(from)) }
        update(result, id)
    }

    private fun edit(transform: (Page) -> Page) {
        val id = current?.id ?: return
        update(pages.map { if (it.id == id) transform(it) else it }, id)
    }

    private fun update(
        result: List<Page>,
        selected: String?,
        undoMessage: String? = null,
        keepSources: Set<String> = emptySet(),
    ) {
        if (!canEdit() || result == pages) return
        val previous = pages
        val previousSelection = selection
        pages = result
        selection = selected
        task("Правка не сохранилась", onError = {
            pages = previous
            selection = previousSelection
        }) {
            val durable = withContext(Dispatchers.IO) { store.save(result, keepSources = keepSources) }
            rememberDraftPosition()
            if (undoMessage != null) {
                lastUndo = EditUndo(undoMessage, previous, result, previousSelection, store, if (durable) keepSources else emptySet())
            }
        }
    }

    fun stageExport(format: ExportFormat, all: Boolean): Boolean {
        if (!canEdit() || pages.isEmpty()) return false
        val pageId = if (all) null else (current?.id ?: return false)
        val request = ExportRequest(format, pageId, preferences.exportOptions, activeDraft)
        pendingExport = request
        savedState[EXPORT_REQUEST] = request.save()
        return true
    }

    fun cancelExport() {
        pendingExport = null
        savedState.remove<Bundle>(EXPORT_REQUEST)
        savedState.remove<Uri>(EXPORT_RESULT)
    }

    fun finishExport(uri: Uri?, format: ExportFormat? = null) {
        val request = pendingExport ?: return
        if (format != (if (request.intoFolder) null else request.format)) return
        when {
            uri == null -> cancelExport()
            uri.scheme != ContentResolver.SCHEME_CONTENT -> {
                cancelExport()
                message = "Файл недоступен"
            }
            loading -> savedState[EXPORT_RESULT] = uri
            else -> writeExport(uri)
        }
    }

    private fun writeExport(uri: Uri, interrupted: PendingFileExport? = null) {
        val request = interrupted?.request ?: pendingExport ?: return
        cancelExport()
        if (request.draftId != activeDraft) {
            task("Экспорт не завершён") {
                withContext(Dispatchers.IO) { interrupted?.let(exportRecovery::finish) }
                message = "Черновик экспорта недоступен"
            }
            return
        }
        val target = request.pageId?.let { id -> pages.filter { it.id == id } } ?: pages
        task("Экспорт не завершён") {
            withContext(Dispatchers.IO) {
                val resolver = application.contentResolver
                if (request.intoFolder) {
                    if (target.isEmpty()) throw IOException("Черновик недоступен")
                    exporter.saveImages(imageExportRecovery, uri, target, request.format, request.options.edge)
                } else {
                    val entry = interrupted ?: if (target.isNotEmpty()) exportRecovery.begin(uri, request) else null
                    val payload = entry?.let { exportRecovery.payload }
                    try {
                        if (target.isEmpty() && payload?.isFile != true) {
                            if (interrupted == null) exporter.removeNewDocument(resolver, uri)
                            throw IOException("Черновик недоступен")
                        }
                        exporter.save(resolver, uri, target, request, payload, resume = interrupted != null)
                    } finally {
                        if (entry != null) exportRecovery.finish(entry)
                    }
                }
            }
            message = if (request.intoFolder) "Страницы сохранены" else "Файл сохранён"
        }
    }

    fun share(name: String) {
        if (!canEdit() || pages.isEmpty()) return
        val selected = pages
        val options = preferences.exportOptions
        task("PDF не подготовлен") {
            val file = withContext(Dispatchers.IO) { exporter.share(selected, options, name) }
            preparedShare = FileProvider.getUriForFile(application, application.packageName + ".files", file)
        }
    }

    fun clearCache() {
        if (busy || pendingExport != null || preparedShare != null) return
        task("Не удалось очистить кэш") {
            val removed = withContext(Dispatchers.IO) { exporter.clearCache() }
            message = if (removed) "Кэш очищен" else "Кэш пуст"
        }
    }

    fun toggleOcr() {
        if (!canEdit()) return
        if (preferences.searchablePdf) {
            preferences.searchPdfText(false)
            return
        }
        task("Поиск по тексту недоступен") {
            withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                ocr.prepare(context::ensureActive)
            }
            preferences.searchPdfText(true)
        }
    }

    fun clearShare() {
        preparedShare = null
    }

    fun clearMessage() {
        message = null
    }

    fun showMessage(text: String) {
        message = text
    }

    private fun canEdit(): Boolean {
        if (failedLoad) {
            message = "Черновик не открылся"
            return false
        }
        return readyForImport
    }

    private fun task(
        errorText: String,
        onError: () -> Unit = {},
        onSettled: () -> Unit = {},
        showError: Boolean = true,
        block: suspend () -> Unit,
    ) {
        busy = true
        viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onError()
                if (showError) {
                    message = when (error) {
                        is ImportError, is OcrError, is ExportConflict -> error.message
                        else -> errorText
                    }
                }
                android.util.Log.w("Sky", errorText, error)
            } finally {
                busy = false
            }
            onSettled()
        }
    }

    private companion object {
        const val EDITOR_CAMERA = "camera.editorDraft"
        const val IMPORT_REQUEST = "picker.import"
        const val APPEND_AFTER = "picker.appendAfter"
        const val EXPORT_REQUEST = "picker.export"
        const val EXPORT_RESULT = "picker.destination"
    }
}
