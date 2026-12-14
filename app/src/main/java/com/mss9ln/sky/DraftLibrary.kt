package com.mss9ln.sky

import android.app.Application
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID

internal data class DraftSummary(val id: String, val number: Int, val pageCount: Int) {
    val title get() = "Черновик $number"
}

internal class DraftLibrary(application: Application) {
    private val storage = application.noBackupFilesDir
    private val others = File(storage, "drafts")
    private val preferences = application.getSharedPreferences("draft-library", 0)

    fun active(): String = preferences.getString("active", null)
        ?.takeIf { it == FIRST || isAdditional(it) && directory(it).isDirectory }
        ?: FIRST

    fun list(): List<DraftSummary> {
        val ids = listOf(FIRST) + others.listFiles().orEmpty()
            .filter { folder ->
                isAdditional(folder.name) && Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS) &&
                    (Files.isRegularFile(File(folder, DRAFT_INDEX).toPath(), NOFOLLOW_LINKS) ||
                        Files.isRegularFile(File(folder, LEGACY_DRAFT_INDEX).toPath(), NOFOLLOW_LINKS))
            }
            .map(File::getName).sorted()
        val numbers = ids.associateWith(::number)
        var fallback = (numbers.values.maxOrNull() ?: 1) + 1
        return ids.map { id ->
            DraftSummary(id, numbers.getValue(id).takeIf { it > 0 } ?: fallback++, preferences.getInt("$id.count", 0))
        }.sortedBy(DraftSummary::number)
    }

    fun open(id: String): DocumentStore = DocumentStore(directory(id))

    fun create(): String {
        val id = UUID.randomUUID().toString()
        val folder = directory(id)
        if (!folder.mkdirs()) throw IOException("Черновик не создан")
        try {
            if (!File(folder, CREATING).createNewFile()) throw IOException("Черновик не создан")
        } catch (error: IOException) {
            folder.delete()
            throw error
        }
        return id
    }

    fun discardAbandoned() {
        others.listFiles().orEmpty().filter { it.isDirectory }.forEach { discardUnwritten(it.name) }
    }

    fun discardUnwritten(id: String) {
        if (!isAdditional(id) || id == active() || number(id) != 0) return
        val folder = directory(id)
        val marker = File(folder, CREATING)
        if (Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS) && Files.isRegularFile(marker.toPath(), NOFOLLOW_LINKS) &&
            isUnwritten(folder)
        ) {
            // Keep the marker until the contents are gone so startup can resume cleanup.
            val files = folder.listFiles() ?: return
            if (files.filterNot { it == marker }.all(File::deleteRecursively) && marker.delete()) folder.delete()
        }
    }

    private fun isUnwritten(folder: File): Boolean {
        if (!Files.notExists(File(folder, LEGACY_DRAFT_INDEX).toPath(), NOFOLLOW_LINKS)) return false
        val index = File(folder, DRAFT_INDEX).toPath()
        if (Files.notExists(index, NOFOLLOW_LINKS)) return true
        if (!Files.isRegularFile(index, NOFOLLOW_LINKS) || File(folder, "sources").list()?.isEmpty() != true) return false
        return runCatching { Files.size(index) == 2L && Files.readAllBytes(index).contentEquals("[]".toByteArray()) }
            .getOrDefault(false)
    }

    fun position(id: String): String? = preferences.getString("$id.page", null)

    fun remember(id: String, page: String?, count: Int) {
        if (position(id) == page && preferences.getInt("$id.count", 0) == count) return
        preferences.edit().putString("$id.page", page).putInt("$id.count", count).apply()
    }

    fun activate(id: String, page: String?, count: Int) {
        val folder = directory(id)
        if (!folder.isDirectory) throw IOException("Черновик недоступен")
        val serial = preferences.getInt("lastNumber", 1)
        val next = number(id).takeIf { it > 0 } ?: serial + 1
        val previous = preferences.all
        val stored = preferences.edit().putString("active", id)
            .putInt("lastNumber", maxOf(serial, next)).putInt("$id.number", next)
            .putString("$id.page", page).putInt("$id.count", count).commit()
        if (!stored) {
            // A failed commit still changed the in-memory values used by later edits.
            val rollback = preferences.edit()
            for (key in listOf("active", "lastNumber", "$id.number", "$id.page", "$id.count")) {
                when (val value = previous[key]) {
                    is String -> rollback.putString(key, value)
                    is Int -> rollback.putInt(key, value)
                    else -> rollback.remove(key)
                }
            }
            rollback.apply()
            throw IOException("Не удалось выбрать черновик")
        }
        File(folder, CREATING).delete()
    }

    private fun directory(id: String): File {
        if (id == FIRST) return File(storage, "document")
        require(isAdditional(id))
        return File(others, id)
    }

    private fun number(id: String): Int = if (id == FIRST) 1 else preferences.getInt("$id.number", 0)

    private fun isAdditional(id: String): Boolean =
        runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

    companion object {
        const val FIRST = "first"
        private const val CREATING = ".creating"
    }
}
