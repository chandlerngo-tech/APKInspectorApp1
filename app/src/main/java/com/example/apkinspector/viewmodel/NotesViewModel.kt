package com.example.apkinspector.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.apkinspector.data.NotesRepository
import com.example.apkinspector.di.appContainer
import com.example.apkinspector.model.Note
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.io.IOException

data class NotesUiState(
    val packageName: String = "",
    val isLoading: Boolean = true,
    val notes: List<Note> = emptyList(),
    val errorMessage: String? = null,
    /** Dialog state: open with null = new note, open with a note = editing it. */
    val isEditorOpen: Boolean = false,
    val editingNote: Note? = null,
    val isSaving: Boolean = false,
    val userMessage: String? = null
)

/**
 * Retrofit CRUD: every change goes to the server first, then the
 * server's response updates the StateFlow (UI -> ViewModel -> Retrofit -> server -> UI).
 */
class NotesViewModel(
    savedStateHandle: SavedStateHandle,
    private val repository: NotesRepository
) : ViewModel() {

    private val packageName: String = checkNotNull(savedStateHandle["packageName"])

    private val _uiState = MutableStateFlow(NotesUiState(packageName = packageName))
    val uiState: StateFlow<NotesUiState> = _uiState.asStateFlow()

    init {
        loadNotes()
    }

    /** Read: GET /notes?packageName=... */
    fun loadNotes() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val notes = repository.getNotes(packageName)
                _uiState.update { it.copy(isLoading = false, notes = notes.sortedForDisplay()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, errorMessage = describe(e)) }
            }
        }
    }

    fun openNewNote() {
        _uiState.update { it.copy(isEditorOpen = true, editingNote = null) }
    }

    fun openEditor(note: Note) {
        _uiState.update { it.copy(isEditorOpen = true, editingNote = note) }
    }

    fun closeEditor() {
        _uiState.update { it.copy(isEditorOpen = false, editingNote = null) }
    }

    /** Create (POST) a new note, or replace (PUT) the one being edited. */
    fun saveNote(title: String, body: String) {
        if (title.isBlank()) {
            _uiState.update { it.copy(userMessage = "A note needs a title") }
            return
        }
        val editing = _uiState.value.editingNote

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val saved = if (editing == null) {
                    repository.create(packageName, title.trim(), body.trim())
                } else {
                    repository.replace(editing.copy(title = title.trim(), body = body.trim()))
                }
                _uiState.update { state ->
                    val others = state.notes.filterNot { it.id == saved.id }
                    state.copy(
                        isSaving = false,
                        isEditorOpen = false,
                        editingNote = null,
                        notes = (others + saved).sortedForDisplay(),
                        userMessage = if (editing == null) "Note created" else "Note updated"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false, userMessage = describe(e)) }
            }
        }
    }

    /** Partial update (PATCH): only the pinned flag is sent. */
    fun togglePinned(note: Note) {
        val id = note.id ?: return
        viewModelScope.launch {
            try {
                val updated = repository.setPinned(id, !note.pinned)
                _uiState.update { state ->
                    state.copy(
                        notes = state.notes
                            .map { if (it.id == id) updated else it }
                            .sortedForDisplay()
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(userMessage = describe(e)) }
            }
        }
    }

    /** Delete: DELETE /notes/{id}; the list changes only after the server confirms. */
    fun deleteNote(note: Note) {
        val id = note.id ?: return
        viewModelScope.launch {
            try {
                repository.delete(id)
                _uiState.update { state ->
                    state.copy(
                        notes = state.notes.filterNot { it.id == id },
                        userMessage = "Note deleted"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(userMessage = describe(e)) }
            }
        }
    }

    fun userMessageShown() {
        _uiState.update { it.copy(userMessage = null) }
    }

    private fun List<Note>.sortedForDisplay(): List<Note> =
        sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.updatedAt })

    private fun describe(e: Exception): String = when (e) {
        is IOException ->
            "Can't reach the notes server at ${repository.serverUrl}. Is json-server running?"
        is HttpException -> "Notes server returned HTTP ${e.code()}"
        else -> e.message ?: "Something went wrong"
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                NotesViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    repository = appContainer().notesRepository
                )
            }
        }
    }
}
