package com.mss9ln.sky

import org.json.JSONArray
import org.json.JSONObject

internal class GoogleDrive(private val http: CloudTransport = HttpsCloudTransport) : CloudDrive {
    override fun folders(token: String, parent: CloudFolder, next: String?): CloudFolderPage {
        checkId(parent.id)
        val query = mutableListOf(
            "q" to "'${parent.id}' in parents and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
            "fields" to "files(id,name),nextPageToken",
            "pageSize" to "100",
            "orderBy" to "name",
        )
        next?.let { query.add("pageToken" to it) }
        val listing = http.get(cloudUrl(FILES, *query.toTypedArray()), auth(token)).json()
        val items = listing.getJSONArray("files")
        return CloudFolderPage(
            List(items.length()) { index ->
                val item = items.getJSONObject(index)
                CloudFolder(item.getString("id"), item.getString("name"))
            },
            listing.optString("nextPageToken").takeIf(String::isNotEmpty),
        )
    }

    override fun upload(
        token: String,
        folder: CloudFolder,
        document: CloudDocument,
        checkpoint: () -> Unit,
        progress: (Long) -> Unit,
    ) {
        checkId(folder.id)
        val authorization = auth(token)
        val id = document.googleId ?: reserveId(authorization).also { document.googleId = it }
        val info = cloudUrl(FILES + "/" + id, "fields" to FILE_FIELDS)
        if (confirmExisting(info, authorization, id, folder, document)) return
        checkpoint()
        val metadata = JSONObject().put("name", document.name).put("id", id).apply {
            if (folder.id != "root") put("parents", JSONArray(listOf(folder.id)))
        }
        val request = http.exchange(
            cloudUrl(UPLOAD, "uploadType" to "resumable", "fields" to FILE_FIELDS),
            "POST", authorization,
            mapOf("X-Upload-Content-Type" to "application/pdf", "X-Upload-Content-Length" to document.size.toString()),
            CloudBody.json(metadata),
        )
        if (request.status == 409 && confirmExisting(info, authorization, id, folder, document)) return
        val link = request.requireSuccess().location ?: throw CloudFailure("Google Диск не выдал адрес загрузки")
        val target = secureEndpoint(link)
        if (target.host !in setOf("www.googleapis.com", "content.googleapis.com") ||
            !target.path.startsWith("/upload/drive/v3/files")
        ) throw CloudFailure("Недопустимый адрес Google Диска")

        val result = http.exchange(
            target.toString(), "PUT", authorization, emptyMap(), CloudBody.pdf(document, checkpoint, progress),
        )
        when (result.status) {
            200, 201 -> confirm(result.json(), id, folder, document)
            308, 409 -> {
                if (!confirmExisting(info, authorization, id, folder, document)) {
                    throw CloudFailure("Google Диск ещё не подтвердил файл")
                }
            }
            else -> {
                result.requireSuccess()
                throw CloudFailure("Google Диск ещё не подтвердил файл")
            }
        }
    }

    private fun reserveId(auth: String): String {
        val result = http.get(cloudUrl(FILES + "/generateIds", "count" to "1", "space" to "drive"), auth).json()
        return result.getJSONArray("ids").getString(0).also(::checkId)
    }

    private fun confirmExisting(
        url: String,
        auth: String,
        id: String,
        folder: CloudFolder,
        document: CloudDocument,
    ): Boolean {
        val reply = http.get(url, auth)
        if (reply.status == 404) return false
        confirm(reply.json(), id, folder, document)
        return true
    }

    private fun confirm(saved: JSONObject, id: String, folder: CloudFolder, document: CloudDocument) {
        val parents = saved.optJSONArray("parents")
        val matchesFolder = folder.id == "root" || (parents != null &&
            (0 until parents.length()).any { parents.optString(it) == folder.id })
        if (saved.optString("id") != id || saved.optString("name") != document.name ||
            saved.optLong("size", -1) != document.size || !matchesFolder ||
            !saved.optString("md5Checksum").equals(document.md5, ignoreCase = true)
        ) {
            throw CloudFailure("Google Диск не подтвердил содержимое файла")
        }
    }

    private fun checkId(value: String) {
        if (!value.matches(Regex("[A-Za-z0-9_-]+"))) throw CloudFailure("Недопустимая папка Google Диска")
    }

    private fun auth(token: String) = "Bearer " + token

    private companion object {
        const val FILES = "https://www.googleapis.com/drive/v3/files"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        const val FILE_FIELDS = "id,name,size,md5Checksum,parents"
    }
}
