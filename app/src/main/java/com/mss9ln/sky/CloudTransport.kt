package com.mss9ln.sky

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal enum class CloudService(val title: String, val root: CloudFolder) {
    YANDEX("Яндекс Диск", CloudFolder("disk:/", "Мой Диск")),
    GOOGLE("Google Диск", CloudFolder("root", "Мой диск")),
}

internal data class CloudFolder(val id: String, val name: String)
internal data class CloudFolderPage(val folders: List<CloudFolder>, val next: String? = null)

internal class CloudDocument(val file: File, val name: String, checkpoint: () -> Unit = {}) {
    val size = file.length()
    val md5: String
    val sha256: String
    var googleId: String? = null

    init {
        val md5Digest = MessageDigest.getInstance("MD5")
        val shaDigest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                checkpoint()
                val count = input.read(bytes)
                if (count == -1) break
                md5Digest.update(bytes, 0, count)
                shaDigest.update(bytes, 0, count)
            }
        }
        md5 = md5Digest.digest().hex()
        sha256 = shaDigest.digest().hex()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

internal class CloudFailure(message: String, val status: Int = 0) : IOException(message)

internal interface CloudDrive {
    fun folders(token: String, parent: CloudFolder, next: String? = null): CloudFolderPage
    fun upload(
        token: String,
        folder: CloudFolder,
        document: CloudDocument,
        checkpoint: () -> Unit = {},
        progress: (Long) -> Unit = {},
    )
}

internal class CloudBody(val length: Long, val type: String, val write: (OutputStream) -> Unit) {
    companion object {
        fun json(json: JSONObject): CloudBody {
            val bytes = json.toString().toByteArray(Charsets.UTF_8)
            return CloudBody(bytes.size.toLong(), "application/json; charset=utf-8") { it.write(bytes) }
        }

        fun pdf(document: CloudDocument, checkpoint: () -> Unit, progress: (Long) -> Unit): CloudBody =
            CloudBody(document.size, "application/pdf") { output ->
                document.file.inputStream().buffered().use { input ->
                    val bytes = ByteArray(64 * 1024)
                    var sent = 0L
                    while (true) {
                        checkpoint()
                        val count = input.read(bytes)
                        if (count == -1) break
                        output.write(bytes, 0, count)
                        sent += count
                        progress(sent)
                    }
                }
            }
    }
}

internal data class CloudResponse(val status: Int, val text: String = "", val location: String? = null) {
    fun requireSuccess(): CloudResponse {
        if (status !in 200..299) {
            val message = when (status) {
                401 -> "Срок входа истёк"
                403 -> "Диск не дал доступ"
                404 -> "Папка или файл не найдены"
                409 -> "Имя файла уже занято"
                429 -> "Диск просит повторить позже"
                507 -> "На Диске не хватает места"
                else -> "Диск вернул ошибку"
            }
            throw CloudFailure(message, status)
        }
        return this
    }

    fun json(): JSONObject = JSONObject(requireSuccess().text)
}

internal fun interface CloudTransport {
    fun exchange(
        url: String,
        method: String,
        authorization: String?,
        headers: Map<String, String>,
        body: CloudBody?,
    ): CloudResponse
}

internal object HttpsCloudTransport : CloudTransport {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    override fun exchange(
        url: String,
        method: String,
        authorization: String?,
        headers: Map<String, String>,
        body: CloudBody?,
    ): CloudResponse = exchange(url, method, authorization, headers, body, null)

    fun registered(calls: CloudCallRegistry): CloudTransport = CloudTransport { url, method, authorization, headers, body ->
        exchange(url, method, authorization, headers, body, calls)
    }

    private fun exchange(
        url: String,
        method: String,
        authorization: String?,
        headers: Map<String, String>,
        body: CloudBody?,
        calls: CloudCallRegistry?,
    ): CloudResponse {
        val request = Request.Builder().url(secureEndpoint(url).toString()).header("Accept", "application/json")
        headers.forEach(request::header)
        authorization?.let { request.header("Authorization", it) }
        val payload = body?.let {
            object : RequestBody() {
                override fun contentType() = it.type.toMediaType()
                override fun contentLength() = it.length
                override fun writeTo(sink: BufferedSink) = it.write(sink.outputStream())
            }
        }
        val call = client.newCall(request.method(method, payload).build())
        return if (calls == null) read(call) else calls.execute(call) { read(call) }
    }

    private fun read(call: Call): CloudResponse = call.execute().use { reply ->
        val text = reply.body?.charStream()?.use { reader ->
            val result = StringBuilder()
            val buffer = CharArray(4096)
            while (true) {
                val count = reader.read(buffer)
                if (count == -1) break
                if (result.length + count > 524_288) throw CloudFailure("Ответ Диска слишком большой")
                result.append(buffer, 0, count)
            }
            result.toString()
        }.orEmpty()
        CloudResponse(reply.code, text, reply.header("Location"))
    }
}

internal fun secureEndpoint(url: String): URI {
    val uri = try {
        URI(url)
    } catch (error: Exception) {
        throw CloudFailure("Недопустимый адрес загрузки")
    }
    if (uri.scheme != "https" || uri.host.isNullOrEmpty() || uri.userInfo != null ||
        uri.fragment != null || uri.port !in listOf(-1, 443)
    ) {
        throw CloudFailure("Недопустимый адрес загрузки")
    }
    return uri
}

internal fun cloudUrl(base: String, vararg query: Pair<String, String>): String =
    if (query.isEmpty()) base else base + query.joinToString("&", prefix = "?") { (key, value) ->
        encodeQuery(key) + "=" + encodeQuery(value)
    }

private fun encodeQuery(value: String) = URLEncoder.encode(value, "UTF-8")

internal fun CloudTransport.get(url: String, authorization: String) =
    exchange(url, "GET", authorization, emptyMap(), null)
