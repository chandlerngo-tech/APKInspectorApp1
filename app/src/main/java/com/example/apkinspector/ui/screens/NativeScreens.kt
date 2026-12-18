package com.example.apkinspector.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apkinspector.data.nativelib.ElfFile
import com.example.apkinspector.ui.components.AsyncContent
import com.example.apkinspector.ui.components.ChipTabs
import com.example.apkinspector.ui.components.InfoRow
import com.example.apkinspector.ui.components.MonoText
import com.example.apkinspector.ui.components.ScreenHeader
import com.example.apkinspector.ui.components.SectionCard
import com.example.apkinspector.ui.components.formatBytes
import com.example.apkinspector.viewmodel.Async
import com.example.apkinspector.viewmodel.DisassemblyViewModel
import com.example.apkinspector.viewmodel.ElfTab
import com.example.apkinspector.viewmodel.JniReport
import com.example.apkinspector.viewmodel.NativeLibViewModel
import com.example.apkinspector.viewmodel.NativeLibsViewModel

@Composable
fun NativeLibsRoute(
    onBack: () -> Unit,
    onOpenLib: (path: String) -> Unit,
    viewModel: NativeLibsViewModel = viewModel(factory = NativeLibsViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader("Native libraries", onBack, "This device runs: ${state.deviceAbis.joinToString()}")
        AsyncContent(state.libs, viewModel::load) { libs ->
            val preferred = state.deviceAbis.firstOrNull { abi -> libs.any { it.abi == abi } }
            LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                item {
                    Text(
                        "Native code is compiled machine code (C/C++/Rust), one copy per CPU architecture (ABI). " +
                            (preferred?.let { "Android would load the $it copies on this device." } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                libs.groupBy { it.abi }.forEach { (abi, list) ->
                    item(key = abi) {
                        Text("$abi${if (abi == preferred) "  (used on this device)" else ""}",
                            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp))
                    }
                    items(list, key = { it.path }) { lib ->
                        ListItem(
                            headlineContent = { Text(lib.name) },
                            supportingContent = { Text(formatBytes(lib.size)) },
                            modifier = Modifier.clickable { onOpenLib(lib.path) }
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
fun NativeLibRoute(
    onBack: () -> Unit,
    onOpenFunction: (symbol: String) -> Unit,
    onOpenMethod: (descriptor: String) -> Unit,
    viewModel: NativeLibViewModel = viewModel(factory = NativeLibViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(viewModel.libPath.substringAfterLast('/'), onBack, viewModel.libPath)
        ChipTabs(ElfTab.entries, state.tab, { it.label }, viewModel::selectTab)
        AsyncContent(state.elf, viewModel::load, "Parsing ELF headers and symbol tables…") { elf ->
            when (state.tab) {
                ElfTab.OVERVIEW -> ElfOverview(elf)
                ElfTab.JNI -> JniTab(state.jni, onOpenFunction, onOpenMethod)
                ElfTab.FUNCTIONS -> SymbolList(
                    title = "${elf.definedFunctions.size} functions" + if (!elf.isArm64) " (disassembly is ARM64-only)" else " · tap to disassemble",
                    names = elf.definedFunctions.map { it.name to "0x%x · %d bytes · %s".format(it.value, it.size, it.bind.lowercase()) },
                    filter = filter, onFilter = { filter = it },
                    onClick = if (elf.isArm64) onOpenFunction else null
                )
                ElfTab.IMPORTS -> SymbolList(
                    title = "${elf.importedSymbols.size} symbols imported from: ${elf.neededLibraries.joinToString()}",
                    names = elf.importedSymbols.map { it.name to it.type.lowercase() },
                    filter = filter, onFilter = { filter = it }, onClick = null
                )
                ElfTab.SECTIONS -> LazyColumn(contentPadding = PaddingValues(16.dp)) {
                    item { MonoText("%-20s %-12s %10s %10s %s".format("name", "type", "offset", "size", "flags")) }
                    items(elf.sections) { s ->
                        MonoText("%-20s %-12s %10x %10x %s".format(s.name.take(20), s.typeName.take(12), s.offset, s.size, s.flags))
                    }
                }
            }
        }
    }
}

@Composable
private fun ElfOverview(elf: ElfFile) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard("ELF header") {
                InfoRow("Architecture", elf.machineName)
                InfoRow("Class", if (elf.is64Bit) "ELF64" else "ELF32")
                InfoRow("Byte order", if (elf.isLittleEndian) "little-endian" else "big-endian")
                InfoRow("Type", elf.elfType)
                elf.soname?.let { InfoRow("SONAME", it) }
                InfoRow("Size", formatBytes(elf.bytes.size.toLong()))
            }
        }
        item {
            SectionCard("Symbols") {
                InfoRow("Exported functions", elf.exportedFunctions.size.toString())
                InfoRow("JNI entry points", elf.jniFunctions.size.toString())
                InfoRow("Imported symbols", elf.importedSymbols.size.toString())
                InfoRow("Named functions", elf.definedFunctions.size.toString() +
                    if (elf.symbols.none { !it.fromDynamic }) " (stripped: no .symtab)" else "")
            }
        }
        item {
            SectionCard("Depends on (DT_NEEDED)") {
                if (elf.neededLibraries.isEmpty()) Text("None")
                elf.neededLibraries.forEach { MonoText(it) }
            }
        }
    }
}

@Composable
private fun JniTab(jni: Async<JniReport>?, onOpenFunction: (String) -> Unit, onOpenMethod: (String) -> Unit) {
    AsyncContent(jni ?: Async.Loading, onRetry = {}, loadingText = "Matching Java_* symbols with DEX native methods…") { report ->
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(
                    "Java calls native code through JNI. A method declared `native` in Java/Kotlin is linked to a " +
                        "C function named Java_<class>_<method>, or registered at runtime from JNI_OnLoad." +
                        if (report.hasJniOnLoad) "\nThis library has JNI_OnLoad, so it may register more methods dynamically." else "",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            item { Text("Statically linked (${report.links.size})", style = MaterialTheme.typography.titleMedium) }
            if (report.links.isEmpty()) item { Text("No Java_* exports.") }
            items(report.links) { link ->
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${link.javaClass.substringAfterLast('.')}.${link.methodName}()", style = MaterialTheme.typography.titleSmall)
                        MonoText(link.symbol)
                        Row {
                            TextButton(onClick = { onOpenFunction(link.symbol) }) { Text("Disassemble") }
                            if (link.dexMethod != null) TextButton(onClick = { onOpenMethod(link.dexMethod) }) { Text("Java declaration") }
                            else Text("no matching Java method found", style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.align(androidx.compose.ui.Alignment.CenterVertically))
                        }
                    }
                }
            }
            if (report.unmatchedNativeMethods.isNotEmpty()) {
                item {
                    Text("Java native methods not exported by this library (${report.unmatchedNativeMethods.size})",
                        style = MaterialTheme.typography.titleMedium)
                    Text("Registered with RegisterNatives at runtime, or implemented in another .so.",
                        style = MaterialTheme.typography.bodySmall)
                }
                items(report.unmatchedNativeMethods) { m ->
                    Text(shortMethod(m), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().clickable { onOpenMethod(m) }.padding(vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun SymbolList(
    title: String,
    names: List<Pair<String, String>>,
    filter: String,
    onFilter: (String) -> Unit,
    onClick: ((String) -> Unit)?
) {
    val visible = remember(names, filter) {
        names.filter { filter.isBlank() || it.first.contains(filter, ignoreCase = true) }.take(1000)
    }
    Column {
        Text(title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        OutlinedTextField(filter, onFilter, label = { Text("Filter") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
            items(visible) { (name, detail) ->
                ListItem(
                    headlineContent = { Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp) },
                    supportingContent = { Text(detail) },
                    modifier = if (onClick != null) Modifier.clickable { onClick(name) } else Modifier
                )
            }
        }
    }
}

@Composable
fun DisassemblyRoute(
    onBack: () -> Unit,
    viewModel: DisassemblyViewModel = viewModel(factory = DisassemblyViewModel.Factory)
) {
    val result by viewModel.result.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(viewModel.symbol, onBack, viewModel.libPath)
        AsyncContent(result, onRetry = onBack, loadingText = "Disassembling ARM64…") { d ->
            LazyColumn(contentPadding = PaddingValues(16.dp)) {
                item {
                    Text(
                        "Static disassembly of ${d.lines.size} instructions at 0x%x. ".format(d.address) +
                            (if (d.decodedPercent < 100) "${d.decodedPercent}% decoded; the rest are shown as .inst. " else "") +
                            "This is what the CPU would execute if this function is called; it doesn't show whether it ever runs.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    d.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Spacer(Modifier.height(8.dp))
                }
                items(d.lines) { line ->
                    val target = line.target?.let { t -> d.targetNames[t]?.let { "  ; <$it>" } }.orEmpty()
                    MonoText(
                        "%6x  %08x  %-7s %s%s".format(line.address, line.raw, line.mnemonic, line.operands, target),
                        color = when {
                            !line.isKnown -> MaterialTheme.colorScheme.outline
                            line.mnemonic == "bl" || line.mnemonic == "blr" -> MaterialTheme.colorScheme.primary
                            line.isBranch -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }
        }
    }
}
