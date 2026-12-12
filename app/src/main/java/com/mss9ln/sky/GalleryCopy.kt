package com.mss9ln.sky

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

internal object GalleryCopy {
    val legacyPermissions = arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)

    fun canSave(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
        legacyPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    fun save(context: Context, source: File) {
        val date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val name = "Sky-$date-" + UUID.randomUUID().toString().take(8) + ".jpg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val entry = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Sky")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val result = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, entry)
                ?: throw IOException("Галерея недоступна")
            try {
                val output = resolver.openOutputStream(result) ?: throw IOException("Галерея недоступна")
                output.use { stream -> source.inputStream().use { it.copyTo(stream) } }
                val saved = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                check(resolver.update(result, saved, null, null) == 1)
            } catch (error: Exception) {
                runCatching { resolver.delete(result, null, null) }
                throw error
            }
        } else {
            saveLegacy(context, source, name)
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, source: File, name: String) {
        val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Sky")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Галерея недоступна")
        val temporary = File.createTempFile("Sky-", ".tmp", directory)
        val saved = File(directory, name)
        try {
            source.inputStream().use { input -> temporary.outputStream().use { input.copyTo(it) } }
            if (!temporary.renameTo(saved)) throw IOException("Фото не записалось")
            MediaScannerConnection.scanFile(context, arrayOf(saved.path), arrayOf("image/jpeg"), null)
        } finally {
            temporary.delete()
        }
    }
}
