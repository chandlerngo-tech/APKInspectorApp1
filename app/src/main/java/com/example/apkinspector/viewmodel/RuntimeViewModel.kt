package com.example.apkinspector.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.apkinspector.data.ApkWorkspace
import com.example.apkinspector.data.Capability
import com.example.apkinspector.data.CapabilityAnalyzer
import com.example.apkinspector.data.RuntimeRepository
import com.example.apkinspector.data.RuntimeSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RuntimeUiState(
    val appName: String = "",
    val isInstalled: Boolean = true,
    /** Static: permissions + API references in the code. */
    val capabilities: Async<List<Capability>> = Async.Loading,
    val codeScanned: Boolean = false,
    /** Runtime: what Android's usage services observed. */
    val hasUsageAccess: Boolean = false,
    val runtime: Async<RuntimeSnapshot>? = null
)

class RuntimeViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace,
    private val runtimeRepository: RuntimeRepository
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")

    private val _uiState = MutableStateFlow(RuntimeUiState())
    val uiState: StateFlow<RuntimeUiState> = _uiState.asStateFlow()

    init { loadCapabilities() }

    fun loadCapabilities() {
        viewModelScope.launch {
            _uiState.update { it.copy(capabilities = Async.Loading) }
            var scanned = false
            val caps = asyncOf {
                val apk = workspace.load(key)
                _uiState.update { it.copy(appName = apk.info.label, isInstalled = apk.info.isInstalled) }
                val manifest = workspace.manifest(key)
                val xrefs = runCatching { workspace.xrefs(key) }.getOrNull()
                scanned = xrefs != null
                withContext(Dispatchers.Default) { CapabilityAnalyzer.analyze(apk, manifest, xrefs) }
            }
            _uiState.update { it.copy(capabilities = caps, codeScanned = scanned) }
            refreshRuntime()
        }
    }

    /** Called again when the screen resumes, e.g. after the user granted Usage access in Settings. */
    fun refreshRuntime() {
        val apk = _uiState.value
        val access = runtimeRepository.hasUsageAccess()
        _uiState.update { it.copy(hasUsageAccess = access) }
        if (!apk.isInstalled || !access) return

        viewModelScope.launch {
            val packageName = workspace.load(key).info.packageName
            _uiState.update { it.copy(runtime = Async.Loading) }
            _uiState.update { it.copy(runtime = asyncOf { runtimeRepository.snapshot(packageName) }) }
        }
    }

    companion object {
        val Factory = keyedFactory { handle, c -> RuntimeViewModel(handle, c.workspace, c.runtimeRepository) }
    }
}
