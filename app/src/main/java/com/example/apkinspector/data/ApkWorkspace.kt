package com.example.apkinspector.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.apkinspector.data.dex.DexIndex
import com.example.apkinspector.data.dex.DexLoader
import com.example.apkinspector.data.dex.XrefIndex
import com.example.apkinspector.data.manifest.ManifestAnalyzer
import com.example.apkinspector.data.nativelib.ElfFile
import com.example.apkinspector.data.nativelib.ElfParser
import com.example.apkinspector.model.ApkInfo
import com.example.apkinspector.model.ApkSource
import com.example.apkinspector.model.LoadedApk
import com.example.apkinspector.model.ManifestReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

/**
 * App-wide cache of APK analyses, shared by every analysis screen.
 *
 * Opening an APK's Manifest, DEX or Native screen reuses work already done for
 * the same APK instead of re-reading the file. Each kind of result is computed
 * once, on demand (DEX parsing only happens if the user opens the DEX explorer).
 * Only the most recently used APKs are kept, to bound memory use.
 */
/** Copies an APK the user picked into app storage. A separate interface so ViewModels can be tested with a fake. */
fun interface ApkImporter {
    suspend fun importApk(uri: Uri): ApkSource
}

class ApkWorkspace(context: Context) : ApkImporter {

    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager
    private val analyzer = ApkAnalyzer()
    private val importDir = File(appContext.filesDir, "imports")

    /** A value computed at most once, even when several screens ask at the same time. */
    private class Slot<T : Any> {
        private val mutex = Mutex()
        @Volatile private var value: T? = null

        suspend fun get(compute: suspend () -> T): T =
            value ?: mutex.withLock { value ?: compute().also { value = it } }
    }

    private class Session {
        val loaded = Slot<LoadedApk>()
        val manifest = Slot<ManifestReport>()
        val dex = Slot<DexIndex>()
        val xrefs = Slot<XrefIndex>()
        val elf = HashMap<String, Slot<ElfFile>>()
    }

    private val sessions = object : LinkedHashMap<String, Session>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Session>?) =
            size > MAX_SESSIONS
    }

    private fun session(key: String): Session = synchronized(sessions) {
        sessions.getOrPut(key) { Session() }
    }

    suspend fun load(key: String): LoadedApk = session(key).loaded.get {
        withContext(Dispatchers.IO) {
            val info = resolve(ApkSource.fromKey(key))
            val entries = analyzer.analyze(info.apkPath)
            val summary = withContext(Dispatchers.Default) { analyzer.summarize(entries) }
            LoadedApk(info, entries, summary)
        }
    }

    suspend fun manifest(key: String): ManifestReport = session(key).manifest.get {
        val info = load(key).info
        withContext(Dispatchers.IO) { ManifestAnalyzer(pm).analyze(info) }
    }

    suspend fun dex(key: String): DexIndex = session(key).dex.get {
        val loaded = load(key)
        withContext(Dispatchers.IO) { DexLoader().load(loaded.info.apkPath) }
    }

    /** Callers / string-usage index: a full pass over every method, so it's built separately. */
    suspend fun xrefs(key: String): XrefIndex = session(key).xrefs.get {
        val dex = dex(key)
        withContext(Dispatchers.Default) { XrefIndex.build(dex) }
    }

    suspend fun elf(key: String, libPath: String): ElfFile {
        val session = session(key)
        val slot = synchronized(session.elf) { session.elf.getOrPut(libPath) { Slot() } }
        return slot.get {
            val apkPath = load(key).info.apkPath
            withContext(Dispatchers.IO) {
                ZipFile(apkPath).use { zip ->
                    val entry = zip.getEntry(libPath) ?: error("$libPath not found in APK")
                    require(entry.size <= MAX_NATIVE_LIB_BYTES) {
                        "Library is larger than ${MAX_NATIVE_LIB_BYTES / (1024 * 1024)} MB"
                    }
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    ElfParser().parse(libPath, bytes)
                }
            }
        }
    }

    /**
     * Copies an APK the user picked with the Storage Access Framework into app
     * storage, so it can be opened with ZipFile and reopened later from history.
     */
    override suspend fun importApk(uri: Uri): ApkSource.Imported = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: "imported.apk"
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val fileName = "${System.currentTimeMillis()}_$safeName"

        importDir.mkdirs()
        val target = File(importDir, fileName)
        resolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { input.copyTo(it) }
        } ?: error("Unable to read the selected file")

        if (archiveInfo(target.path, 0) == null) {
            target.delete()
            error("\"$displayName\" is not a valid APK")
        }
        ApkSource.Imported(fileName)
    }

    /** Removes an imported copy (used when its history entry is deleted). */
    suspend fun deleteImport(key: String): Unit = withContext(Dispatchers.IO) {
        val source = ApkSource.fromKey(key)
        if (source is ApkSource.Imported) File(importDir, source.fileName).delete()
        synchronized(sessions) { sessions.remove(key) }
        Unit
    }

    private fun resolve(source: ApkSource): ApkInfo = when (source) {
        is ApkSource.Installed -> {
            val pkg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(source.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(source.packageName, 0)
            }
            pkg.toApkInfo(source, pkg.applicationInfo?.sourceDir ?: error("No APK path"))
        }

        is ApkSource.Imported -> {
            val file = File(importDir, source.fileName)
            require(file.isFile) { "The imported APK file is no longer available" }
            val pkg = archiveInfo(file.path, 0) ?: error("Not a valid APK")
            // Archive info needs its source paths set before labels can be loaded.
            pkg.applicationInfo?.apply {
                sourceDir = file.path
                publicSourceDir = file.path
            }
            pkg.toApkInfo(source, file.path)
        }
    }

    private fun archiveInfo(path: String, flags: Int): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(path, flags)
        }

    private fun PackageInfo.toApkInfo(source: ApkSource, path: String): ApkInfo {
        val app = applicationInfo
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode
        else @Suppress("DEPRECATION") versionCode.toLong()
        return ApkInfo(
            source = source,
            apkPath = path,
            label = app?.let { pm.getApplicationLabel(it).toString() } ?: packageName,
            packageName = packageName,
            versionName = versionName ?: "Unknown",
            versionCode = code,
            minSdk = app?.minSdkVersion ?: 0,
            targetSdk = app?.targetSdkVersion ?: 0,
            sizeBytes = File(path).length(),
            splitApkPaths = app?.splitSourceDirs?.toList().orEmpty()
        )
    }

    companion object {
        private const val MAX_SESSIONS = 3
        private const val MAX_NATIVE_LIB_BYTES = 96L * 1024 * 1024
    }
}
