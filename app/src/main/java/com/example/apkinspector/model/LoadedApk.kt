package com.example.apkinspector.model

/** Identity and basic facts about an APK, from PackageManager. */
data class ApkInfo(
    val source: ApkSource,
    val apkPath: String,
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val sizeBytes: Long,
    /** Split APKs (config.xxhdpi, config.arm64_v8a, …) for installed apps. */
    val splitApkPaths: List<String>
) {
    val isInstalled: Boolean get() = source is ApkSource.Installed
}

/** The first, cheap level of analysis: identity + archive listing + totals. */
data class LoadedApk(
    val info: ApkInfo,
    val entries: List<ApkFileEntry>,
    val summary: ApkSummary
)
