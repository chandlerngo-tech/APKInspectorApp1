package com.example.apkinspector.model

/**
 * Where an APK comes from. The key is a plain string so it can travel as a
 * navigation argument and be stored in Room:
 *   "pkg:com.example.app"  an installed application
 *   "file:1734500000_app.apk"  an APK the user imported (copied into app storage)
 */
sealed interface ApkSource {
    val key: String

    data class Installed(val packageName: String) : ApkSource {
        override val key: String get() = "$PKG_PREFIX$packageName"
    }

    data class Imported(val fileName: String) : ApkSource {
        override val key: String get() = "$FILE_PREFIX$fileName"
    }

    companion object {
        private const val PKG_PREFIX = "pkg:"
        private const val FILE_PREFIX = "file:"

        fun fromKey(key: String): ApkSource = when {
            key.startsWith(PKG_PREFIX) -> Installed(key.removePrefix(PKG_PREFIX))
            key.startsWith(FILE_PREFIX) -> Imported(key.removePrefix(FILE_PREFIX))
            else -> Installed(key) // older links that passed a bare package name
        }
    }
}
