package com.example.apkinspector.model

/**
 * Totals computed from an APK's archive entries.
 * Built on Dispatchers.Default because it is CPU work over up to 10,000 entries.
 */
data class ApkSummary(
    val totalEntries: Int,
    val dexFiles: Int,
    val nativeLibraries: Int,
    val abis: List<String>,
    val resourceFiles: Int,
    val uncompressedBytes: Long
)
