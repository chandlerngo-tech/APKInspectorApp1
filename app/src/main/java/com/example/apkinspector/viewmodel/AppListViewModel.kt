package com.example.apkinspector.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import android.net.Uri
import com.example.apkinspector.data.ApkImporter
import com.example.apkinspector.data.InstalledAppRepository
import com.example.apkinspector.di.appContainer
import com.example.apkinspector.model.InstalledApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything the app browser screen needs, in one immutable object. */
data class AppListUiState(
    val isLoading: Boolean = true,
    val apps: List<InstalledApp> = emptyList(),
    val totalApps: Int = 0,
    val errorMessage: String? = null,
    val isImporting: Boolean = false,
    val importError: String? = null,
    /** Set after a successful import; the screen navigates there, then calls importHandled(). */
    val openKey: String? = null
)

class AppListViewModel(
    private val repository: InstalledAppRepository,
    private val importer: ApkImporter
) : ViewModel() {

    private data class ImportState(
        val isImporting: Boolean = false,
        val error: String? = null,
        val openKey: String? = null
    )

    private val importState = MutableStateFlow(ImportState())

    private data class LoadState(
        val isLoading: Boolean = true,
        val apps: List<InstalledApp> = emptyList(),
        val errorMessage: String? = null
    )

    private val loadState = MutableStateFlow(LoadState())

    // The search text is its own StateFlow so the text field updates synchronously.
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /**
     * Derived state: the filtered list is recomputed whenever the loaded apps
     * or the query change. Filtering runs on Dispatchers.Default (CPU work);
     * stateIn turns the Flow into a StateFlow with an initial loading state.
     */
    val uiState: StateFlow<AppListUiState> =
        combine(loadState, _query, importState) { load, query, import ->
            AppListUiState(
                isLoading = load.isLoading,
                apps = load.apps.filter {
                    it.name.contains(query, ignoreCase = true) ||
                        it.packageName.contains(query, ignoreCase = true)
                },
                totalApps = load.apps.size,
                errorMessage = load.errorMessage,
                isImporting = import.isImporting,
                importError = import.error,
                openKey = import.openKey
            )
        }
            .flowOn(Dispatchers.Default)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = AppListUiState()
            )

    init {
        loadApps()
    }

    fun onQueryChange(query: String) {
        _query.value = query
    }

    fun loadApps() {
        viewModelScope.launch {
            loadState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val apps = repository.getInstalledApps()
                loadState.value = LoadState(isLoading = false, apps = apps)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Unable to load installed apps"
                    )
                }
            }
        }
    }

    /** Copies an APK picked with the system file picker into app storage, then opens it. */
    fun importApk(uri: Uri) {
        viewModelScope.launch {
            importState.value = ImportState(isImporting = true)
            importState.value = try {
                ImportState(openKey = importer.importApk(uri).key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImportState(error = e.message ?: "Import failed")
            }
        }
    }

    fun importHandled() {
        importState.update { it.copy(openKey = null, error = null) }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                appContainer().let { AppListViewModel(it.installedAppRepository, it.workspace) }
            }
        }
    }
}
