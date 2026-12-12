package com.mss9ln.sky

import android.app.Application
import java.io.File
import java.io.IOException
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
            .filter { it.isDirectory && isAdditional(it.name) && File(it, "pages.json").isFile }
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
        if (!directory(id).mkdirs()) throw IOException("Черновик не создан")
        return id
    }

    fun discardUnwritten(id: String) {
        val folder = directory(id)
        if (isAdditional(id) && number(id) == 0 && !File(folder, "pages.json").exists()) {
            File(folder, "sources").delete()
            folder.delete()
        }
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
        val stored = preferences.edit().putString("active", id)
            .putInt("lastNumber", maxOf(serial, next)).putInt("$id.number", next)
            .putString("$id.page", page).putInt("$id.count", count).commit()
        if (!stored) throw IOException("Не удалось выбрать черновик")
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
    }
}
