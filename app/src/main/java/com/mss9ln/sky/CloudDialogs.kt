package com.mss9ln.sky

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.yandex.authsdk.YandexAuthLoginOptions
import com.yandex.authsdk.YandexAuthOptions
import com.yandex.authsdk.YandexAuthResult
import com.yandex.authsdk.YandexAuthSdk

@Composable
internal fun CloudDialogs(upload: CloudUpload, panel: CloudPanel) {
    when (panel.stage) {
        CloudStage.CONNECT -> ConnectDialog(upload, panel)
        CloudStage.FOLDERS -> FolderDialog(upload, panel)
        CloudStage.UPLOAD -> AlertDialog(
            onDismissRequest = upload::close,
            title = { Text(panel.service.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val progress = panel.percent
                    Text(if (progress == null) "Подготовка PDF" else "Загрузка · " + progress + "%")
                    if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = upload::close) { Text("Отмена") } },
        )
        CloudStage.DONE -> AlertDialog(
            onDismissRequest = upload::close,
            title = { Text("Загружено") },
            text = { Text(panel.service.title + " · " + panel.folder.name + "\n" + panel.uploadedName.orEmpty()) },
            confirmButton = { TextButton(onClick = upload::close) { Text("Готово") } },
        )
    }
}

@Composable
private fun ConnectDialog(upload: CloudUpload, panel: CloudPanel) {
    val context = LocalContext.current
    val activity = context.activity()
    var manual by remember(panel.service) { mutableStateOf(false) }
    var token by remember(panel.service) { mutableStateOf("") }

    val yandex = remember(context) {
        if (context.yandexConfigured()) runCatching { YandexAuthSdk.create(YandexAuthOptions(context, false)) }.getOrNull()
        else null
    }
    val yandexLauncher = if (yandex != null) {
        rememberLauncherForActivityResult(yandex.contract) { result ->
            when (result) {
                is YandexAuthResult.Success -> upload.connected(panel.id, CloudService.YANDEX, result.token.value)
                is YandexAuthResult.Failure -> upload.connectionError(panel.id, CloudService.YANDEX, "Вход в Яндекс Диск не удался")
                YandexAuthResult.Cancelled -> upload.connectionError(panel.id, CloudService.YANDEX, null)
            }
        }
    } else null

    val googleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || activity == null || data == null) {
            upload.connectionError(panel.id, CloudService.GOOGLE, null)
        } else {
            try {
                val access = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data).accessToken
                finishGoogleConnection(upload, panel.id, access)
            } catch (error: ApiException) {
                upload.connectionError(panel.id, CloudService.GOOGLE, googleError(error))
            }
        }
    }

    val startSignIn: () -> Unit = {
        if (upload.startConnection(panel.id, panel.service)) {
            when (panel.service) {
                CloudService.YANDEX -> {
                    if (yandexLauncher == null) {
                        upload.connectionError(panel.id, CloudService.YANDEX, "В этой сборке нужен токен доступа")
                        manual = true
                    } else {
                        runCatching { yandexLauncher.launch(YandexAuthLoginOptions()) }.onFailure {
                            upload.connectionError(panel.id, CloudService.YANDEX, "Вход в Яндекс Диск не открылся")
                        }
                    }
                }
                CloudService.GOOGLE -> {
                    if (activity == null ||
                        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(activity) != ConnectionResult.SUCCESS
                    ) {
                        upload.connectionError(panel.id, CloudService.GOOGLE, "Сервисы Google Play недоступны")
                        manual = true
                    } else {
                        val request = AuthorizationRequest.builder()
                            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file")))
                            .build()
                        Identity.getAuthorizationClient(activity).authorize(request)
                            .addOnSuccessListener { result ->
                                if (!upload.isConnecting(panel.id, CloudService.GOOGLE)) return@addOnSuccessListener
                                val resolution = result.pendingIntent
                                if (resolution != null) {
                                    runCatching {
                                        googleLauncher.launch(IntentSenderRequest.Builder(resolution).build())
                                    }.onFailure {
                                        upload.connectionError(panel.id, CloudService.GOOGLE, "Вход в Google Диск не открылся")
                                    }
                                } else finishGoogleConnection(upload, panel.id, result.accessToken)
                            }
                            .addOnFailureListener { error ->
                                upload.connectionError(panel.id, CloudService.GOOGLE, googleError(error))
                            }
                            .addOnCanceledListener { upload.connectionError(panel.id, CloudService.GOOGLE, null) }
                    }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = upload::close,
        title = { Text(panel.service.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (panel.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                panel.error?.let { Text(it) }
                if (manual) {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Токен доступа") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                } else {
                    TextButton(onClick = { manual = true }, enabled = !panel.busy) { Text("Использовать токен") }
                }
            }
        },
        confirmButton = {
            if (manual) {
                TextButton(enabled = token.isNotBlank() && !panel.busy, onClick = {
                    upload.connected(panel.id, panel.service, token)
                    token = ""
                }) { Text("Подключить") }
            } else {
                TextButton(enabled = !panel.busy, onClick = startSignIn) { Text("Войти") }
            }
        },
        dismissButton = { TextButton(onClick = upload::close) { Text("Отмена") } },
    )
}

@Composable
private fun FolderDialog(upload: CloudUpload, panel: CloudPanel) {
    val validName = pdfFileName(panel.filename) != null
    AlertDialog(
        onDismissRequest = upload::close,
        title = { Text(panel.service.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(panel.folder.name)
                OutlinedTextField(
                    value = panel.filename,
                    onValueChange = upload::rename,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !panel.busy,
                    singleLine = true,
                    label = { Text("Имя PDF") },
                    isError = panel.filename.isNotEmpty() && !validName,
                )
                if (panel.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                panel.error?.let { Text(it) }
                if (panel.path.size > 1) {
                    TextButton(enabled = !panel.busy, onClick = upload::parent) { Text("Папка выше") }
                }
                if (panel.folders.isNotEmpty() || panel.next != null) {
                    LazyColumn(Modifier.heightIn(max = 160.dp)) {
                        items(panel.folders, key = CloudFolder::id) { folder ->
                            TextButton(
                                enabled = !panel.busy,
                                onClick = { upload.openFolder(folder) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text(folder.name) }
                        }
                        if (panel.next != null) item {
                            TextButton(enabled = !panel.busy, onClick = { upload.loadFolders(more = true) }) { Text("Ещё папки") }
                        }
                    }
                }
                if (!panel.busy && !panel.retryUpload && panel.error != null) {
                    TextButton(onClick = { upload.loadFolders() }) { Text("Обновить папки") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !panel.busy && validName, onClick = upload::upload) {
                Text(if (panel.retryUpload) "Повторить" else "Загрузить сюда")
            }
        },
        dismissButton = { TextButton(onClick = upload::close) { Text("Отмена") } },
    )
}

private fun finishGoogleConnection(upload: CloudUpload, id: Long, access: String?) {
    if (access.isNullOrBlank()) upload.connectionError(id, CloudService.GOOGLE, "Google Диск не выдал доступ")
    else upload.connected(id, CloudService.GOOGLE, access)
}

private fun googleError(error: Exception): String =
    if ((error as? ApiException)?.statusCode == CommonStatusCodes.DEVELOPER_ERROR) {
        "Вход Sky в Google Диск не настроен"
    } else {
        "Вход в Google Диск не удался"
    }

@Suppress("DEPRECATION")
private fun Context.yandexConfigured(): Boolean {
    val id = packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
        .metaData?.getString("com.yandex.auth.CLIENT_ID")
    return !id.isNullOrBlank() && id != "sky-unconfigured"
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
