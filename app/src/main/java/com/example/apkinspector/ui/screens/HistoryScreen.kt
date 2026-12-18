package com.example.apkinspector.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apkinspector.data.local.AnalysisEntity
import com.example.apkinspector.model.AnalysisRecord
import com.example.apkinspector.model.ApkSource
import com.example.apkinspector.viewmodel.HistoryTab
import com.example.apkinspector.ui.components.ErrorWithRetry
import com.example.apkinspector.ui.components.UserMessageEffect
import com.example.apkinspector.ui.components.formatBytes
import com.example.apkinspector.ui.components.formatDate
import com.example.apkinspector.viewmodel.HistoryUiState
import com.example.apkinspector.viewmodel.HistoryViewModel

@Composable
fun HistoryRoute(
    onBack: () -> Unit,
    onOpenApk: (key: String) -> Unit,
    viewModel: HistoryViewModel = viewModel(factory = HistoryViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()

    HistoryScreen(
        state = state,
        query = query,
        onBack = onBack,
        onQueryChange = viewModel::onQueryChange,
        onRetry = viewModel::retry,
        onSignIn = viewModel::signIn,
        onRegister = viewModel::register,
        onSignOut = viewModel::signOut,
        onOpenApk = onOpenApk,
        onToggleStarred = viewModel::toggleStarred,
        onDelete = viewModel::delete,
        onMessageShown = viewModel::userMessageShown,
        onSelectTab = viewModel::selectTab,
        onToggleLocalStar = viewModel::toggleLocalStar,
        onDeleteLocal = viewModel::deleteLocal,
        onClearLocal = viewModel::clearLocal
    )
}

@Composable
fun HistoryScreen(
    state: HistoryUiState,
    query: String,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onRetry: () -> Unit,
    onSignIn: (String, String) -> Unit,
    onRegister: (String, String) -> Unit,
    onSignOut: () -> Unit,
    onOpenApk: (String) -> Unit,
    onToggleStarred: (AnalysisRecord) -> Unit,
    onDelete: (AnalysisRecord) -> Unit,
    onMessageShown: () -> Unit,
    onSelectTab: (HistoryTab) -> Unit = {},
    onToggleLocalStar: (AnalysisEntity) -> Unit = {},
    onDeleteLocal: (AnalysisEntity) -> Unit = {},
    onClearLocal: () -> Unit = {}
) {
    val snackbarHostState = remember { SnackbarHostState() }
    UserMessageEffect(state.userMessage, snackbarHostState, onMessageShown)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Button(onClick = onBack) { Text("Back") }

            Text(
                text = "Analysis History",
                style = MaterialTheme.typography.headlineMedium
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HistoryTab.entries.forEach { tab ->
                    FilterChip(
                        selected = state.tab == tab,
                        onClick = { onSelectTab(tab) },
                        label = { Text(tab.label) }
                    )
                }
            }

            if (state.tab == HistoryTab.DEVICE) {
                DeviceHistory(state, query, onQueryChange, onOpenApk, onToggleLocalStar, onDeleteLocal, onClearLocal)
            } else when {
                !state.isConfigured -> FirebaseNotConfigured()

                state.isLoading -> CircularProgressIndicator()

                state.user == null -> SignInForm(
                    isSubmitting = state.isSubmittingAuth,
                    error = state.authError,
                    onSignIn = onSignIn,
                    onRegister = onRegister
                )

                else -> {
                    Row(
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Signed in as ${state.user.email ?: state.user.uid}",
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onSignOut) { Text("Sign out") }
                    }

                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        label = { Text("Search history") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    when {
                        state.errorMessage != null -> ErrorWithRetry(state.errorMessage, onRetry)

                        state.totalRecords == 0 -> Text(
                            "No APKs saved yet. Open an app and tap \"Save to cloud history\"."
                        )

                        state.records.isEmpty() -> Text("No saved analyses match your search.")

                        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(state.records, key = { it.packageName }) { record ->
                                HistoryRecordCard(
                                    record = record,
                                    onOpen = { onOpenApk(ApkSource.Installed(record.packageName).key) },
                                    onToggleStarred = { onToggleStarred(record) },
                                    onDelete = { onDelete(record) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Room-backed history: every APK analyzed on this device, no account needed. */
@Composable
private fun DeviceHistory(
    state: HistoryUiState,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenApk: (String) -> Unit,
    onToggleStar: (AnalysisEntity) -> Unit,
    onDelete: (AnalysisEntity) -> Unit,
    onClearAll: () -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("${state.localTotal} analyzed APK(s), saved with Room", modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall)
            if (state.localTotal > 0) TextButton(onClick = { confirmClear = true }) { Text("Clear all") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text("Search history") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        when {
            state.localTotal == 0 -> Text("Nothing analyzed yet. Open any app or import an APK; it's saved here automatically.")
            state.localRecords.isEmpty() -> Text("No saved analyses match your search.")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.localRecords, key = { it.sourceKey }) { r ->
                    Card(modifier = Modifier.fillMaxWidth().clickable { onOpenApk(r.sourceKey) }) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text((if (r.starred) "★ " else "") + r.appName, style = MaterialTheme.typography.titleMedium)
                            Text(r.packageName + if (r.isImported) " · imported file" else "", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "v${r.versionName} · ${formatBytes(r.apkSizeBytes)} · ${r.dexFiles} DEX · ${r.nativeLibraries} native libs",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text("Analyzed ${formatDate(r.analyzedAtMillis)}", style = MaterialTheme.typography.labelSmall)
                            Row {
                                TextButton(onClick = { onToggleStar(r) }) { Text(if (r.starred) "Unstar" else "Star") }
                                TextButton(onClick = { onDelete(r) }) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history?") },
            text = { Text("Removes all ${state.localTotal} entries from this device, including the copies of imported APK files. Cloud history is not affected.") },
            confirmButton = { TextButton(onClick = { onClearAll(); confirmClear = false }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun FirebaseNotConfigured() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Cloud history is not set up", style = MaterialTheme.typography.titleMedium)
            Text(
                "Create a Firebase project, register the app id com.example.apkinspector, " +
                    "download google-services.json into the app/ folder, enable " +
                    "Email/Password sign-in and Cloud Firestore, then rebuild."
            )
        }
    }
}

/**
 * Email is kept with rememberSaveable so it survives rotation; the password uses
 * plain remember so it is never written to saved instance state.
 */
@Composable
private fun SignInForm(
    isSubmitting: Boolean,
    error: String?,
    onSignIn: (String, String) -> Unit,
    onRegister: (String, String) -> Unit
) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Sign in to save analyses to the cloud and see them on any device.")

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password (6+ characters)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth()
        )

        if (error != null) {
            Text(error, color = MaterialTheme.colorScheme.error)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSignIn(email, password) }, enabled = !isSubmitting) {
                Text("Sign in")
            }
            OutlinedButton(onClick = { onRegister(email, password) }, enabled = !isSubmitting) {
                Text("Create account")
            }
        }
        if (isSubmitting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun HistoryRecordCard(
    record: AnalysisRecord,
    onOpen: () -> Unit,
    onToggleStarred: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                (if (record.starred) "★ " else "") + record.appName,
                style = MaterialTheme.typography.titleMedium
            )
            Text(record.packageName, style = MaterialTheme.typography.bodySmall)
            Text(
                "v${record.versionName} · ${formatBytes(record.apkSizeBytes)} · " +
                    "${record.dexFiles} DEX · ${record.nativeLibraries} native libs",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Analyzed ${formatDate(record.analyzedAtMillis)}",
                style = MaterialTheme.typography.labelSmall
            )
            Row {
                TextButton(onClick = onToggleStarred) {
                    Text(if (record.starred) "Unstar" else "Star")
                }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}
