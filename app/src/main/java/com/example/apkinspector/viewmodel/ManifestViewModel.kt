package com.example.apkinspector.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.apkinspector.data.ApkWorkspace
import com.example.apkinspector.model.ManifestReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ManifestTab(val label: String) { OVERVIEW("Overview"), PERMISSIONS("Permissions"), COMPONENTS("Components"), XML("XML") }

data class ManifestUiState(
    val report: Async<ManifestReport> = Async.Loading,
    val tab: ManifestTab = ManifestTab.OVERVIEW
)

class ManifestViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")

    private val _uiState = MutableStateFlow(ManifestUiState())
    val uiState: StateFlow<ManifestUiState> = _uiState.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(report = Async.Loading) }
            val result = asyncOf { workspace.manifest(key) }
            _uiState.update { it.copy(report = result) }
        }
    }

    fun selectTab(tab: ManifestTab) = _uiState.update { it.copy(tab = tab) }

    companion object {
        val Factory = keyedFactory { handle, c -> ManifestViewModel(handle, c.workspace) }
    }
}
