package com.example.apkinspector.model

/** One saved analysis, stored in Firestore at users/{uid}/analyses/{packageName}. */
data class AnalysisRecord(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val apkSizeBytes: Long,
    val totalEntries: Int,
    val dexFiles: Int,
    val nativeLibraries: Int,
    val analyzedAtMillis: Long,
    val starred: Boolean = false
)
