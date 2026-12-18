package com.example.apkinspector.data

import com.example.apkinspector.model.ApkFileEntry
import com.example.apkinspector.model.ApkSummary
import java.io.File
import java.util.zip.ZipFile

class ApkAnalyzer {

    /** Blocking file I/O: call from Dispatchers.IO. */
    fun analyze(apkPath: String): List<ApkFileEntry> {
        val file = File(apkPath)

        require(file.exists()) {
            "APK file does not exist."
        }

        require(file.isFile) {
            "Selected path is not a file."
        }

        ZipFile(file).use { zip ->
            return zip.entries().asSequence()
                .take(MAX_ENTRIES)
                .map { entry ->
                    ApkFileEntry(
                        name = entry.name,
                        size = entry.size,
                        compressedSize = entry.compressedSize,
                        isDirectory = entry.isDirectory
                    )
                }
                .toList()
        }
    }

    /** Pure CPU work over the entry list: call from Dispatchers.Default. */
    fun summarize(entries: List<ApkFileEntry>): ApkSummary {
        val nativeLibs = entries.filter {
            it.name.startsWith("lib/") && it.name.endsWith(".so")
        }

        return ApkSummary(
            totalEntries = entries.size,
            dexFiles = entries.count {
                it.name.matches(Regex("classes\\d*\\.dex"))
            },
            nativeLibraries = nativeLibs.size,
            abis = nativeLibs.map { it.name.split("/")[1] }.distinct().sorted(),
            resourceFiles = entries.count { it.name.startsWith("res/") },
            uncompressedBytes = entries.sumOf { maxOf(it.size, 0L) }
        )
    }

    companion object {
        const val MAX_ENTRIES = 10_000
    }
}
