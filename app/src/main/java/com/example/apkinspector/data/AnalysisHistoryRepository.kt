package com.example.apkinspector.data

import com.example.apkinspector.model.AnalysisRecord
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Saved analyses in Cloud Firestore.
 * Path: users/{uid}/analyses/{packageName}. Using the package name as the
 * document ID means analyzing the same app again updates its record.
 */
interface AnalysisHistoryRepository {
    fun observeHistory(uid: String): Flow<List<AnalysisRecord>>
    suspend fun save(uid: String, record: AnalysisRecord)
    suspend fun setStarred(uid: String, packageName: String, starred: Boolean)
    suspend fun delete(uid: String, packageName: String)
}

class FirestoreHistoryRepository : AnalysisHistoryRepository {

    // Only touched after the user has signed in, so Firebase is initialized by then.
    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }

    private fun analyses(uid: String): CollectionReference =
        db.collection("users").document(uid).collection("analyses")

    /** Real-time updates: a snapshot listener adapted into a Flow. */
    override fun observeHistory(uid: String): Flow<List<AnalysisRecord>> =
        callbackFlow {
            val registration = analyses(uid)
                .orderBy("analyzedAtMillis", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    trySend(snapshot?.documents?.mapNotNull { it.toRecord() }.orEmpty())
                }
            // Remove the listener when the collector stops (e.g. ViewModel cleared).
            awaitClose { registration.remove() }
        }

    override suspend fun save(uid: String, record: AnalysisRecord) {
        analyses(uid).document(record.packageName).set(
            mapOf(
                "packageName" to record.packageName,
                "appName" to record.appName,
                "versionName" to record.versionName,
                "versionCode" to record.versionCode,
                "apkSizeBytes" to record.apkSizeBytes,
                "totalEntries" to record.totalEntries,
                "dexFiles" to record.dexFiles,
                "nativeLibraries" to record.nativeLibraries,
                "analyzedAtMillis" to record.analyzedAtMillis,
                "starred" to record.starred
            )
        ).await()
    }

    override suspend fun setStarred(uid: String, packageName: String, starred: Boolean) {
        // update() changes one field and fails if the document doesn't exist.
        analyses(uid).document(packageName).update("starred", starred).await()
    }

    override suspend fun delete(uid: String, packageName: String) {
        analyses(uid).document(packageName).delete().await()
    }

    private fun DocumentSnapshot.toRecord(): AnalysisRecord? {
        val pkg = getString("packageName") ?: return null
        return AnalysisRecord(
            packageName = pkg,
            appName = getString("appName") ?: pkg,
            versionName = getString("versionName") ?: "Unknown",
            versionCode = getLong("versionCode") ?: 0L,
            apkSizeBytes = getLong("apkSizeBytes") ?: 0L,
            totalEntries = getLong("totalEntries")?.toInt() ?: 0,
            dexFiles = getLong("dexFiles")?.toInt() ?: 0,
            nativeLibraries = getLong("nativeLibraries")?.toInt() ?: 0,
            analyzedAtMillis = getLong("analyzedAtMillis") ?: 0L,
            starred = getBoolean("starred") ?: false
        )
    }
}
