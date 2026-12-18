package com.example.apkinspector.model

enum class PermissionProtection(val label: String) {
    NORMAL("normal"),
    DANGEROUS("dangerous"),
    SIGNATURE("signature"),
    INTERNAL("internal"),
    UNKNOWN("unknown / custom")
}

data class PermissionEntry(
    val name: String,
    val protection: PermissionProtection,
    /** Only known for installed apps; null for imported APKs. */
    val granted: Boolean?,
    val description: String?
)

enum class ComponentKind(val label: String) {
    ACTIVITY("Activities"),
    SERVICE("Services"),
    RECEIVER("Broadcast receivers"),
    PROVIDER("Content providers")
}

data class ComponentEntry(
    val kind: ComponentKind,
    val name: String,
    val exported: Boolean,
    val permission: String?,
    val authority: String? = null
) {
    /** Exported and not protected by a permission: any app can start / query it. */
    val openToOtherApps: Boolean get() = exported && permission == null
}

data class ManifestReport(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val compileSdk: Int?,
    val debuggable: Boolean,
    val allowBackup: Boolean,
    val usesCleartextTraffic: Boolean,
    val permissions: List<PermissionEntry>,
    val definedPermissions: List<String>,
    val components: List<ComponentEntry>,
    /** AndroidManifest.xml decoded from Android's binary XML format into readable text. */
    val decodedXml: String?,
    val xmlError: String?
)
