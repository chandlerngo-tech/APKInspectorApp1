package com.example.apkinspector.data

import com.example.apkinspector.data.local.AnalysisDao
import com.example.apkinspector.data.local.AnalysisEntity
import com.example.apkinspector.model.LoadedApk
import kotlinx.coroutines.flow.Flow

/** Analysis history stored on the device with Room; works offline and without an account. */
interface LocalHistoryRepository {
    fun observe(query: String): Flow<List<AnalysisEntity>>
    fun observeCount(): Flow<Int>
    suspend fun record(apk: LoadedApk)
    suspend fun setStarred(key: String, starred: Boolean)
    suspend fun delete(key: String)
    suspend fun clear()
}

class RoomHistoryRepository(
    private val dao: AnalysisDao,
    private val workspace: ApkWorkspace
) : LocalHistoryRepository {

    override fun observe(query: String) = dao.observe(query.trim())

    override fun observeCount() = dao.observeCount()

    override suspend fun record(apk: LoadedApk) {
        val info = apk.info
        val key = info.source.key
        dao.upsert(
            AnalysisEntity(
                sourceKey = key,
                appName = info.label,
                packageName = info.packageName,
                versionName = info.versionName,
                versionCode = info.versionCode,
                apkSizeBytes = info.sizeBytes,
                totalEntries = apk.summary.totalEntries,
                dexFiles = apk.summary.dexFiles,
                nativeLibraries = apk.summary.nativeLibraries,
                isImported = !info.isInstalled,
                analyzedAtMillis = System.currentTimeMillis(),
                starred = dao.isStarred(key) ?: false   // keep the star when re-analyzing
            )
        )
    }

    override suspend fun setStarred(key: String, starred: Boolean) = dao.setStarred(key, starred)

    /** Deleting an imported APK's entry also deletes the copy kept in app storage. */
    override suspend fun delete(key: String) {
        dao.delete(key)
        workspace.deleteImport(key)
    }

    override suspend fun clear() {
        dao.importedKeys().forEach { workspace.deleteImport(it) }
        dao.deleteAll()
    }
}
