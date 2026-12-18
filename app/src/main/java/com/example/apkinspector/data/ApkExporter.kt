package com.example.apkinspector.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkExporter(private val context: Context) {

    suspend fun export(sourcePath: String, destination: Uri) =
        withContext(Dispatchers.IO) {
            val source = File(sourcePath)

            require(source.isFile) {
                "Source APK does not exist."
            }

            val output = context.contentResolver
                .openOutputStream(destination)
                ?: error("Unable to open destination.")

            output.use { outputStream ->
                source.inputStream().use { input ->
                    input.copyTo(outputStream)
                }
            }
        }

    /**
     * Apps installed from Google Play are often split into a base APK plus
     * configuration splits. All of them are needed to reinstall the app, so
     * this writes them into one .zip (installable with `adb install-multiple`).
     */
    suspend fun exportBundle(paths: List<String>, destination: Uri) =
        withContext(Dispatchers.IO) {
            val output = context.contentResolver.openOutputStream(destination)
                ?: error("Unable to open destination.")

            ZipOutputStream(output).use { zip ->
                for (path in paths) {
                    val file = File(path)
                    require(file.isFile) { "Missing ${file.name}" }
                    zip.putNextEntry(ZipEntry(file.name))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
}
