package com.example.apkinspector.data

import com.example.apkinspector.data.remote.NotesApi
import com.example.apkinspector.data.remote.PinnedPatch
import com.example.apkinspector.model.Note
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface NotesRepository {
    /** Where notes are stored, shown in error messages. */
    val serverUrl: String

    suspend fun getNotes(packageName: String): List<Note>
    suspend fun create(packageName: String, title: String, body: String): Note
    suspend fun replace(note: Note): Note
    suspend fun setPinned(id: Int, pinned: Boolean): Note
    suspend fun delete(id: Int)
}

class NetworkNotesRepository(
    private val api: NotesApi,
    override val serverUrl: String
) : NotesRepository {

    override suspend fun getNotes(packageName: String): List<Note> =
        withContext(Dispatchers.IO) {
            api.getNotes(packageName)
        }

    override suspend fun create(
        packageName: String,
        title: String,
        body: String
    ): Note = withContext(Dispatchers.IO) {
        api.createNote(
            Note(
                packageName = packageName,
                title = title,
                body = body,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    override suspend fun replace(note: Note): Note =
        withContext(Dispatchers.IO) {
            val id = requireNotNull(note.id) { "Note has no id yet" }
            api.replaceNote(id, note.copy(updatedAt = System.currentTimeMillis()))
        }

    override suspend fun setPinned(id: Int, pinned: Boolean): Note =
        withContext(Dispatchers.IO) {
            api.updatePinned(id, PinnedPatch(pinned, System.currentTimeMillis()))
        }

    override suspend fun delete(id: Int) {
        withContext(Dispatchers.IO) {
            val response = api.deleteNote(id)
            if (!response.isSuccessful) {
                error("Delete failed: HTTP ${response.code()}")
            }
        }
    }
}
