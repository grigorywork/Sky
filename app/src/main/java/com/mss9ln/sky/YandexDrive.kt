package com.mss9ln.sky


internal class YandexDrive(private val http: CloudTransport = HttpsCloudTransport) : CloudDrive {
    override fun folders(token: String, parent: CloudFolder, next: String?): CloudFolderPage {
        val offset = next?.toIntOrNull() ?: 0
        val embedded = http.get(
            cloudUrl(
                RESOURCES, "path" to parent.id, "limit" to "100", "offset" to offset.toString(),
                "fields" to "_embedded.items.name,_embedded.items.path,_embedded.items.type,_embedded.total",
            ),
            authorization(token),
        ).json().getJSONObject("_embedded")
        val items = embedded.getJSONArray("items")
        val folders = (0 until items.length()).mapNotNull { index ->
            val item = items.getJSONObject(index)
            if (item.optString("type") == "dir") CloudFolder(item.getString("path"), item.getString("name"))
            else null
        }
        val nextOffset = offset + items.length()
        val more = nextOffset.takeIf { items.length() > 0 && it < embedded.optInt("total", nextOffset) }
        return CloudFolderPage(folders, more?.toString())
    }

    override fun upload(
        token: String,
        folder: CloudFolder,
        document: CloudDocument,
        checkpoint: () -> Unit,
        progress: (Long) -> Unit,
    ) {
        val path = folder.id.trimEnd('/') + "/" + document.name
        val auth = authorization(token)
        val info = cloudUrl(RESOURCES, "path" to path, "fields" to "name,type,size,md5,sha256")
        if (existing(info, auth, document)) return
        checkpoint()
        val link = http.get(cloudUrl(RESOURCES + "/upload", "path" to path, "overwrite" to "false"), auth).json()
        val target = secureEndpoint(link.getString("href"))
        if (!target.host.endsWith(".disk.yandex.net", ignoreCase = true) || link.optString("method") != "PUT") {
            throw CloudFailure("Недопустимый адрес Яндекс Диска")
        }
        val result = http.exchange(target.toString(), "PUT", null, emptyMap(), CloudBody.pdf(document, checkpoint, progress))
        if (result.status != 409) result.requireSuccess()

        // Some uploads return 202 before the resource can be read back.
        repeat(3) { attempt ->
            checkpoint()
            if (existing(info, auth, document)) return
            if (attempt < 2) Thread.sleep(400)
        }
        throw CloudFailure("Яндекс Диск ещё не подтвердил файл")
    }

    private fun existing(url: String, auth: String, document: CloudDocument): Boolean {
        val result = http.get(url, auth)
        if (result.status == 404) return false
        val saved = result.json()
        val sha = saved.optString("sha256")
        val md5 = saved.optString("md5")
        val matches = if (sha.isNotEmpty()) sha.equals(document.sha256, ignoreCase = true)
        else md5.equals(document.md5, ignoreCase = true)
        if (saved.optString("type") != "file" || saved.optString("name") != document.name ||
            saved.optLong("size", -1) != document.size || !matches
        ) {
            throw CloudFailure("Яндекс Диск не подтвердил содержимое файла", 409)
        }
        return true
    }

    private fun authorization(token: String) = "OAuth " + token

    private companion object {
        const val RESOURCES = "https://cloud-api.yandex.net/v1/disk/resources"
    }
}
