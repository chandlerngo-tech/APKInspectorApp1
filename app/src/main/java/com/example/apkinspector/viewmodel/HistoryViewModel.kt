package com.example.apkinspector.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.apkinspector.data.AnalysisHistoryRepository
import com.example.apkinspector.data.AuthRepository
import com.example.apkinspector.data.LocalHistoryRepository
import com.example.apkinspector.data.local.AnalysisEntity
import com.example.apkinspector.di.appContainer
import com.example.apkinspector.model.AnalysisRecord
import com.example.apkinspector.model.AuthUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class HistoryTab(val label: String) { DEVICE("On this device"), CLOUD("Cloud") }

data class HistoryUiState(
    val tab: HistoryTab = HistoryTab.DEVICE,
    /** Room: every APK analyzed on this device, filtered by the search query in SQL. */
    val localRecords: List<AnalysisEntity> = emptyList(),
    val localTotal: Int = 0,
    val isConfigured: Boolean = true,
    val isLoading: Boolean = true,
    val user: AuthUser? = null,
    val records: List<AnalysisRecord> = emptyList(),
    val totalRecords: Int = 0,
    val errorMessage: String? = null,
    val isSubmittingAuth: Boolean = false,
    val authError: String? = null,
    val userMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModel(
    private val authRepository: AuthRepository,
    private val historyRepository: AnalysisHistoryRepository,
    private val localHistory: LocalHistoryRepository
) : ViewModel() {

    private data class LocalData(val records: List<AnalysisEntity>, val total: Int)

    private val tab = MutableStateFlow(HistoryTab.DEVICE)

    /** What the cloud says: the user and, once signed in, their saved analyses. */
    private data class CloudData(
        val isLoading: Boolean = true,
        val user: AuthUser? = null,
        val records: List<AnalysisRecord> = emptyList(),
        val errorMessage: String? = null
    )

    /** Results of actions the user takes on this screen. */
    private data class ActionState(
        val isSubmittingAuth: Boolean = false,
        val authError: String? = null,
        val userMessage: String? = null
    )

    private val retryTrigger = MutableStateFlow(0)
    private val actionState = MutableStateFlow(ActionState())

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /**
     * Auth state -> Firestore listener: whenever the user signs in or out,
     * flatMapLatest drops the old snapshot listener and starts a new one.
     */
    private val cloudData: Flow<CloudData> =
        retryTrigger.flatMapLatest {
            authRepository.observeUser().flatMapLatest { user ->
                if (user == null) {
                    flowOf(CloudData(isLoading = false))
                } else {
                    historyRepository.observeHistory(user.uid)
                        .map { CloudData(isLoading = false, user = user, records = it) }
                        .onStart { emit(CloudData(isLoading = true, user = user)) }
                        .catch { e ->
                            emit(
                                CloudData(
                                    isLoading = false,
                                    user = user,
                                    errorMessage = e.message ?: "Unable to load history"
                                )
                            )
                        }
                }
            }
        }

    /** A new Room query runs whenever the search text changes. */
    private val localData: Flow<LocalData> =
        combine(_query.flatMapLatest { localHistory.observe(it) }, localHistory.observeCount()) { list, count ->
            LocalData(list, count)
        }

    val uiState: StateFlow<HistoryUiState> =
        combine(cloudData, actionState, _query, localData, tab) { cloud, action, query, local, selectedTab ->
            HistoryUiState(
                tab = selectedTab,
                localRecords = local.records,
                localTotal = local.total,
                isConfigured = authRepository.isConfigured,
                isLoading = cloud.isLoading,
                user = cloud.user,
                records = cloud.records.filter {
                    it.appName.contains(query, ignoreCase = true) ||
                        it.packageName.contains(query, ignoreCase = true)
                },
                totalRecords = cloud.records.size,
                errorMessage = cloud.errorMessage,
                isSubmittingAuth = action.isSubmittingAuth,
                authError = action.authError,
                userMessage = action.userMessage
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = HistoryUiState(isConfigured = authRepository.isConfigured)
        )

    fun selectTab(selected: HistoryTab) {
        tab.value = selected
    }

    fun toggleLocalStar(record: AnalysisEntity) = runLocal {
        localHistory.setStarred(record.sourceKey, !record.starred)
    }

    fun deleteLocal(record: AnalysisEntity) = runLocal("Removed ${record.appName}") {
        localHistory.delete(record.sourceKey)
    }

    fun clearLocal() = runLocal("History cleared") { localHistory.clear() }

    private fun runLocal(successMessage: String? = null, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                if (successMessage != null) actionState.update { it.copy(userMessage = successMessage) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                actionState.update { it.copy(userMessage = e.message ?: "Action failed") }
            }
        }
    }

    fun onQueryChange(query: String) {
        _query.value = query
    }

    fun retry() {
        retryTrigger.update { it + 1 }
    }

    fun signIn(email: String, password: String) =
        submitAuth(email, password) { e, p -> authRepository.signIn(e, p) }

    fun register(email: String, password: String) =
        submitAuth(email, password) { e, p -> authRepository.register(e, p) }

    private fun submitAuth(
        email: String,
        password: String,
        action: suspend (String, String) -> Unit
    ) {
        if (email.isBlank() || password.isBlank()) {
            actionState.update { it.copy(authError = "Enter an email and a password") }
            return
        }
        viewModelScope.launch {
            actionState.update { it.copy(isSubmittingAuth = true, authError = null) }
            try {
                action(email.trim(), password)
                // No navigation needed: observeUser() emits the new user and the UI recomposes.
                actionState.update { it.copy(isSubmittingAuth = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                actionState.update {
                    it.copy(isSubmittingAuth = false, authError = e.message ?: "Sign-in failed")
                }
            }
        }
    }

    fun signOut() {
        authRepository.signOut()
        _query.value = ""
    }

    fun toggleStarred(record: AnalysisRecord) =
        runCloudAction(null) { uid ->
            historyRepository.setStarred(uid, record.packageName, !record.starred)
        }

    fun delete(record: AnalysisRecord) =
        runCloudAction("Deleted ${record.appName}") { uid ->
            historyRepository.delete(uid, record.packageName)
        }

    /** The snapshot listener refreshes the list by itself after each write. */
    private fun runCloudAction(successMessage: String?, block: suspend (String) -> Unit) {
        val uid = authRepository.currentUser()?.uid ?: return
        viewModelScope.launch {
            try {
                block(uid)
                if (successMessage != null) {
                    actionState.update { it.copy(userMessage = successMessage) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                actionState.update { it.copy(userMessage = e.message ?: "Action failed") }
            }
        }
    }

    fun userMessageShown() {
        actionState.update { it.copy(userMessage = null) }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = appContainer()
                HistoryViewModel(container.authRepository, container.historyRepository, container.localHistoryRepository)
            }
        }
    }
}
