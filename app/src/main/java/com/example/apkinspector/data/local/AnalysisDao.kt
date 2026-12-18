package com.example.apkinspector.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AnalysisDao {

    /** Room re-emits this Flow every time the table changes. */
    @Query(
        """
        SELECT * FROM analyses
        WHERE appName LIKE '%' || :query || '%' OR packageName LIKE '%' || :query || '%'
        ORDER BY starred DESC, analyzedAtMillis DESC
        """
    )
    fun observe(query: String): Flow<List<AnalysisEntity>>

    @Query("SELECT COUNT(*) FROM analyses")
    fun observeCount(): Flow<Int>

    @Query("SELECT starred FROM analyses WHERE sourceKey = :key")
    suspend fun isStarred(key: String): Boolean?

    @Upsert
    suspend fun upsert(entity: AnalysisEntity)

    @Query("UPDATE analyses SET starred = :starred WHERE sourceKey = :key")
    suspend fun setStarred(key: String, starred: Boolean)

    @Query("DELETE FROM analyses WHERE sourceKey = :key")
    suspend fun delete(key: String)

    @Query("SELECT sourceKey FROM analyses WHERE isImported = 1")
    suspend fun importedKeys(): List<String>

    @Query("DELETE FROM analyses")
    suspend fun deleteAll()
}
