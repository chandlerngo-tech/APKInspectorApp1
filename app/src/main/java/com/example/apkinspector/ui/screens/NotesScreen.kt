package com.example.apkinspector.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apkinspector.model.Note
import com.example.apkinspector.ui.components.ErrorWithRetry
import com.example.apkinspector.ui.components.UserMessageEffect
import com.example.apkinspector.ui.components.formatDate
import com.example.apkinspector.viewmodel.NotesUiState
import com.example.apkinspector.viewmodel.NotesViewModel

@Composable
fun NotesRoute(
    onBack: () -> Unit,
    viewModel: NotesViewModel = viewModel(factory = NotesViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    NotesScreen(
        state = state,
        onBack = onBack,
        onRetry = viewModel::loadNotes,
        onAddNote = viewModel::openNewNote,
        onEditNote = viewModel::openEditor,
        onDismissEditor = viewModel::closeEditor,
        onSaveNote = viewModel::saveNote,
        onTogglePinned = viewModel::togglePinned,
        onDeleteNote = viewModel::deleteNote,
        onMessageShown = viewModel::userMessageShown
    )
}

@Composable
fun NotesScreen(
    state: NotesUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onAddNote: () -> Unit,
    onEditNote: (Note) -> Unit,
    onDismissEditor: () -> Unit,
    onSaveNote: (title: String, body: String) -> Unit,
    onTogglePinned: (Note) -> Unit,
    onDeleteNote: (Note) -> Unit,
    onMessageShown: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    UserMessageEffect(state.userMessage, snackbarHostState, onMessageShown)

    // Purely UI state owned by this composable: which note is awaiting delete confirmation.
    var pendingDelete by remember { mutableStateOf<Note?>(null) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onAddNote) { Text("Add note") }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(onClick = onBack) { Text("Back") }

            Text("Analyst Notes", style = MaterialTheme.typography.headlineMedium)
            Text(state.packageName, style = MaterialTheme.typography.labelLarge)

            when {
                state.isLoading -> CircularProgressIndicator()

                state.errorMessage != null -> ErrorWithRetry(state.errorMessage, onRetry)

                state.notes.isEmpty() ->
                    Text("No notes for this app yet. Tap \"Add note\" to write one.")

                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 88.dp)
                ) {
                    items(state.notes, key = { it.id ?: it.hashCode() }) { note ->
                        NoteCard(
                            note = note,
                            onTogglePinned = { onTogglePinned(note) },
                            onEdit = { onEditNote(note) },
                            onDelete = { pendingDelete = note }
                        )
                    }
                }
            }
        }
    }

    if (state.isEditorOpen) {
        NoteEditorDialog(
            note = state.editingNote,
            isSaving = state.isSaving,
            onDismiss = onDismissEditor,
            onSave = onSaveNote
        )
    }

    pendingDelete?.let { note ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete note?") },
            text = { Text("\"${note.title}\" will be removed from the notes server.") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteNote(note)
                    pendingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun NoteCard(
    note: Note,
    onTogglePinned: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                (if (note.pinned) "📌 " else "") + note.title,
                style = MaterialTheme.typography.titleMedium
            )
            if (note.body.isNotBlank()) {
                Text(note.body, modifier = Modifier.padding(top = 4.dp))
            }
            if (note.updatedAt > 0) {
                Text(
                    "Updated ${formatDate(note.updatedAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Row {
                TextButton(onClick = onTogglePinned) { Text(if (note.pinned) "Unpin" else "Pin") }
                TextButton(onClick = onEdit) { Text("Edit") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

/** Text being typed is local UI state; it goes to the ViewModel only when the user taps Save. */
@Composable
private fun NoteEditorDialog(
    note: Note?,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    // rememberSaveable keeps the draft across rotation.
    var title by rememberSaveable(note?.id) { mutableStateOf(note?.title.orEmpty()) }
    var body by rememberSaveable(note?.id) { mutableStateOf(note?.body.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (note == null) "New note" else "Edit note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("Details") },
                    minLines = 3
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title, body) }, enabled = !isSaving) {
                Text(if (isSaving) "Saving…" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
