package com.example.apkinspector.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.apkinspector.model.ComponentKind
import com.example.apkinspector.model.ManifestReport
import com.example.apkinspector.model.PermissionProtection
import com.example.apkinspector.ui.components.AsyncContent
import com.example.apkinspector.ui.components.ChipTabs
import com.example.apkinspector.ui.components.InfoRow
import com.example.apkinspector.ui.components.MonoText
import com.example.apkinspector.ui.components.ScreenHeader
import com.example.apkinspector.ui.components.SectionCard
import com.example.apkinspector.viewmodel.ManifestTab
import com.example.apkinspector.viewmodel.ManifestUiState
import com.example.apkinspector.viewmodel.ManifestViewModel

@Composable
fun ManifestRoute(
    onBack: () -> Unit,
    viewModel: ManifestViewModel = viewModel(factory = ManifestViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ManifestScreen(state, onBack, viewModel::load, viewModel::selectTab)
}

@Composable
fun ManifestScreen(
    state: ManifestUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectTab: (ManifestTab) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader("Manifest & Permissions", onBack, state.report.valueOrNull?.packageName)
        ChipTabs(ManifestTab.entries, state.tab, { it.label }, onSelectTab)
        AsyncContent(state.report, onRetry, "Decoding AndroidManifest.xml…") { report ->
            when (state.tab) {
                ManifestTab.OVERVIEW -> OverviewTab(report)
                ManifestTab.PERMISSIONS -> PermissionsTab(report)
                ManifestTab.COMPONENTS -> ComponentsTab(report)
                ManifestTab.XML -> XmlTab(report)
            }
        }
    }
}

@Composable
private fun OverviewTab(report: ManifestReport) {
    val dangerous = report.permissions.count { it.protection == PermissionProtection.DANGEROUS }
    val open = report.components.count { it.openToOtherApps }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard("Package") {
                InfoRow("Package", report.packageName)
                InfoRow("Version", "${report.versionName} (${report.versionCode})")
                InfoRow("Min SDK", "${report.minSdk} (${androidName(report.minSdk)})")
                InfoRow("Target SDK", "${report.targetSdk} (${androidName(report.targetSdk)})")
                report.compileSdk?.let { InfoRow("Compile SDK", it.toString()) }
            }
        }
        item {
            SectionCard("Summary") {
                InfoRow("Permissions", "${report.permissions.size} requested, $dangerous dangerous")
                InfoRow("Defines permissions", report.definedPermissions.size.toString())
                ComponentKind.entries.forEach { kind ->
                    InfoRow(kind.label, report.components.count { it.kind == kind }.toString())
                }
                InfoRow("Open to other apps", "$open exported component(s) without a permission")
            }
        }
        item {
            SectionCard("Security-relevant flags") {
                InfoRow("Debuggable", yesNo(report.debuggable))
                InfoRow("Allows backup", yesNo(report.allowBackup))
                InfoRow("Cleartext HTTP", yesNo(report.usesCleartextTraffic))
                Text(
                    "These come from the manifest: they describe how the app is configured, not what it does.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PermissionsTab(report: ManifestReport) {
    if (report.permissions.isEmpty()) {
        Text("This app requests no permissions.", modifier = Modifier.padding(16.dp))
        return
    }
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        items(report.permissions, key = { it.name }) { perm ->
            ListItem(
                headlineContent = { Text(perm.name.removePrefix("android.permission.")) },
                supportingContent = {
                    Column {
                        Text(
                            buildString {
                                append(perm.protection.label)
                                when (perm.granted) {
                                    true -> append(" · granted")
                                    false -> append(" · not granted")
                                    null -> Unit
                                }
                            },
                            color = if (perm.protection == PermissionProtection.DANGEROUS) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        perm.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun ComponentsTab(report: ManifestReport) {
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        ComponentKind.entries.forEach { kind ->
            val list = report.components.filter { it.kind == kind }
            item(key = kind.name) {
                Text(
                    "${kind.label} (${list.size})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            items(list, key = { kind.name + it.name }) { c ->
                ListItem(
                    headlineContent = { Text(c.name.removePrefix(report.packageName)) },
                    supportingContent = {
                        Text(
                            buildString {
                                append(if (c.exported) "exported" else "private")
                                c.permission?.let { append(" · requires $it") }
                                c.authority?.let { append(" · authority $it") }
                                if (c.openToOtherApps) append(" · reachable by any app")
                            },
                            color = if (c.openToOtherApps) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun XmlTab(report: ManifestReport) {
    val xml = report.decodedXml
    if (xml == null) {
        Text("Could not decode the manifest: ${report.xmlError}", color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(16.dp))
        return
    }
    val lines = remember(xml) { xml.lines() }
    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        items(lines.size) { MonoText(lines[it]) }
    }
}

private fun yesNo(b: Boolean) = if (b) "yes" else "no"

private fun androidName(sdk: Int): String = when (sdk) {
    in 0..20 -> "Android 4.x"; 21, 22 -> "Android 5"; 23 -> "Android 6"; 24, 25 -> "Android 7"
    26, 27 -> "Android 8"; 28 -> "Android 9"; 29 -> "Android 10"; 30 -> "Android 11"; 31, 32 -> "Android 12"
    33 -> "Android 13"; 34 -> "Android 14"; 35 -> "Android 15"; 36 -> "Android 16"; else -> "API $sdk"
}
