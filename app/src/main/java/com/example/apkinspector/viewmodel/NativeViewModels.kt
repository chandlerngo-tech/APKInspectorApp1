package com.example.apkinspector.viewmodel

import android.os.Build
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.tools.smali.dexlib2.AccessFlags
import com.example.apkinspector.data.ApkWorkspace
import com.example.apkinspector.data.dex.methodDescriptor
import com.example.apkinspector.data.nativelib.Arm64Disassembler
import com.example.apkinspector.data.nativelib.DisasmLine
import com.example.apkinspector.data.nativelib.ElfFile
import com.example.apkinspector.data.nativelib.JniNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- Library list

data class NativeLibRow(val path: String, val abi: String, val name: String, val size: Long)

data class NativeLibsUiState(
    val libs: Async<List<NativeLibRow>> = Async.Loading,
    /** ABIs this device supports, best first: the one Android would install. */
    val deviceAbis: List<String> = Build.SUPPORTED_ABIS.toList()
)

class NativeLibsViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")

    private val _uiState = MutableStateFlow(NativeLibsUiState())
    val uiState: StateFlow<NativeLibsUiState> = _uiState.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(libs = Async.Loading) }
            val libs = asyncOf {
                workspace.load(key).entries
                    .filter { it.name.startsWith("lib/") && it.name.endsWith(".so") }
                    .map { NativeLibRow(it.name, it.name.split("/")[1], it.name.substringAfterLast('/'), it.size) }
                    .sortedWith(compareBy({ it.abi }, { it.name }))
            }
            _uiState.update { it.copy(libs = libs) }
        }
    }

    companion object {
        val Factory = keyedFactory { handle, c -> NativeLibsViewModel(handle, c.workspace) }
    }
}

// ---------------------------------------------------------------- One library

enum class ElfTab(val label: String) { OVERVIEW("Overview"), JNI("JNI"), FUNCTIONS("Functions"), IMPORTS("Imports"), SECTIONS("Sections") }

/** A Java_* export matched against the Java `native` methods found in DEX. */
data class JniLink(val symbol: String, val javaClass: String, val methodName: String, val dexMethod: String?)

data class JniReport(
    val links: List<JniLink>,
    /** Native methods declared in DEX with no Java_* symbol here: registered at runtime with RegisterNatives (or in another library). */
    val unmatchedNativeMethods: List<String>,
    val hasJniOnLoad: Boolean
)

data class NativeLibUiState(
    val elf: Async<ElfFile> = Async.Loading,
    val tab: ElfTab = ElfTab.OVERVIEW,
    val jni: Async<JniReport>? = null
)

class NativeLibViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")
    val libPath = savedStateHandle.requireArg("lib")

    private val _uiState = MutableStateFlow(NativeLibUiState())
    val uiState: StateFlow<NativeLibUiState> = _uiState.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(elf = Async.Loading) }
            _uiState.update { it.copy(elf = asyncOf { workspace.elf(key, libPath) }) }
        }
    }

    fun selectTab(tab: ElfTab) {
        _uiState.update { it.copy(tab = tab) }
        if (tab == ElfTab.JNI && _uiState.value.jni == null) loadJni()
    }

    /** Links Java_* symbols to the Java native methods that call them (needs the DEX code). */
    private fun loadJni() {
        _uiState.update { it.copy(jni = Async.Loading) }
        viewModelScope.launch {
            val report = asyncOf {
                val elf = workspace.elf(key, libPath)
                val dex = runCatching { workspace.dex(key) }.getOrNull()
                withContext(Dispatchers.Default) {
                    val nativeMethods = dex?.classes.orEmpty().flatMap { cls ->
                        cls.classDef.methods.filter { AccessFlags.NATIVE.isSet(it.accessFlags) }
                    }
                    val links = elf.jniFunctions.filter { it.name.startsWith("Java_") }.mapNotNull { sym ->
                        val target = JniNames.decode(sym.name) ?: return@mapNotNull null
                        val match = nativeMethods.firstOrNull { m ->
                            m.definingClass == target.classDescriptor && m.name == target.methodName &&
                                (target.parameterDescriptors == null ||
                                    m.parameterTypes.joinToString("") == target.parameterDescriptors)
                        }
                        JniLink(sym.name, target.javaClassName, target.methodName, match?.let(::methodDescriptor))
                    }
                    val matched = links.mapNotNull { it.dexMethod }.toSet()
                    JniReport(
                        links = links,
                        unmatchedNativeMethods = nativeMethods.map(::methodDescriptor).filter { it !in matched }.sorted(),
                        hasJniOnLoad = elf.jniFunctions.any { it.name == "JNI_OnLoad" }
                    )
                }
            }
            _uiState.update { it.copy(jni = report) }
        }
    }

    companion object {
        val Factory = keyedFactory { handle, c -> NativeLibViewModel(handle, c.workspace) }
    }
}

// ---------------------------------------------------------------- Disassembly

data class DisassemblyResult(
    val symbol: String,
    val address: Long,
    val sizeBytes: Long,
    val lines: List<DisasmLine>,
    /** Branch targets resolved to function names, by address. */
    val targetNames: Map<Long, String>,
    val decodedPercent: Int,
    val note: String?
)

class DisassemblyViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")
    val libPath = savedStateHandle.requireArg("lib")
    val symbol = savedStateHandle.requireArg("symbol")

    private val _result = MutableStateFlow<Async<DisassemblyResult>>(Async.Loading)
    val result: StateFlow<Async<DisassemblyResult>> = _result.asStateFlow()

    init {
        viewModelScope.launch {
            _result.value = asyncOf {
                val elf = workspace.elf(key, libPath)
                withContext(Dispatchers.Default) { disassemble(elf) }
            }
        }
    }

    private fun disassemble(elf: ElfFile): DisassemblyResult {
        require(elf.isArm64) {
            "Disassembly is implemented for ARM64 only. This library is ${elf.machineName}; " +
                "open the arm64-v8a copy of it if the APK has one."
        }
        val sym = elf.definedFunctions.firstOrNull { it.name == symbol } ?: error("Function $symbol not found")
        // Thumb/ARM32 symbols have bit 0 set; ARM64 addresses are 4-byte aligned.
        val address = sym.value and 3L.inv()
        val offset = elf.vaddrToOffset(address) ?: error("Function address is outside the loaded segments")
        val size = if (sym.size > 0) minOf(sym.size, MAX_BYTES) else DEFAULT_BYTES
        val end = minOf(offset + size, elf.bytes.size.toLong()).toInt()
        val code = elf.bytes.copyOfRange(offset.toInt(), end)

        val lines = Arm64Disassembler.disassemble(code, address, (MAX_BYTES / 4).toInt())
        val names = lines.mapNotNull { it.target }.distinct()
            .mapNotNull { t -> elf.symbolAt(t)?.let { t to it.name } }.toMap()
        val known = lines.count { it.isKnown }

        return DisassemblyResult(
            symbol = sym.name,
            address = address,
            sizeBytes = sym.size,
            lines = lines,
            targetNames = names,
            decodedPercent = if (lines.isEmpty()) 0 else known * 100 / lines.size,
            note = when {
                sym.size == 0L -> "Symbol has no size; showing the first $DEFAULT_BYTES bytes."
                sym.size > MAX_BYTES -> "Function is ${sym.size} bytes; showing the first $MAX_BYTES."
                else -> null
            }
        )
    }

    companion object {
        private const val MAX_BYTES = 16_384L
        private const val DEFAULT_BYTES = 256L
        val Factory = keyedFactory { handle, c -> DisassemblyViewModel(handle, c.workspace) }
    }
}
