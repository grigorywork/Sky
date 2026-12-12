package com.mss9ln.sky

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

internal enum class CloudStage { CONNECT, FOLDERS, UPLOAD, DONE }

internal data class CloudPanel(
    val service: CloudService,
    val stage: CloudStage = CloudStage.CONNECT,
    val path: List<CloudFolder> = listOf(service.root),
    val folders: List<CloudFolder> = emptyList(),
    val next: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val retryUpload: Boolean = false,
    val percent: Int? = null,
    val uploadedName: String? = null,
    val filename: String = "Sky",
) {
    val folder get() = path.last()
}

internal class CloudUpload(private val scope: CoroutineScope) {
    var panel by mutableStateOf<CloudPanel?>(null)
        private set

    private val drives = mapOf(CloudService.YANDEX to YandexDrive(), CloudService.GOOGLE to GoogleDrive())
    private var token: String? = null
    private var prepare: (() -> File)? = null
    private var document: CloudDocument? = null

    fun open(service: CloudService, filename: String?, prepare: () -> File) {
        if (panel != null) return
        this.prepare = prepare
        val date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        panel = CloudPanel(service, filename = filename ?: "Sky-" + date + "-" + UUID.randomUUID().toString().take(6))
    }

    fun close() {
        if (panel?.busy == true) return
        discardDocument()
        token = null
        prepare = null
        panel = null
    }

    fun startConnection(service: CloudService): Boolean {
        val current = panel ?: return false
        if (current.service != service || current.stage != CloudStage.CONNECT || current.busy) return false
        panel = current.copy(busy = true, error = null)
        return true
    }

    fun connectionError(service: CloudService, message: String?) {
        val current = panel ?: return
        if (current.service == service && current.stage == CloudStage.CONNECT) {
            panel = current.copy(busy = false, error = message)
        }
    }

    fun connected(service: CloudService, accessToken: String) {
        val current = panel ?: return
        if (current.service != service || current.stage != CloudStage.CONNECT) return
        val credential = accessToken.trim()
        if (credential.isEmpty() || credential.length > 4096 || credential.any { it <= ' ' || it > '~' }) {
            connectionError(service, "Проверьте токен доступа")
            return
        }
        token = credential
        panel = CloudPanel(service, stage = CloudStage.FOLDERS, filename = current.filename)
        loadFolders()
    }

    fun openFolder(folder: CloudFolder) {
        val state = panel ?: return
        if (state.busy || state.stage != CloudStage.FOLDERS || folder !in state.folders) return
        changeFolder(state.path + folder)
    }

    fun parent() {
        val state = panel ?: return
        if (state.busy || state.stage != CloudStage.FOLDERS || state.path.size < 2) return
        changeFolder(state.path.dropLast(1))
    }

    private fun changeFolder(path: List<CloudFolder>) {
        val state = panel ?: return
        discardDocument()
        panel = state.copy(path = path, folders = emptyList(), next = null, error = null, retryUpload = false)
        loadFolders()
    }

    fun loadFolders(more: Boolean = false) {
        val state = panel ?: return
        val access = token ?: return
        if (state.stage != CloudStage.FOLDERS || state.busy) return
        val next = if (more) state.next ?: return else null
        panel = state.copy(busy = true, error = null)
        scope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    drives.getValue(state.service).folders(access, state.folder, next)
                }
                val all = if (more) (state.folders + data.folders).distinctBy(CloudFolder::id) else data.folders
                panel = state.copy(folders = all, next = data.next, busy = false, error = null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(state, error, "Папка не открылась")
            }
        }
    }

    fun upload() {
        val state = panel ?: return
        val access = token ?: return
        val create = prepare ?: return
        if (state.stage != CloudStage.FOLDERS || state.busy) return
        val name = pdfFileName(state.filename) ?: return
        if (document?.name != name) discardDocument()
        panel = state.copy(stage = CloudStage.UPLOAD, busy = true, error = null, percent = null)
        scope.launch {
            try {
                val uploaded = withContext(Dispatchers.IO) {
                    val context = currentCoroutineContext()
                    val file = document ?: prepareDocument(create, name, context::ensureActive).also { document = it }
                    var previous = 0
                    drives.getValue(state.service).upload(access, state.folder, file, context::ensureActive) { sent ->
                        val percent = (100 * sent / file.size.coerceAtLeast(1)).toInt().coerceIn(0, 99)
                        if (percent > previous) {
                            previous = percent
                            scope.launch {
                                val active = panel
                                if (active?.stage == CloudStage.UPLOAD) panel = active.copy(percent = percent)
                            }
                        }
                    }
                    file
                }
                discardDocument()
                panel = state.copy(
                    stage = CloudStage.DONE, busy = false, error = null, uploadedName = uploaded.name,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(state.copy(retryUpload = true), error, "Загрузка не завершилась")
            }
        }
    }

    fun rename(value: String) {
        val current = panel ?: return
        if (current.stage != CloudStage.FOLDERS || current.busy) return
        panel = current.copy(
            filename = value,
            error = if (current.retryUpload) null else current.error,
            retryUpload = current.retryUpload && pdfFileName(value) == document?.name,
        )
    }

    private fun prepareDocument(create: () -> File, name: String, checkpoint: () -> Unit): CloudDocument {
        val file = create()
        try {
            return CloudDocument(file, name, checkpoint)
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    private fun fail(state: CloudPanel, error: Exception, fallback: String) {
        val message = (error as? CloudFailure)?.message ?: fallback
        if ((error as? CloudFailure)?.status == 401) {
            discardDocument()
            token = null
            panel = CloudPanel(state.service, error = message, filename = state.filename)
        } else {
            panel = state.copy(busy = false, error = message)
        }
    }

    private fun discardDocument() {
        document?.file?.delete()
        document = null
    }
}
