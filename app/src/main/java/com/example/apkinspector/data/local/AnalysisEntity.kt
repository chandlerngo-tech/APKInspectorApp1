package com.example.apkinspector.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One row per analyzed APK, keyed by its source key (pkg:… or file:…),
 * so analyzing the same APK again updates the row instead of adding a duplicate.
 */
@Entity(tableName = "analyses")
data class AnalysisEntity(
    @PrimaryKey val sourceKey: String,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val apkSizeBytes: Long,
    val totalEntries: Int,
    val dexFiles: Int,
    val nativeLibraries: Int,
    val isImported: Boolean,
    val analyzedAtMillis: Long,
    val starred: Boolean = false
)
