package com.example.apkinspector.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apkinspector.model.ApkSource
import com.example.apkinspector.model.InstalledApp
import com.example.apkinspector.ui.components.ErrorWithRetry
import com.example.apkinspector.ui.theme.APKInspectorTheme
import com.example.apkinspector.viewmodel.AppListUiState
import com.example.apkinspector.viewmodel.AppListViewModel

/** Stateful entry point: gets the ViewModel and collects its state. */
@Composable
fun AppListRoute(
    onOpenApk: (key: String) -> Unit,
    onNavigateToHistory: () -> Unit,
    viewModel: AppListViewModel = viewModel(factory = AppListViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()

    // Storage Access Framework: let the user pick any APK file (Downloads, Drive, …).
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) viewModel.importApk(uri) }

    // Navigate once the import finished, then tell the ViewModel the event was handled.
    LaunchedEffect(state.openKey) {
        state.openKey?.let { key ->
            onOpenApk(key)
            viewModel.importHandled()
        }
    }

    AppListScreen(
        state = state,
        query = query,
        onQueryChange = viewModel::onQueryChange,
        onRetry = viewModel::loadApps,
        onAppClick = { onOpenApk(ApkSource.Installed(it).key) },
        onHistoryClick = onNavigateToHistory,
        onImportClick = {
            importLauncher.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
        }
    )
}

/** Stateless: state comes down as parameters, events go up as lambdas. */
@Composable
fun AppListScreen(
    state: AppListUiState,
    query: String,
    onQueryChange: (String) -> Unit,
    onRetry: () -> Unit,
    onAppClick: (String) -> Unit,
    onHistoryClick: () -> Unit,
    onImportClick: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            "APK Inspector",
            style = MaterialTheme.typography.headlineMedium
        )

        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text("Search applications") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onImportClick, enabled = !state.isImporting) {
                Text(if (state.isImporting) "Importing…" else "Import APK file")
            }
            OutlinedButton(onClick = onHistoryClick) {
                Text("Analysis History")
            }
        }

        state.importError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }

        if (!state.isLoading && state.errorMessage == null) {
            Text(
                "Showing ${state.apps.size} of ${state.totalApps} apps",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }

        when {
            state.isLoading -> CircularProgressIndicator()

            state.errorMessage != null ->
                ErrorWithRetry(state.errorMessage, onRetry)

            state.apps.isEmpty() ->
                Text("No matching applications found.")

            else -> LazyColumn {
                items(
                    items = state.apps,
                    key = { it.packageName }
                ) { app ->
                    ListItem(
                        headlineContent = { Text(app.name) },
                        supportingContent = {
                            Text(app.packageName)
                        },
                        modifier = Modifier.clickable {
                            onAppClick(app.packageName)
                        }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AppListScreenPreview() {
    APKInspectorTheme {
        AppListScreen(
            state = AppListUiState(
                isLoading = false,
                totalApps = 2,
                apps = listOf(
                    InstalledApp("Calculator", "com.example.calc", "1.0", ""),
                    InstalledApp("Notes", "com.example.notes", "2.3", "")
                )
            ),
            query = "",
            onQueryChange = {},
            onRetry = {},
            onAppClick = {},
            onHistoryClick = {}
        )
    }
}
