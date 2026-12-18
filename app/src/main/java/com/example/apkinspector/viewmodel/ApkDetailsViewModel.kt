package com.example.apkinspector.viewmodel

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.apkinspector.data.AnalysisHistoryRepository
import com.example.apkinspector.data.ApkExporter
import com.example.apkinspector.data.ApkWorkspace
import com.example.apkinspector.data.AuthRepository
import com.example.apkinspector.data.FDroidLookup
import com.example.apkinspector.data.FDroidRepository
import com.example.apkinspector.data.LocalHistoryRepository
import com.example.apkinspector.di.appContainer
import com.example.apkinspector.model.AnalysisRecord
import com.example.apkinspector.model.LoadedApk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.io.IOException

/** State of the F-Droid catalog lookup, separate from the main analysis. */
sealed interface FDroidStatus {
    data object Loading : FDroidStatus
    data class Loaded(val lookup: FDroidLookup) : FDroidStatus
    data class Failed(val message: String) : FDroidStatus
}

/**
 * Each operation has its own flag (loading, exporting, saving to cloud)
 * instead of one shared Boolean for unrelated work.
 */
data class ApkDetailsUiState(
    val key: String = "",
    val apk: Async<LoadedApk> = Async.Loading,
    val fdroid: FDroidStatus = FDroidStatus.Loading,
    val isExporting: Boolean = false,
    val isSavingToCloud: Boolean = false,
    /** A one-time message for the Snackbar; cleared with userMessageShown(). */
    val userMessage: String? = null
)

class ApkDetailsViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace,
    private val exporter: ApkExporter,
    private val fdroidRepository: FDroidRepository,
    private val localHistory: LocalHistoryRepository,
    private val authRepository: AuthRepository,
    private val historyRepository: AnalysisHistoryRepository
) : ViewModel() {

    // The navigation argument {key} arrives through SavedStateHandle.
    private val key: String = checkNotNull(savedStateHandle["key"])

    private val _uiState = MutableStateFlow(ApkDetailsUiState(key = key))
    val uiState: StateFlow<ApkDetailsUiState> = _uiState.asStateFlow()

    init {
        // Loading starts once, when the ViewModel is created,
        // not on every recomposition of the screen.
        loadApk()
    }

    fun loadApk() {
        viewModelScope.launch {
            _uiState.update { it.copy(apk = Async.Loading) }
            val result = asyncOf { workspace.load(key) }
            _uiState.update { it.copy(apk = result) }

            result.valueOrNull?.let { apk ->
                // Every successful analysis is remembered locally with Room.
                runCatching { localHistory.record(apk) }
                lookUpFDroid()
            }
        }
    }

    fun lookUpFDroid() {
        val packageName = _uiState.value.apk.valueOrNull?.info?.packageName ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(fdroid = FDroidStatus.Loading) }
            val status = try {
                FDroidStatus.Loaded(fdroidRepository.lookup(packageName))
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                FDroidStatus.Failed("No connection to f-droid.org")
            } catch (e: HttpException) {
                FDroidStatus.Failed("F-Droid returned HTTP ${e.code()}")
            } catch (e: Exception) {
                FDroidStatus.Failed(e.message ?: "F-Droid lookup failed")
            }
            _uiState.update { it.copy(fdroid = status) }
        }
    }

    /** Exports the base APK, or all of an app's split APKs as one .zip. */
    fun export(destination: Uri, includeSplits: Boolean) {
        val info = _uiState.value.apk.valueOrNull?.info ?: return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val message = try {
                if (includeSplits) {
                    exporter.exportBundle(listOf(info.apkPath) + info.splitApkPaths, destination)
                    "Exported ${1 + info.splitApkPaths.size} APKs as a .zip"
                } else {
                    exporter.export(info.apkPath, destination)
                    "APK exported successfully!"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Export failed: ${e.message}"
            }
            _uiState.update { it.copy(isExporting = false, userMessage = message) }
        }
    }

    fun saveToCloud() {
        val apk = _uiState.value.apk.valueOrNull ?: return

        if (!authRepository.isConfigured) {
            _uiState.update { it.copy(userMessage = "Cloud history needs Firebase setup (see README).") }
            return
        }
        val user = authRepository.currentUser()
        if (user == null) {
            _uiState.update { it.copy(userMessage = "Sign in on the History screen to save analyses.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSavingToCloud = true) }
            val message = try {
                historyRepository.save(
                    user.uid,
                    AnalysisRecord(
                        packageName = apk.info.packageName,
                        appName = apk.info.label,
                        versionName = apk.info.versionName,
                        versionCode = apk.info.versionCode,
                        apkSizeBytes = apk.info.sizeBytes,
                        totalEntries = apk.summary.totalEntries,
                        dexFiles = apk.summary.dexFiles,
                        nativeLibraries = apk.summary.nativeLibraries,
                        analyzedAtMillis = System.currentTimeMillis()
                    )
                )
                "Saved to cloud history"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Save failed: ${e.message}"
            }
            _uiState.update { it.copy(isSavingToCloud = false, userMessage = message) }
        }
    }

    fun userMessageShown() {
        _uiState.update { it.copy(userMessage = null) }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = appContainer()
                ApkDetailsViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    workspace = container.workspace,
                    exporter = container.apkExporter,
                    fdroidRepository = container.fdroidRepository,
                    localHistory = container.localHistoryRepository,
                    authRepository = container.authRepository,
                    historyRepository = container.historyRepository
                )
            }
        }
    }
}
