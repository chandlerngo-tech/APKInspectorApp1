package com.example.apkinspector.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apkinspector.data.dex.InstructionKind
import com.example.apkinspector.data.dex.MethodDetail
import com.example.apkinspector.data.dex.descriptorToJava
import com.example.apkinspector.ui.components.AsyncContent
import com.example.apkinspector.ui.components.ChipTabs
import com.example.apkinspector.ui.components.InfoRow
import com.example.apkinspector.ui.components.MonoText
import com.example.apkinspector.ui.components.ScreenHeader
import com.example.apkinspector.ui.components.SectionCard
import com.example.apkinspector.ui.components.formatBytes
import com.example.apkinspector.viewmodel.Async
import com.example.apkinspector.viewmodel.ClassTab
import com.example.apkinspector.viewmodel.ClassViewModel
import com.example.apkinspector.viewmodel.DexTab
import com.example.apkinspector.viewmodel.DexUiState
import com.example.apkinspector.viewmodel.DexViewModel
import com.example.apkinspector.viewmodel.MethodViewModel

// ======================================================================= DEX explorer

@Composable
fun DexRoute(
    onBack: () -> Unit,
    onOpenClass: (type: String) -> Unit,
    onOpenMethod: (descriptor: String) -> Unit,
    viewModel: DexViewModel = viewModel(factory = DexViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()

    BackHandler(enabled = state.selectedPackage != null && query.isEmpty()) { viewModel.closePackage() }

    DexScreen(
        state = state,
        query = query,
        onBack = { if (!viewModel.closePackage()) onBack() },
        onRetry = viewModel::load,
        onQueryChange = viewModel::onQueryChange,
        onSelectTab = viewModel::selectTab,
        onOpenPackage = viewModel::openPackage,
        onOpenClass = onOpenClass,
        onInspectString = viewModel::inspectString
    )

    state.inspectedString?.let { value ->
        StringUsersDialog(value, state.stringUsers, onOpenMethod = {
            viewModel.dismissString(); onOpenMethod(it)
        }, onDismiss = viewModel::dismissString)
    }
}

@Composable
fun DexScreen(
    state: DexUiState,
    query: String,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectTab: (DexTab) -> Unit,
    onOpenPackage: (String) -> Unit,
    onOpenClass: (String) -> Unit,
    onInspectString: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            "DEX Explorer",
            onBack,
            state.selectedPackage?.let { "package ${it.ifEmpty { "(default)" }}" }
        )
        AsyncContent(state.overview, onRetry, "Parsing DEX files with dexlib2…") { overview ->
            Column {
                Text(
                    "${overview.dexFiles.joinToString { "${it.first} (${formatBytes(it.second)})" }}\n" +
                        "${overview.classCount} classes · ${overview.methodCount} method refs · " +
                        "${overview.fieldCount} field refs · ${overview.stringCount} strings",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Spacer(Modifier.height(8.dp))
                ChipTabs(DexTab.entries, state.tab, { it.label }, onSelectTab)
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    label = { Text(if (state.tab == DexTab.CLASSES) "Search all classes" else "Search strings") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                )
                LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                    if (state.truncated) item {
                        Text("Showing the first ${DexViewModel.MAX_ROWS} results; refine the search.",
                            style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    when (state.tab) {
                        DexTab.CLASSES -> {
                            items(state.packages, key = { "p:" + it.first }) { (pkg, count) ->
                                ListItem(
                                    headlineContent = { Text(pkg.ifEmpty { "(default package)" }) },
                                    supportingContent = { Text("$count classes") },
                                    modifier = Modifier.clickable { onOpenPackage(pkg) }
                                )
                                HorizontalDivider()
                            }
                            items(state.classes, key = { "c:" + it.type }) { cls ->
                                ListItem(
                                    headlineContent = { Text((if (cls.isInterface) "interface " else "") + cls.simpleName) },
                                    supportingContent = { Text("${cls.javaName} · ${cls.dexName}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.clickable { onOpenClass(cls.type) }
                                )
                                HorizontalDivider()
                            }
                        }
                        DexTab.STRINGS -> items(state.strings) { s ->
                            Text(
                                s.ifEmpty { "\"\"" },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().clickable { onInspectString(s) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StringUsersDialog(value: String, users: Async<List<String>>?, onOpenMethod: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Used by") },
        text = {
            Column {
                MonoText("\"${value.take(200)}\"")
                Spacer(Modifier.height(8.dp))
                when (users) {
                    null, Async.Loading -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        Text("  Building cross-references…")
                    }
                    is Async.Failed -> Text(users.message, color = MaterialTheme.colorScheme.error)
                    is Async.Ready -> if (users.value.isEmpty()) Text("No method references this string (it may be a type or member name).")
                    else LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(users.value) { m ->
                            Text(shortMethod(m), fontSize = 13.sp,
                                modifier = Modifier.fillMaxWidth().clickable { onOpenMethod(m) }.padding(vertical = 6.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

// ======================================================================= Class

@Composable
fun ClassRoute(
    onBack: () -> Unit,
    onOpenClass: (String) -> Unit,
    onOpenMethod: (String) -> Unit,
    viewModel: ClassViewModel = viewModel(factory = ClassViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val detail = state.detail.valueOrNull

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(detail?.javaName?.substringAfterLast('.') ?: "Class", onBack, detail?.javaName)
        ChipTabs(ClassTab.entries, state.tab, { it.label }, viewModel::selectTab)
        AsyncContent(state.detail, viewModel::load) { cls ->
            when (state.tab) {
                ClassTab.MEMBERS -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        SectionCard("Class") {
                            InfoRow("Modifiers", cls.flags.ifEmpty { "(package-private)" })
                            InfoRow("Extends", cls.superclass ?: "—")
                            if (cls.interfaces.isNotEmpty()) InfoRow("Implements", cls.interfaces.joinToString())
                            InfoRow("Defined in", cls.dexName)
                            cls.sourceFile?.let { InfoRow("Source file", it) }
                        }
                    }
                    item { Text("Fields (${cls.fields.size})", style = MaterialTheme.typography.titleMedium) }
                    items(cls.fields) { f ->
                        Column {
                            MonoText("${f.flags} ${f.type} ${f.name}".trim())
                            f.initialValue?.let { MonoText("    = $it", color = MaterialTheme.colorScheme.tertiary) }
                        }
                    }
                    item { Text("Methods (${cls.methods.size})", style = MaterialTheme.typography.titleMedium) }
                    items(cls.methods, key = { it.descriptor }) { m ->
                        OutlinedCard(modifier = Modifier.fillMaxWidth().clickable { onOpenMethod(m.descriptor) }) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                MonoText(m.signature)
                                Text(
                                    listOfNotNull(
                                        m.flags.ifEmpty { null },
                                        when {
                                            m.isNative -> "native: implemented in a .so library"
                                            m.isAbstract -> "abstract: no code"
                                            else -> "${m.instructionCount} instructions"
                                        }
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                ClassTab.SMALI -> AsyncContent(state.smali ?: Async.Loading, { viewModel.selectTab(ClassTab.SMALI) }, "Running baksmali…") { lines ->
                    LazyColumn(contentPadding = PaddingValues(16.dp)) {
                        items(lines.size) { MonoText(lines[it]) }
                    }
                }
            }
        }
    }
}

// ======================================================================= Method

@Composable
fun MethodRoute(
    onBack: () -> Unit,
    onOpenMethod: (String) -> Unit,
    onOpenClass: (String) -> Unit,
    viewModel: MethodViewModel = viewModel(factory = MethodViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            viewModel.descriptor.substringAfter("->").substringBefore('('),
            onBack,
            descriptorToJava(viewModel.descriptor.substringBefore("->"))
        )
        AsyncContent(state.detail, viewModel::load, "Decoding Dalvik bytecode…") { m ->
            MethodBody(m, state.definedCallees, state.callers, onOpenMethod, onOpenClass)
        }
    }
}

@Composable
private fun MethodBody(
    m: MethodDetail,
    definedCallees: Set<String>,
    callers: Async<List<String>>,
    onOpenMethod: (String) -> Unit,
    onOpenClass: (String) -> Unit
) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            SectionCard("Signature") {
                MonoText("${m.accessFlags} ${m.returnType} ${m.name}(${m.parameters.joinToString()})".trim())
                Text(
                    "Registers: ${m.registerCount} (${m.parameterRegisterCount} hold parameters, shown as p0…" +
                        if (!m.accessFlags.contains("static")) "; p0 is 'this')" else ")",
                    style = MaterialTheme.typography.bodySmall
                )
                TextButton(onClick = { onOpenClass(m.definingClass) }) { Text("Open class ${descriptorToJava(m.definingClass).substringAfterLast('.')}") }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (!m.hasCode) item {
            Text(
                when {
                    m.isNative -> "This is a native method: its code is machine code in a .so library (see Native libraries → JNI)."
                    m.isAbstract -> "Abstract method: subclasses provide the code."
                    else -> "No code."
                }
            )
        }

        if (m.tryBlocks.isNotEmpty()) item {
            SectionCard("Exception handlers") {
                m.tryBlocks.forEach { tb ->
                    MonoText(":L%04x – :L%04x".format(tb.start, tb.end) + tb.handlers.joinToString("") {
                        "\n    catch ${descriptorToJava(it.first)} → :L%04x".format(it.second)
                    })
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (m.hasCode) item {
            Text("Bytecode (${m.instructions.size} instructions)", style = MaterialTheme.typography.titleMedium)
            Text("Tap an invoke to open the called method.", style = MaterialTheme.typography.bodySmall)
        }
        items(m.instructions) { insn ->
            Column {
                if (insn.isBranchTarget) MonoText(":L%04x".format(insn.offset), color = MaterialTheme.colorScheme.tertiary)
                val canOpen = insn.invokedMethod != null && insn.invokedMethod in definedCallees
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .then(if (canOpen) Modifier.clickable { onOpenMethod(insn.invokedMethod!!) } else Modifier)
                        .background(if (canOpen) MaterialTheme.colorScheme.primary.copy(alpha = 0.06f) else Color.Transparent)
                ) {
                    MonoText("%04x ".format(insn.offset), color = MaterialTheme.colorScheme.outline)
                    MonoText(insn.opcode + " " + insn.operands, color = colorFor(insn.kind))
                }
            }
        }

        item {
            Spacer(Modifier.height(12.dp))
            SectionCard("Calls (${m.callees.size})") {
                if (m.callees.isEmpty()) Text("This method calls nothing.")
                m.callees.forEach { c ->
                    val inApk = c in definedCallees
                    Text(
                        shortMethod(c) + if (inApk) "" else "  (framework / library)",
                        fontSize = 13.sp,
                        color = if (inApk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                            .then(if (inApk) Modifier.clickable { onOpenMethod(c) } else Modifier).padding(vertical = 4.dp)
                    )
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            SectionCard("Called by") {
                when (callers) {
                    Async.Loading -> Text("Scanning every method for calls… (first time only)")
                    is Async.Failed -> Text(callers.message, color = MaterialTheme.colorScheme.error)
                    is Async.Ready -> if (callers.value.isEmpty()) Text("No callers inside this APK (it may be called by the framework, reflection or a lambda).")
                    else callers.value.forEach { c ->
                        Text(shortMethod(c), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth().clickable { onOpenMethod(c) }.padding(vertical = 4.dp))
                    }
                }
            }
        }
        if (m.strings.isNotEmpty()) item {
            Spacer(Modifier.height(8.dp))
            SectionCard("Strings used (${m.strings.size})") { m.strings.forEach { MonoText("\"${it.take(200)}\"") } }
        }
        if (m.fields.isNotEmpty()) item {
            Spacer(Modifier.height(8.dp))
            SectionCard("Fields used (${m.fields.size})") { m.fields.forEach { MonoText(it) } }
        }
    }
}

@Composable
private fun colorFor(kind: InstructionKind): Color = when (kind) {
    InstructionKind.INVOKE -> MaterialTheme.colorScheme.primary
    InstructionKind.BRANCH -> MaterialTheme.colorScheme.tertiary
    InstructionKind.RETURN, InstructionKind.THROW -> MaterialTheme.colorScheme.error
    InstructionKind.CONST -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.onSurface
}

/** Lcom/a/Foo;->bar(I)V  ->  Foo.bar(int) */
fun shortMethod(descriptor: String): String {
    val cls = descriptorToJava(descriptor.substringBefore("->")).substringAfterLast('.')
    val name = descriptor.substringAfter("->").substringBefore('(')
    val params = descriptor.substringAfter('(').substringBefore(')')
    return "$cls.$name(${splitParams(params).joinToString { descriptorToJava(it).substringAfterLast('.') }})"
}

private fun splitParams(s: String): List<String> {
    val out = mutableListOf<String>()
    var i = 0
    while (i < s.length) {
        val start = i
        while (s[i] == '[') i++
        if (s[i] == 'L') i = s.indexOf(';', i)
        i++
        out += s.substring(start, i)
    }
    return out
}
