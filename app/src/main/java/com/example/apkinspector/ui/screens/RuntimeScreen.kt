package com.example.apkinspector.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apkinspector.data.Capability
import com.example.apkinspector.data.RuntimeSnapshot
import com.example.apkinspector.data.dex.descriptorToJava
import com.example.apkinspector.ui.components.AsyncContent
import com.example.apkinspector.ui.components.InfoRow
import com.example.apkinspector.ui.components.MonoText
import com.example.apkinspector.ui.components.ScreenHeader
import com.example.apkinspector.ui.components.SectionCard
import com.example.apkinspector.ui.components.formatBytes
import com.example.apkinspector.ui.components.formatDate
import com.example.apkinspector.ui.components.formatDuration
import com.example.apkinspector.viewmodel.Async
import com.example.apkinspector.viewmodel.RuntimeUiState
import com.example.apkinspector.viewmodel.RuntimeViewModel

@Composable
fun RuntimeRoute(
    onBack: () -> Unit,
    onOpenMethod: (String) -> Unit,
    viewModel: RuntimeViewModel = viewModel(factory = RuntimeViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Re-check when the user comes back from the Settings screen.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshRuntime()
        onPauseOrDispose { }
    }

    RuntimeScreen(
        state = state,
        onBack = onBack,
        onRetry = viewModel::loadCapabilities,
        onOpenMethod = onOpenMethod,
        onGrantUsageAccess = {
            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
    )
}

@Composable
fun RuntimeScreen(
    state: RuntimeUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenMethod: (String) -> Unit,
    onGrantUsageAccess: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader("Capabilities & Runtime", onBack, state.appName)
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SectionCard("Three kinds of evidence") {
                    Text("1. Static capability: what the APK requests (permissions) and what its code references (API calls). " +
                        "It shows what the app *can* do.", style = MaterialTheme.typography.bodySmall)
                    Text("2. Runtime behavior: what Android recorded the app actually doing (usage time, data, network).",
                        style = MaterialTheme.typography.bodySmall)
                    Text("3. Hardware execution (CPU instructions, GPU work, sensor reads) can't be observed by a normal app. " +
                        "It needs Perfetto traces captured from a computer (see the last card).",
                        style = MaterialTheme.typography.bodySmall)
                }
            }

            item { Text("1 · Static capabilities", style = MaterialTheme.typography.titleLarge) }
            item {
                AsyncContent(state.capabilities, onRetry, "Scanning permissions and every method's API calls…") { caps ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!state.codeScanned) Text("No DEX code was scanned; only permissions are shown.",
                            style = MaterialTheme.typography.bodySmall)
                        caps.forEach { CapabilityCard(it, onOpenMethod) }
                    }
                }
            }

            item { Text("2 · Runtime evidence", style = MaterialTheme.typography.titleLarge) }
            item { RuntimeSection(state, onGrantUsageAccess) }

            item { Text("3 · Hardware & system tracing", style = MaterialTheme.typography.titleLarge) }
            item { PerfettoCard() }
        }
    }
}

@Composable
private fun CapabilityCard(cap: Capability, onOpenMethod: (String) -> Unit) {
    var expanded by rememberSaveable(cap.name) { mutableStateOf(false) }
    val status = when {
        cap.declared && cap.referenced -> "requested + used in code"
        cap.declared -> "requested, no direct API calls found"
        cap.referenced -> "API calls in code, no permission requested"
        else -> "no evidence"
    }
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row {
                Text(cap.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(
                    status,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (cap.declared || cap.referenced) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                )
            }
            Text(cap.explanation, style = MaterialTheme.typography.bodySmall)
            if (cap.requestedPermissions.isNotEmpty()) {
                Text("Permissions: " + cap.requestedPermissions.joinToString { p ->
                    p.removePrefix("android.permission.") +
                        when { cap.grantedPermissions == null -> ""; p in cap.grantedPermissions -> " (granted)"; else -> " (not granted)" }
                }, style = MaterialTheme.typography.bodySmall)
            }
            if (cap.referenced) {
                TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (expanded) "Hide code evidence" else "Show code evidence (${cap.apiReferences.sumOf { it.second }} call sites)")
                }
                if (expanded) {
                    cap.apiReferences.take(10).forEach { (cls, n) -> MonoText("${descriptorToJava(cls)} × $n") }
                    if (cap.sampleCallers.isNotEmpty()) Text("Called from:", style = MaterialTheme.typography.labelMedium)
                    cap.sampleCallers.forEach { c ->
                        TextButton(onClick = { onOpenMethod(c) }, contentPadding = PaddingValues(0.dp)) { Text(shortMethod(c)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RuntimeSection(state: RuntimeUiState, onGrantUsageAccess: () -> Unit) {
    when {
        !state.isInstalled -> SectionCard("Not installed") {
            Text("This APK was imported, not installed, so it has never run on this device. There is no runtime evidence.")
        }
        !state.hasUsageAccess -> SectionCard("Usage access needed") {
            Text("Android only shares other apps' usage, storage and network statistics after you allow it in " +
                "Settings → Usage access → APK Inspector.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = onGrantUsageAccess) { Text("Open Usage access settings") }
        }
        else -> AsyncContent(state.runtime ?: Async.Loading, onRetry = {}) { snap -> RuntimeCards(snap) }
    }
}

@Composable
private fun RuntimeCards(s: RuntimeSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionCard("Usage (last ${s.windowDays} days)") {
            InfoRow("Time in foreground", s.foregroundMillis?.let(::formatDuration) ?: "unknown")
            InfoRow("Last used", s.lastUsedMillis?.let(::formatDate) ?: "not in this period")
        }
        SectionCard("Storage on this device") {
            InfoRow("App code", s.appBytes?.let(::formatBytes) ?: "unknown")
            InfoRow("User data", s.dataBytes?.let(::formatBytes) ?: "unknown")
            InfoRow("Cache", s.cacheBytes?.let(::formatBytes) ?: "unknown")
        }
        SectionCard("Network traffic (last ${s.windowDays} days)") {
            InfoRow("Wi-Fi ↓ / ↑", "${s.wifiRxBytes?.let(::formatBytes) ?: "?"} / ${s.wifiTxBytes?.let(::formatBytes) ?: "?"}")
            InfoRow("Mobile ↓ / ↑", "${s.mobileRxBytes?.let(::formatBytes) ?: "?"} / ${s.mobileTxBytes?.let(::formatBytes) ?: "?"}")
            Text("Bytes Android counted for this app's UID. Shows that networking happened, not what was sent.",
                style = MaterialTheme.typography.bodySmall)
        }
        SectionCard("Lifecycle events (last 24 h)") {
            if (s.recentEvents.isEmpty()) Text("No events recorded.")
            s.recentEvents.forEach { e ->
                Text("${formatDate(e.timeMillis)} · ${e.type}" + (e.className?.let { " · ${it.substringAfterLast('.')}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (s.notes.isNotEmpty()) {
            SectionCard("Unavailable data") { s.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall) } }
        }
    }
}

@Composable
private fun PerfettoCard() {
    SectionCard("Perfetto (desktop companion)") {
        Text(
            "To see real CPU scheduling, system calls, binder transactions (camera, location, sensor service calls) " +
                "and GPU activity, record a system trace from a computer with adb, then open it at ui.perfetto.dev:",
            style = MaterialTheme.typography.bodySmall
        )
        MonoText("adb shell perfetto -o /data/misc/perfetto-traces/trace.pftrace -t 20s \\\n  sched freq idle am wm gfx view binder_driver hal camera")
        MonoText("adb pull /data/misc/perfetto-traces/trace.pftrace")
        Text("A normal app can't record this itself; tracing needs shell (adb) or system privileges.",
            style = MaterialTheme.typography.bodySmall)
    }
}
