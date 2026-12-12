package com.mss9ln.sky

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.URI

class CloudDriveTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun yandexUploadsWithoutForwardingTokenAndConfirmsFile() {
        val document = document()
        val http = Exchanges(
            CloudResponse(404),
            CloudResponse(200, """{"href":"https://up.disk.yandex.net/upload?ticket=a","method":"PUT"}"""),
            CloudResponse(201),
            yandexFile(document),
            yandexFile(document),
        )
        val drive = YandexDrive(http)
        val bytesWritten = mutableListOf<Long>()
        drive.upload("access", CloudService.YANDEX.root, document, progress = bytesWritten::add)
        drive.upload("access", CloudService.YANDEX.root, document)

        assertEquals(listOf("GET", "GET", "PUT", "GET", "GET"), http.requests.map { it.method })
        assertEquals("OAuth access", http.requests.last().authorization)
        assertTrue(http.requests[1].url.endsWith("&overwrite=false"))
        assertNull(http.requests[2].authorization)
        assertEquals("application/pdf", http.requests[2].contentType)
        assertArrayEquals(document.file.readBytes(), http.requests[2].body)
        assertEquals(listOf(document.size), bytesWritten)
    }

    @Test
    fun yandexRejectsUntrustedUploadHost() {
        val http = Exchanges(
            CloudResponse(404),
            CloudResponse(200, """{"href":"https://up.disk.yandex.net.other.example/upload","method":"PUT"}"""),
        )
        assertThrows(CloudFailure::class.java) {
            YandexDrive(http).upload("access", CloudService.YANDEX.root, document())
        }
        assertEquals(listOf("GET", "GET"), http.requests.map { it.method })
    }

    @Test
    fun yandexRejectsConfirmationWithWrongHash() {
        val document = document()
        val http = Exchanges(
            CloudResponse(404),
            CloudResponse(200, """{"href":"https://up.disk.yandex.net/upload","method":"PUT"}"""),
            CloudResponse(201),
            yandexFile(document, sha256 = "stale"),
        )
        assertThrows(CloudFailure::class.java) {
            YandexDrive(http).upload("access", CloudService.YANDEX.root, document)
        }
        assertEquals(4, http.requests.size)
    }

    @Test
    fun googleRetainsReservedIdWhenRetryingAfterUncertainUpload() {
        val document = document()
        val parent = CloudFolder("folder-a", "Сканирование")
        val http = Exchanges(
            CloudResponse(200, """{"ids":["file-a"]}"""),
            CloudResponse(404),
            CloudResponse(200, location = "https://www.googleapis.com/upload/drive/v3/files?upload_id=ticket"),
            CloudResponse(308),
            CloudResponse(404),
            CloudResponse(
                200, """{"id":"file-a","name":"Sky test.pdf","size":"${document.size}",
                    "md5Checksum":"${document.md5}","parents":["folder-a"]}""",
            ),
        )
        val drive = GoogleDrive(http)
        assertThrows(CloudFailure::class.java) { drive.upload("access", parent, document) }
        drive.upload("access", parent, document)

        assertEquals(listOf("GET", "GET", "POST", "PUT", "GET", "GET"), http.requests.map { it.method })
        assertEquals("Bearer access", http.requests[3].authorization)
        val metadata = JSONObject(String(requireNotNull(http.requests[2].body), Charsets.UTF_8))
        assertEquals("file-a", metadata.getString("id"))
        assertEquals("folder-a", metadata.getJSONArray("parents").getString(0))
        assertEquals(document.size.toString(), http.requests[2].headers["X-Upload-Content-Length"])
        assertArrayEquals(document.file.readBytes(), http.requests[3].body)
        assertEquals(http.requests[4].url, http.requests[5].url)
    }

    @Test
    fun yandexListingSkipsFilesAndAdvancesByEveryEntry() {
        val http = Exchanges(
            CloudResponse(200, """{"_embedded":{"items":[{"type":"file"},{"type":"dir",
                "path":"disk:/Книги","name":"Книги"}],"total":8}}"""),
        )
        val page = YandexDrive(http).folders("access", CloudService.YANDEX.root, "5")
        assertEquals(listOf(CloudFolder("disk:/Книги", "Книги")), page.folders)
        assertEquals("7", page.next)
        assertTrue(URI(http.requests.single().url).query.contains("offset=5"))
    }

    private fun document() = CloudDocument(
        temporary.newFile().apply { writeText("%PDF-1.7\nTest\n%%EOF") }, "Sky test.pdf",
    )

    private fun yandexFile(document: CloudDocument, sha256: String = document.sha256) = CloudResponse(
        200, """{"type":"file","name":"${document.name}","size":${document.size},"sha256":"$sha256"}""",
    )

    private class Exchanges(vararg responses: CloudResponse) : CloudTransport {
        private val remaining = ArrayDeque(responses.asList())
        val requests = mutableListOf<Exchange>()

        override fun exchange(
            url: String,
            method: String,
            authorization: String?,
            headers: Map<String, String>,
            body: CloudBody?,
        ): CloudResponse {
            val payload = body?.let { ByteArrayOutputStream().apply(it.write).toByteArray() }
            requests += Exchange(url, method, authorization, headers, body?.type, payload)
            return remaining.removeFirst()
        }
    }

    private data class Exchange(
        val url: String,
        val method: String,
        val authorization: String?,
        val headers: Map<String, String>,
        val contentType: String?,
        val body: ByteArray?,
    )
}
