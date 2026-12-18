package com.example.apkinspector.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apkinspector.ui.components.AsyncContent
import com.example.apkinspector.ui.components.ErrorWithRetry
import com.example.apkinspector.ui.components.MonoText
import com.example.apkinspector.ui.components.ScreenHeader
import com.example.apkinspector.ui.components.formatBytes
import com.example.apkinspector.viewmodel.ArchiveItem
import com.example.apkinspector.viewmodel.ArchiveUiState
import com.example.apkinspector.viewmodel.ArchiveViewModel
import com.example.apkinspector.viewmodel.FileContent
import com.example.apkinspector.viewmodel.FileViewerViewModel

@Composable
fun ArchiveRoute(
    onBack: () -> Unit,
    onOpenFile: (path: String) -> Unit,
    viewModel: ArchiveViewModel = viewModel(factory = ArchiveViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()

    // Inside a folder, the system back gesture goes up one level instead of leaving the screen.
    BackHandler(enabled = state.directory.isNotEmpty() && filter.isEmpty()) { viewModel.goUp() }

    ArchiveScreen(
        state = state,
        filter = filter,
        onBack = { if (!viewModel.goUp()) onBack() },
        onRetry = viewModel::load,
        onFilterChange = viewModel::onFilterChange,
        onItemClick = { item -> if (item.isDirectory) viewModel.openDirectory(item.path) else onOpenFile(item.path) }
    )
}

@Composable
fun ArchiveScreen(
    state: ArchiveUiState,
    filter: String,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onFilterChange: (String) -> Unit,
    onItemClick: (ArchiveItem) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader("Archive files", onBack, "/" + state.directory)
        OutlinedTextField(
            value = filter,
            onValueChange = onFilterChange,
            label = { Text("Filter all files by name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        )
        when {
            state.isLoading -> CircularProgressIndicator(modifier = Modifier.padding(24.dp))
            state.errorMessage != null -> ErrorWithRetry(state.errorMessage, onRetry, Modifier.padding(16.dp))
            state.items.isEmpty() -> Text(
                if (state.isSearch) "No files match \"$filter\"." else "This folder is empty.",
                modifier = Modifier.padding(16.dp)
            )
            else -> LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                if (state.truncated) item {
                    Text("Showing the first ${state.items.size} matches.", style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 16.dp))
                }
                items(state.items, key = { it.path }) { item ->
                    ListItem(
                        headlineContent = { Text(if (item.isDirectory) "📁 ${item.name}/" else if (state.isSearch) item.path else item.name) },
                        supportingContent = {
                            Text(
                                if (item.isDirectory) "${item.childCount} files · ${formatBytes(item.size)}"
                                else "${formatBytes(item.size)} · compressed ${formatBytes(item.compressedSize)}"
                            )
                        },
                        modifier = Modifier.clickable { onItemClick(item) }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
fun FileViewerRoute(
    onBack: () -> Unit,
    viewModel: FileViewerViewModel = viewModel(factory = FileViewerViewModel.Factory)
) {
    val content by viewModel.content.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(viewModel.path.substringAfterLast('/'), onBack, viewModel.path)
        AsyncContent(content, onRetry = onBack) { file ->
            val (note, lines) = when (file) {
                is FileContent.Text -> file.note to remember(file) { file.text.lines() }
                is FileContent.Hex -> file.note to file.lines
            }
            Text(note, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp))
            LazyColumn(contentPadding = PaddingValues(16.dp)) {
                items(lines.size) { MonoText(lines[it]) }
            }
        }
    }
}
