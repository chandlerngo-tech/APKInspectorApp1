package com.example.apkinspector.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.apkinspector.data.ApkWorkspace
import com.example.apkinspector.data.manifest.BinaryXmlDecoder
import com.example.apkinspector.model.ApkFileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.ZipFile

/** A file or folder shown while browsing the APK archive. */
data class ArchiveItem(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val compressedSize: Long,
    val childCount: Int = 0
)

data class ArchiveUiState(
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    /** Current folder, "" for the root, otherwise ends with "/". */
    val directory: String = "",
    val items: List<ArchiveItem> = emptyList(),
    val isSearch: Boolean = false,
    val truncated: Boolean = false
)

class ArchiveViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")

    private val entries = MutableStateFlow<Async<List<ApkFileEntry>>>(Async.Loading)
    private val directory = MutableStateFlow("")
    private val _filter = MutableStateFlow("")
    val filter: StateFlow<String> = _filter.asStateFlow()

    val uiState: StateFlow<ArchiveUiState> =
        combine(entries, directory, _filter) { loaded, dir, filter ->
            when (loaded) {
                Async.Loading -> ArchiveUiState(directory = dir)
                is Async.Failed -> ArchiveUiState(isLoading = false, errorMessage = loaded.message)
                is Async.Ready -> if (filter.isNotBlank()) search(loaded.value, filter, dir) else list(loaded.value, dir)
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ArchiveUiState())

    init { load() }

    fun load() {
        viewModelScope.launch {
            entries.value = Async.Loading
            entries.value = asyncOf { workspace.load(key).entries }
        }
    }

    fun openDirectory(path: String) { directory.value = path; _filter.value = "" }

    /** Returns false at the root, so the screen lets the back press leave instead. */
    fun goUp(): Boolean {
        val dir = directory.value
        if (dir.isEmpty()) return false
        directory.value = dir.removeSuffix("/").substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        return true
    }

    fun onFilterChange(value: String) { _filter.value = value }

    private fun list(all: List<ApkFileEntry>, dir: String): ArchiveUiState {
        val folders = HashMap<String, MutableList<ApkFileEntry>>()
        val files = mutableListOf<ArchiveItem>()
        for (e in all) {
            if (e.isDirectory || !e.name.startsWith(dir)) continue
            val rest = e.name.removePrefix(dir)
            val slash = rest.indexOf('/')
            if (slash >= 0) folders.getOrPut(rest.substring(0, slash)) { mutableListOf() } += e
            else files += ArchiveItem(rest, e.name, false, e.size, e.compressedSize)
        }
        val folderItems = folders.map { (name, children) ->
            ArchiveItem(name, "$dir$name/", true, children.sumOf { maxOf(it.size, 0) },
                children.sumOf { maxOf(it.compressedSize, 0) }, children.size)
        }.sortedBy { it.name }
        return ArchiveUiState(isLoading = false, directory = dir, items = folderItems + files.sortedBy { it.name })
    }

    private fun search(all: List<ApkFileEntry>, filter: String, dir: String): ArchiveUiState {
        val matches = all.asSequence()
            .filter { !it.isDirectory && it.name.contains(filter, ignoreCase = true) }
            .map { ArchiveItem(it.name, it.name, false, it.size, it.compressedSize) }
            .take(MAX_RESULTS + 1).toList()
        return ArchiveUiState(isLoading = false, directory = dir, items = matches.take(MAX_RESULTS),
            isSearch = true, truncated = matches.size > MAX_RESULTS)
    }

    companion object {
        private const val MAX_RESULTS = 500
        val Factory = keyedFactory { handle, c -> ArchiveViewModel(handle, c.workspace) }
    }
}

sealed interface FileContent {
    data class Text(val text: String, val note: String) : FileContent
    data class Hex(val lines: List<String>, val note: String) : FileContent
}

class FileViewerViewModel(
    savedStateHandle: SavedStateHandle,
    private val workspace: ApkWorkspace
) : ViewModel() {

    private val key = savedStateHandle.requireArg("key")
    val path = savedStateHandle.requireArg("path")

    private val _content = MutableStateFlow<Async<FileContent>>(Async.Loading)
    val content: StateFlow<Async<FileContent>> = _content.asStateFlow()

    init {
        viewModelScope.launch {
            _content.value = asyncOf {
                val apkPath = workspace.load(key).info.apkPath
                withContext(Dispatchers.IO) { read(apkPath) }
            }
        }
    }

    private fun read(apkPath: String): FileContent = ZipFile(apkPath).use { zip ->
        val entry = zip.getEntry(path) ?: error("$path not found")
        val limit = MAX_TEXT_BYTES
        val bytes = zip.getInputStream(entry).use { input ->
            val buffer = ByteArray(minOf(entry.size.takeIf { it >= 0 } ?: limit.toLong(), limit.toLong()).toInt())
            var read = 0
            while (read < buffer.size) {
                val n = input.read(buffer, read, buffer.size - read)
                if (n < 0) break
                read += n
            }
            buffer.copyOf(read)
        }
        val truncatedNote = if (entry.size > limit) " · first ${limit / 1024} KB shown" else ""

        when {
            bytes.size >= 8 && bytes[0] == 0x03.toByte() && bytes[1] == 0x00.toByte() && entry.size <= limit ->
                FileContent.Text(BinaryXmlDecoder().decode(bytes), "Compiled binary XML, decoded")
            looksLikeText(bytes) ->
                FileContent.Text(String(bytes, Charsets.UTF_8), "Text$truncatedNote")
            else -> FileContent.Hex(hexDump(bytes.copyOf(minOf(bytes.size, MAX_HEX_BYTES))),
                "Binary · first ${minOf(bytes.size, MAX_HEX_BYTES)} bytes as hex")
        }
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        val sample = bytes.take(4096)
        val control = sample.count { val b = it.toInt() and 0xFF; b < 0x09 || (b in 0x0E..0x1F) }
        return control * 100 / sample.size < 2
    }

    private fun hexDump(bytes: ByteArray): List<String> = bytes.toList().chunked(16).mapIndexed { row, chunk ->
        val hex = chunk.joinToString(" ") { "%02x".format(it) }.padEnd(47)
        val ascii = chunk.joinToString("") { val c = it.toInt() and 0xFF; if (c in 0x20..0x7E) c.toChar().toString() else "." }
        "%08x  %s  %s".format(row * 16, hex, ascii)
    }

    companion object {
        private const val MAX_TEXT_BYTES = 512 * 1024
        private const val MAX_HEX_BYTES = 4096
        val Factory = keyedFactory { handle, c -> FileViewerViewModel(handle, c.workspace) }
    }
}
