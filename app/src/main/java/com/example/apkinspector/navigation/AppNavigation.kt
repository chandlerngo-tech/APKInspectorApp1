package com.example.apkinspector.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.apkinspector.ui.screens.ApkDetailsRoute
import com.example.apkinspector.ui.screens.ApkSection
import com.example.apkinspector.ui.screens.AppListRoute
import com.example.apkinspector.ui.screens.ArchiveRoute
import com.example.apkinspector.ui.screens.ClassRoute
import com.example.apkinspector.ui.screens.DexRoute
import com.example.apkinspector.ui.screens.DisassemblyRoute
import com.example.apkinspector.ui.screens.FileViewerRoute
import com.example.apkinspector.ui.screens.HistoryRoute
import com.example.apkinspector.ui.screens.ManifestRoute
import com.example.apkinspector.ui.screens.MethodRoute
import com.example.apkinspector.ui.screens.NativeLibRoute
import com.example.apkinspector.ui.screens.NativeLibsRoute
import com.example.apkinspector.ui.screens.NotesRoute
import com.example.apkinspector.ui.screens.RuntimeRoute

/**
 * Every destination. {key} identifies the APK ("pkg:<package>" or "file:<name>").
 * Arguments are URL-encoded because class and method descriptors contain / ; ( ).
 * Each screen's ViewModel reads its arguments from SavedStateHandle.
 */
object Routes {
    const val APPS = "apps"
    const val HISTORY = "history"
    const val APK = "apk/{key}"
    const val MANIFEST = "apk/{key}/manifest"
    const val FILES = "apk/{key}/files"
    const val FILE = "apk/{key}/file/{path}"
    const val DEX = "apk/{key}/dex"
    const val CLASS = "apk/{key}/class/{type}"
    const val METHOD = "apk/{key}/method/{method}"
    const val NATIVE = "apk/{key}/native"
    const val LIB = "apk/{key}/lib/{lib}"
    const val DISASM = "apk/{key}/lib/{lib}/fn/{symbol}"
    const val RUNTIME = "apk/{key}/runtime"
    const val NOTES = "notes/{packageName}"

    private fun e(s: String) = Uri.encode(s)

    fun apk(key: String) = "apk/${e(key)}"
    fun manifest(key: String) = "apk/${e(key)}/manifest"
    fun files(key: String) = "apk/${e(key)}/files"
    fun file(key: String, path: String) = "apk/${e(key)}/file/${e(path)}"
    fun dex(key: String) = "apk/${e(key)}/dex"
    fun cls(key: String, type: String) = "apk/${e(key)}/class/${e(type)}"
    fun method(key: String, descriptor: String) = "apk/${e(key)}/method/${e(descriptor)}"
    fun native(key: String) = "apk/${e(key)}/native"
    fun lib(key: String, path: String) = "apk/${e(key)}/lib/${e(path)}"
    fun disasm(key: String, lib: String, symbol: String) = "apk/${e(key)}/lib/${e(lib)}/fn/${e(symbol)}"
    fun runtime(key: String) = "apk/${e(key)}/runtime"
    fun notes(packageName: String) = "notes/${e(packageName)}"
}

@Composable
fun AppNavigation() {
    val nav = rememberNavController()
    val back: () -> Unit = { nav.popBackStack() }

    NavHost(navController = nav, startDestination = Routes.APPS) {
        composable(Routes.APPS) {
            AppListRoute(
                onOpenApk = { key -> nav.navigate(Routes.apk(key)) },
                onNavigateToHistory = { nav.navigate(Routes.HISTORY) }
            )
        }

        composable(Routes.HISTORY) {
            HistoryRoute(onBack = back, onOpenApk = { key -> nav.navigate(Routes.apk(key)) })
        }

        composable(Routes.APK) {
            ApkDetailsRoute(
                onBack = back,
                onOpenSection = { key, section, packageName ->
                    nav.navigate(
                        when (section) {
                            ApkSection.MANIFEST -> Routes.manifest(key)
                            ApkSection.DEX -> Routes.dex(key)
                            ApkSection.NATIVE -> Routes.native(key)
                            ApkSection.FILES -> Routes.files(key)
                            ApkSection.RUNTIME -> Routes.runtime(key)
                            ApkSection.NOTES -> Routes.notes(packageName)
                        }
                    )
                }
            )
        }

        composable(Routes.MANIFEST) { ManifestRoute(onBack = back) }

        composable(Routes.FILES) { entry ->
            val key = entry.key()
            ArchiveRoute(onBack = back, onOpenFile = { path -> nav.openArchiveFile(key, path) })
        }

        composable(Routes.FILE) { FileViewerRoute(onBack = back) }

        composable(Routes.DEX) { entry ->
            val key = entry.key()
            DexRoute(
                onBack = back,
                onOpenClass = { nav.navigate(Routes.cls(key, it)) },
                onOpenMethod = { nav.navigate(Routes.method(key, it)) }
            )
        }

        composable(Routes.CLASS) { entry ->
            val key = entry.key()
            ClassRoute(
                onBack = back,
                onOpenClass = { nav.navigate(Routes.cls(key, it)) },
                onOpenMethod = { nav.navigate(Routes.method(key, it)) }
            )
        }

        composable(Routes.METHOD) { entry ->
            val key = entry.key()
            MethodRoute(
                onBack = back,
                onOpenMethod = { nav.navigate(Routes.method(key, it)) },
                onOpenClass = { nav.navigate(Routes.cls(key, it)) }
            )
        }

        composable(Routes.NATIVE) { entry ->
            val key = entry.key()
            NativeLibsRoute(onBack = back, onOpenLib = { nav.navigate(Routes.lib(key, it)) })
        }

        composable(Routes.LIB) { entry ->
            val key = entry.key()
            val lib = entry.arguments?.getString("lib").orEmpty()
            NativeLibRoute(
                onBack = back,
                onOpenFunction = { nav.navigate(Routes.disasm(key, lib, it)) },
                onOpenMethod = { nav.navigate(Routes.method(key, it)) }
            )
        }

        composable(Routes.DISASM) { DisassemblyRoute(onBack = back) }

        composable(Routes.RUNTIME) { entry ->
            val key = entry.key()
            RuntimeRoute(onBack = back, onOpenMethod = { nav.navigate(Routes.method(key, it)) })
        }

        composable(Routes.NOTES) { NotesRoute(onBack = back) }
    }
}

private fun androidx.navigation.NavBackStackEntry.key(): String =
    arguments?.getString("key").orEmpty()

/** DEX files open in the DEX explorer and .so files in the ELF viewer; anything else in the file viewer. */
private fun NavHostController.openArchiveFile(key: String, path: String) {
    navigate(
        when {
            path.matches(Regex("classes\\d*\\.dex")) -> Routes.dex(key)
            path.startsWith("lib/") && path.endsWith(".so") -> Routes.lib(key, path)
            else -> Routes.file(key, path)
        }
    )
}
