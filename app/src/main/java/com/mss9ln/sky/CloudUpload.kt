package com.mss9ln.sky

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val id: Long,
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

internal class CloudUpload(
    private val scope: CoroutineScope,
    private val driveFor: (CloudService, CloudTransport) -> CloudDrive = { service, transport ->
        when (service) {
            CloudService.YANDEX -> YandexDrive(transport)
            CloudService.GOOGLE -> GoogleDrive(transport)
        }
    },
) {
    var panel by mutableStateOf<CloudPanel?>(null)
        private set

    private var latestId = 0L
    private var operation: Job? = null
    private var uploadAttempt: Any? = null
    private var token: String? = null
    private var prepare: ((() -> Unit) -> File)? = null
    private var document: CloudDocument? = null

    fun open(service: CloudService, filename: String?, prepare: (() -> Unit) -> File) {
        if (panel != null) return
        this.prepare = prepare
        val date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        panel = CloudPanel(service, ++latestId, filename = filename ?: "Sky-" + date + "-" + UUID.randomUUID().toString().take(6))
    }

    fun close() {
        val pending = operation
        val file = document?.file
        operation = null
        uploadAttempt = null
        document = null
        token = null
        prepare = null
        panel = null
        pending?.cancel()
        if (pending == null) file?.delete()
        else if (file != null) pending.invokeOnCompletion { file.delete() }
    }

    fun startConnection(id: Long, service: CloudService): Boolean {
        val current = connection(id, service) ?: return false
        if (current.busy) return false
        panel = current.copy(busy = true, error = null)
        return true
    }

    fun isConnecting(id: Long, service: CloudService): Boolean = connection(id, service)?.busy == true

    fun connectionError(id: Long, service: CloudService, message: String?) {
        val current = connection(id, service) ?: return
        panel = current.copy(busy = false, error = message)
    }

    fun connected(id: Long, service: CloudService, accessToken: String) {
        val current = connection(id, service) ?: return
        val credential = accessToken.trim()
        if (credential.isEmpty() || credential.length > 4096 || credential.any { it <= ' ' || it > '~' }) {
            connectionError(id, service, "Проверьте токен доступа")
            return
        }
        token = credential
        panel = current.copy(stage = CloudStage.FOLDERS, busy = false, error = null, folders = emptyList(), next = null)
        loadFolders()
    }

    private fun connection(id: Long, service: CloudService): CloudPanel? =
        panel?.takeIf { it.id == id && it.service == service && it.stage == CloudStage.CONNECT }

    private fun active(state: CloudPanel): Boolean = panel?.id == state.id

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
        operation = scope.launch {
            try {
                val data = driveOperation { transport, _ ->
                    driveFor(state.service, transport).folders(access, state.folder, next)
                }
                if (!active(state)) return@launch
                val all = if (more) (state.folders + data.folders).distinctBy(CloudFolder::id) else data.folders
                panel = state.copy(folders = all, next = data.next, busy = false, error = null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (active(state)) fail(state, error, "Папка не открылась")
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
        val existing = document
        val attempt = Any()
        uploadAttempt = attempt
        panel = state.copy(stage = CloudStage.UPLOAD, busy = true, error = null, percent = null)
        operation = scope.launch {
            var unclaimed: File? = null
            try {
                val file = existing ?: withContext(Dispatchers.IO) {
                    val context = currentCoroutineContext()
                    val prepared = create(context::ensureActive)
                    unclaimed = prepared
                    CloudDocument(prepared, name, context::ensureActive)
                }.also {
                    document = it
                    unclaimed = null
                }
                driveOperation { transport, checkpoint ->
                    var previous = 0
                    driveFor(state.service, transport).upload(access, state.folder, file, checkpoint) { sent ->
                        val percent = (100 * sent / file.size.coerceAtLeast(1)).toInt().coerceIn(0, 99)
                        if (percent > previous) {
                            previous = percent
                            scope.launch {
                                val shown = panel
                                if (uploadAttempt === attempt && shown?.stage == CloudStage.UPLOAD) {
                                    panel = shown.copy(percent = percent)
                                }
                            }
                        }
                    }
                }
                if (!active(state)) return@launch
                discardDocument()
                panel = state.copy(
                    stage = CloudStage.DONE, busy = false, error = null, uploadedName = file.name,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (active(state)) fail(state.copy(retryUpload = true), error, "Загрузка не завершилась")
            } finally {
                unclaimed?.delete()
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

    private fun fail(state: CloudPanel, error: Exception, fallback: String) {
        val message = (error as? CloudFailure)?.message ?: fallback
        if ((error as? CloudFailure)?.status == 401) {
            token = null
            panel = state.copy(
                stage = CloudStage.CONNECT, busy = false, error = message, folders = emptyList(), next = null,
                percent = null, retryUpload = state.retryUpload && document != null,
            )
        } else {
            panel = state.copy(busy = false, error = message)
        }
    }

    private fun discardDocument() {
        document?.file?.delete()
        document = null
    }
}
