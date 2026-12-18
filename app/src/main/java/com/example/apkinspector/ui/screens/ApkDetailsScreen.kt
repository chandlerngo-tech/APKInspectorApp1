package com.example.apkinspector.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apkinspector.data.FDroidLookup
import com.example.apkinspector.model.LoadedApk
import com.example.apkinspector.ui.components.AsyncContent
import com.example.apkinspector.ui.components.ErrorWithRetry
import com.example.apkinspector.ui.components.InfoRow
import com.example.apkinspector.ui.components.ScreenHeader
import com.example.apkinspector.ui.components.SectionCard
import com.example.apkinspector.ui.components.UserMessageEffect
import com.example.apkinspector.ui.components.formatBytes
import com.example.apkinspector.viewmodel.ApkDetailsUiState
import com.example.apkinspector.viewmodel.ApkDetailsViewModel
import com.example.apkinspector.viewmodel.FDroidStatus

/** The analysis areas reachable from an APK's overview. */
enum class ApkSection { MANIFEST, DEX, NATIVE, FILES, RUNTIME, NOTES }

@Composable
fun ApkDetailsRoute(
    onBack: () -> Unit,
    onOpenSection: (key: String, section: ApkSection, packageName: String) -> Unit,
    viewModel: ApkDetailsViewModel = viewModel(factory = ApkDetailsViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var exportSplits by remember { mutableStateOf(false) }

    // The file picker result is an event that goes up to the ViewModel.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null) viewModel.export(uri, exportSplits)
    }

    ApkDetailsScreen(
        state = state,
        onBack = onBack,
        onRetry = viewModel::loadApk,
        onRetryFDroid = viewModel::lookUpFDroid,
        onExport = { splits ->
            val info = state.apk.valueOrNull?.info ?: return@ApkDetailsScreen
            exportSplits = splits
            exportLauncher.launch(if (splits) "${info.packageName}-splits.zip" else "${info.packageName}.apk")
        },
        onSaveToCloud = viewModel::saveToCloud,
        onOpenSection = { section ->
            val info = state.apk.valueOrNull?.info ?: return@ApkDetailsScreen
            onOpenSection(state.key, section, info.packageName)
        },
        onMessageShown = viewModel::userMessageShown
    )
}

@Composable
fun ApkDetailsScreen(
    state: ApkDetailsUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRetryFDroid: () -> Unit,
    onExport: (includeSplits: Boolean) -> Unit,
    onSaveToCloud: () -> Unit,
    onOpenSection: (ApkSection) -> Unit,
    onMessageShown: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    UserMessageEffect(state.userMessage, snackbarHostState, onMessageShown)

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ScreenHeader(
                title = state.apk.valueOrNull?.info?.label ?: "APK Details",
                subtitle = state.apk.valueOrNull?.info?.packageName,
                onBack = onBack
            )
            AsyncContent(state.apk, onRetry, loadingText = "Reading the APK…") { apk ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item { IdentityCard(apk) }
                    item { ActionsRow(state, apk, onExport, onSaveToCloud, onOpenSection) }
                    item {
                        Text("Explore", style = MaterialTheme.typography.titleLarge)
                    }
                    item { ExploreGrid(apk, onOpenSection) }
                    item { FDroidCard(state.fdroid, apk.info.versionCode, onRetryFDroid) }
                }
            }
        }
    }
}

@Composable
private fun IdentityCard(apk: LoadedApk) {
    val info = apk.info
    SectionCard(if (info.isInstalled) "Installed application" else "Imported APK file") {
        InfoRow("Version", "${info.versionName} (code ${info.versionCode})")
        InfoRow("APK size", formatBytes(info.sizeBytes))
        InfoRow("Min / target SDK", "${info.minSdk} / ${info.targetSdk}")
        if (info.splitApkPaths.isNotEmpty()) {
            InfoRow("Split APKs", "${info.splitApkPaths.size} (" +
                info.splitApkPaths.joinToString { it.substringAfterLast('/').removeSuffix(".apk") } + ")")
        }
        InfoRow("Archive", "${apk.summary.totalEntries} entries, ${formatBytes(apk.summary.uncompressedBytes)} uncompressed")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionsRow(
    state: ApkDetailsUiState,
    apk: LoadedApk,
    onExport: (Boolean) -> Unit,
    onSaveToCloud: () -> Unit,
    onOpenSection: (ApkSection) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(onClick = { onExport(false) }, enabled = !state.isExporting) {
            Text(if (state.isExporting) "Exporting…" else "Extract APK")
        }
        if (apk.info.splitApkPaths.isNotEmpty()) {
            OutlinedButton(onClick = { onExport(true) }, enabled = !state.isExporting) {
                Text("Extract all splits (.zip)")
            }
        }
        OutlinedButton(onClick = onSaveToCloud, enabled = !state.isSavingToCloud) {
            Text(if (state.isSavingToCloud) "Saving…" else "Save to cloud")
        }
        OutlinedButton(onClick = { onOpenSection(ApkSection.NOTES) }) {
            Text("Analyst notes")
        }
    }
}

@Composable
private fun ExploreGrid(apk: LoadedApk, onOpen: (ApkSection) -> Unit) {
    val s = apk.summary
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExploreItem("Manifest & permissions", "Permissions, components, SDK levels, decoded AndroidManifest.xml") {
            onOpen(ApkSection.MANIFEST)
        }
        ExploreItem(
            "DEX code",
            if (s.dexFiles > 0) "${s.dexFiles} DEX file(s): classes, methods, strings, Dalvik bytecode, smali"
            else "No DEX code in this APK",
            enabled = s.dexFiles > 0
        ) { onOpen(ApkSection.DEX) }
        ExploreItem(
            "Native libraries",
            if (s.nativeLibraries > 0) "${s.nativeLibraries} .so file(s) for ${s.abis.joinToString()}: ELF, symbols, JNI, ARM64 disassembly"
            else "No native code (lib/*.so) in this APK",
            enabled = s.nativeLibraries > 0
        ) { onOpen(ApkSection.NATIVE) }
        ExploreItem("Archive files", "${s.totalEntries} entries · ${s.resourceFiles} resources · browse folders, view files") {
            onOpen(ApkSection.FILES)
        }
        ExploreItem("Capabilities & runtime", "What the app can do (static) vs. what Android observed it doing (runtime)") {
            onOpen(ApkSection.RUNTIME)
        }
    }
}

@Composable
private fun ExploreItem(title: String, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                title + if (enabled) "  ›" else "",
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
            )
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Result of the Retrofit GET to f-droid.org, with its own loading and error states. */
@Composable
private fun FDroidCard(
    status: FDroidStatus,
    installedVersionCode: Long,
    onRetry: () -> Unit
) {
    SectionCard("F-Droid catalog") {
        when (status) {
            FDroidStatus.Loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

            is FDroidStatus.Failed -> ErrorWithRetry(status.message, onRetry)

            is FDroidStatus.Loaded -> when (val lookup = status.lookup) {
                FDroidLookup.NotListed -> Text("Not published on F-Droid (HTTP 404).")

                is FDroidLookup.Listed -> {
                    Text("Listed on F-Droid · ${lookup.publishedVersions} published versions")
                    Text("Suggested: ${lookup.latestVersionName ?: "?"} (code ${lookup.suggestedVersionCode ?: "?"})")
                    val suggested = lookup.suggestedVersionCode
                    if (suggested != null) {
                        Text(
                            when {
                                installedVersionCode < suggested -> "This build is older than F-Droid's."
                                installedVersionCode > suggested -> "This build is newer than F-Droid's."
                                else -> "This build matches F-Droid's version code."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}
