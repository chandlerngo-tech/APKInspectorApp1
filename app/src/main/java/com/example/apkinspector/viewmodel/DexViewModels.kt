package com.example.apkinspector.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.formatter.DexFormatter
import com.example.apkinspector.data.ApkWorkspace
import com.example.apkinspector.data.dex.DexIndex
import com.example.apkinspector.data.dex.MethodDetail
import com.example.apkinspector.data.dex.MethodFormatter
import com.example.apkinspector.data.dex.SmaliRenderer
import com.example.apkinspector.data.dex.descriptorToJava
import com.example.apkinspector.data.dex.methodDescriptor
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
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- DEX explorer

enum class DexTab(val label: String) { CLASSES("Classes"), STRINGS("Strings") }

data class DexOverview(
    val dexFiles: List<Pair<String, Long>>,
    val classCount: Int,
    val methodCount: Int,
    val fieldCount: Int,
    val stringCount: Int
)

data class ClassRow(val type: String, val javaName: String, val simpleName: String, val isInterface: Boolean, val dexName: String)

data class DexUiState(
    val overview: Async<DexOverview> = Async.Loading,
    val tab: DexTab = DexTab.CLASSES,
    /** Package being browsed; null shows the package list. */
    val selectedPackage: String? = null,
    val packages: List<Pair<String, Int>> = emptyList(),
    val classes: List<ClassRow> = emptyList(),
    val strings: List<String> = emptyList(),
    val truncated: Boolean = false,
    /** String whose users are being shown in a dialog. */
    val inspectedString: String? = null,
    val stringUsers: Async<List<String>>? = null
)

class DexViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")

    private val index = MutableStateFlow<Async<DexIndex>>(Async.Loading)
    private val allStrings = MutableStateFlow<List<String>>(emptyList())
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()
    private val browse = MutableStateFlow(DexUiState())

    val uiState: StateFlow<DexUiState> =
        combine(index, _query, browse, allStrings) { idx, query, ui, strings ->
            val dex = (idx as? Async.Ready)?.value
            val overview: Async<DexOverview> = when (idx) {
                is Async.Ready -> Async.Ready(
                    DexOverview(
                        dexFiles = idx.value.dexFiles.map { it.name to it.sizeBytes },
                        classCount = idx.value.classes.size,
                        methodCount = idx.value.totalMethods,
                        fieldCount = idx.value.totalFields,
                        stringCount = idx.value.totalStrings
                    )
                )
                is Async.Failed -> idx
                Async.Loading -> Async.Loading
            }
            if (dex == null) return@combine ui.copy(overview = overview)

            when (ui.tab) {
                DexTab.CLASSES -> {
                    val q = query.trim()
                    val matching = when {
                        q.isNotEmpty() -> dex.classes.asSequence().filter { it.javaName.contains(q, ignoreCase = true) }
                        ui.selectedPackage != null -> dex.classes.asSequence().filter { it.packageName == ui.selectedPackage }
                        else -> emptySequence()
                    }.take(MAX_ROWS + 1).map { ClassRow(it.type, it.javaName, it.simpleName, it.isInterface, it.dexName) }.toList()

                    ui.copy(
                        overview = overview,
                        packages = if (q.isEmpty() && ui.selectedPackage == null) dex.packages else emptyList(),
                        classes = matching.take(MAX_ROWS),
                        truncated = matching.size > MAX_ROWS
                    )
                }
                DexTab.STRINGS -> {
                    val q = query.trim()
                    val matching = strings.asSequence()
                        .filter { q.isEmpty() || it.contains(q, ignoreCase = true) }
                        .take(MAX_ROWS + 1).toList()
                    ui.copy(overview = overview, strings = matching.take(MAX_ROWS), truncated = matching.size > MAX_ROWS)
                }
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DexUiState())

    init { load() }

    fun load() {
        viewModelScope.launch {
            index.value = Async.Loading
            val result = asyncOf { workspace.dex(key) }
            index.value = result
            result.valueOrNull?.let { dex ->
                allStrings.value = withContext(Dispatchers.Default) {
                    dex.strings().map { it.second }.distinct().sorted()
                }
            }
        }
    }

    fun onQueryChange(value: String) { _query.value = value }
    fun selectTab(tab: DexTab) = browse.update { it.copy(tab = tab) }
    fun openPackage(name: String) = browse.update { it.copy(selectedPackage = name) }

    /** Back from a package to the package list; false when already at the top. */
    fun closePackage(): Boolean {
        if (browse.value.selectedPackage == null) return false
        browse.update { it.copy(selectedPackage = null) }
        return true
    }

    /** Finds every method that uses a string constant (builds the xref index on first use). */
    fun inspectString(value: String) {
        browse.update { it.copy(inspectedString = value, stringUsers = Async.Loading) }
        viewModelScope.launch {
            val users = asyncOf { workspace.xrefs(key).let { x -> withContext(Dispatchers.Default) { x.usersOfString(value) } } }
            browse.update { if (it.inspectedString == value) it.copy(stringUsers = users) else it }
        }
    }

    fun dismissString() = browse.update { it.copy(inspectedString = null, stringUsers = null) }

    companion object {
        const val MAX_ROWS = 400
        val Factory = keyedFactory { handle, c -> DexViewModel(handle, c.workspace) }
    }
}

// ---------------------------------------------------------------- Class detail

data class FieldRow(val name: String, val type: String, val flags: String, val initialValue: String?)

data class MethodRow(
    val descriptor: String,
    val signature: String,
    val flags: String,
    val instructionCount: Int,
    val isNative: Boolean,
    val isAbstract: Boolean
)

data class ClassDetail(
    val type: String,
    val javaName: String,
    val flags: String,
    val superclass: String?,
    val interfaces: List<String>,
    val dexName: String,
    val sourceFile: String?,
    val fields: List<FieldRow>,
    val methods: List<MethodRow>
)

enum class ClassTab(val label: String) { MEMBERS("Members"), SMALI("Smali") }

data class ClassUiState(
    val detail: Async<ClassDetail> = Async.Loading,
    val tab: ClassTab = ClassTab.MEMBERS,
    val smali: Async<List<String>>? = null
)

class ClassViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")
    private val type = savedStateHandle.requireArg("type")

    private val _uiState = MutableStateFlow(ClassUiState())
    val uiState: StateFlow<ClassUiState> = _uiState.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(detail = Async.Loading) }
            val detail = asyncOf {
                val summary = workspace.dex(key).findClass(type) ?: error("Class $type not found")
                withContext(Dispatchers.Default) {
                    val def = summary.classDef
                    ClassDetail(
                        type = def.type,
                        javaName = summary.javaName,
                        flags = AccessFlags.formatAccessFlagsForClass(def.accessFlags),
                        superclass = def.superclass?.let(::descriptorToJava),
                        interfaces = def.interfaces.map(::descriptorToJava),
                        dexName = summary.dexName,
                        sourceFile = def.sourceFile,
                        fields = def.fields.map { f ->
                            FieldRow(
                                name = f.name,
                                type = descriptorToJava(f.type),
                                flags = AccessFlags.formatAccessFlagsForField(f.accessFlags),
                                initialValue = f.initialValue?.let { DexFormatter.INSTANCE.getEncodedValue(it) }
                            )
                        },
                        methods = def.methods.map { m ->
                            MethodRow(
                                descriptor = methodDescriptor(m),
                                signature = "${m.name}(${m.parameterTypes.joinToString { descriptorToJava(it.toString()) }}): " +
                                    descriptorToJava(m.returnType),
                                flags = AccessFlags.formatAccessFlagsForMethod(m.accessFlags),
                                instructionCount = m.implementation?.instructions?.count() ?: 0,
                                isNative = AccessFlags.NATIVE.isSet(m.accessFlags),
                                isAbstract = AccessFlags.ABSTRACT.isSet(m.accessFlags)
                            )
                        }
                    )
                }
            }
            _uiState.update { it.copy(detail = detail) }
        }
    }

    fun selectTab(tab: ClassTab) {
        _uiState.update { it.copy(tab = tab) }
        if (tab == ClassTab.SMALI && _uiState.value.smali == null) {
            _uiState.update { it.copy(smali = Async.Loading) }
            viewModelScope.launch {
                val text = asyncOf {
                    val def = workspace.dex(key).findClass(type)?.classDef ?: error("Class not found")
                    withContext(Dispatchers.Default) { SmaliRenderer.render(def).lines() }
                }
                _uiState.update { it.copy(smali = text) }
            }
        }
    }

    companion object {
        val Factory = keyedFactory { handle, c -> ClassViewModel(handle, c.workspace) }
    }
}

// ---------------------------------------------------------------- Method bytecode

data class MethodUiState(
    val detail: Async<MethodDetail> = Async.Loading,
    /** Methods that call this one; needs a full pass over the code, so it loads after the bytecode. */
    val callers: Async<List<String>> = Async.Loading,
    /** Callees whose code is inside this APK (those can be opened; framework methods can't). */
    val definedCallees: Set<String> = emptySet()
)

class MethodViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")
    val descriptor = savedStateHandle.requireArg("method")

    private val _uiState = MutableStateFlow(MethodUiState())
    val uiState: StateFlow<MethodUiState> = _uiState.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _uiState.value = MethodUiState()
            val detail = asyncOf {
                val method = workspace.dex(key).findMethod(descriptor)
                    ?: error("This method is not defined in the APK (it may belong to the Android framework or a library)")
                withContext(Dispatchers.Default) { MethodFormatter.format(method) }
            }
            val defined = detail.valueOrNull?.let { d ->
                val dex = workspace.dex(key)
                withContext(Dispatchers.Default) { d.callees.filter { dex.findMethod(it) != null }.toSet() }
            }.orEmpty()
            _uiState.update { it.copy(detail = detail, definedCallees = defined) }
            val callers = asyncOf { workspace.xrefs(key).let { x -> withContext(Dispatchers.Default) { x.callersOf(descriptor) } } }
            _uiState.update { it.copy(callers = callers) }
        }
    }

    companion object {
        val Factory = keyedFactory { handle, c -> MethodViewModel(handle, c.workspace) }
    }
}
