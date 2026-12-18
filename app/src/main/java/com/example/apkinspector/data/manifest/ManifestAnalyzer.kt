package com.example.apkinspector.data.manifest

import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import com.example.apkinspector.model.ApkInfo
import com.example.apkinspector.model.ComponentEntry
import com.example.apkinspector.model.ComponentKind
import com.example.apkinspector.model.ManifestReport
import com.example.apkinspector.model.PermissionEntry
import com.example.apkinspector.model.PermissionProtection
import java.util.zip.ZipFile

/**
 * Builds a manifest report from two sources:
 *  - PackageManager, which already parses permissions and components for us
 *    (works for installed apps and for APK files via getPackageArchiveInfo), and
 *  - our BinaryXmlDecoder, for the full readable AndroidManifest.xml text.
 * Blocking work: call from Dispatchers.IO.
 */
class ManifestAnalyzer(private val pm: PackageManager) {

    fun analyze(info: ApkInfo): ManifestReport {
        val pkg = loadPackageInfo(info)
            ?: error("PackageManager could not parse this APK's manifest")
        val app = pkg.applicationInfo

        val requested = pkg.requestedPermissions.orEmpty()
        val flags = pkg.requestedPermissionsFlags
        val permissions = requested.mapIndexed { i, name ->
            val granted = if (info.isInstalled && flags != null && i < flags.size) {
                flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            } else null
            describePermission(name, granted)
        }.sortedWith(compareBy({ it.protection.ordinal != 1 }, { it.name }))

        val components = buildList {
            pkg.activities?.forEach { add(it.toEntry(ComponentKind.ACTIVITY, it.permission)) }
            pkg.services?.forEach { add(it.toEntry(ComponentKind.SERVICE, it.permission)) }
            pkg.receivers?.forEach { add(it.toEntry(ComponentKind.RECEIVER, it.permission)) }
            pkg.providers?.forEach {
                add(it.toEntry(ComponentKind.PROVIDER, it.readPermission ?: it.writePermission, it.authority))
            }
        }

        var xml: String? = null
        var xmlError: String? = null
        try {
            ZipFile(info.apkPath).use { zip ->
                val entry = zip.getEntry("AndroidManifest.xml") ?: error("AndroidManifest.xml missing")
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                xml = BinaryXmlDecoder().decode(bytes)
            }
        } catch (e: Exception) {
            xmlError = e.message ?: e.javaClass.simpleName
        }

        val appFlags = app?.flags ?: 0
        return ManifestReport(
            packageName = pkg.packageName,
            versionName = pkg.versionName ?: "Unknown",
            versionCode = info.versionCode,
            minSdk = app?.minSdkVersion ?: info.minSdk,
            targetSdk = app?.targetSdkVersion ?: info.targetSdk,
            compileSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                app?.compileSdkVersion?.takeIf { it > 0 }
            } else null,
            debuggable = appFlags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
            allowBackup = appFlags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0,
            usesCleartextTraffic = appFlags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC != 0,
            permissions = permissions,
            definedPermissions = pkg.permissions?.map { it.name }.orEmpty(),
            components = components,
            decodedXml = xml,
            xmlError = xmlError
        )
    }

    private fun loadPackageInfo(info: ApkInfo): PackageInfo? {
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS
        return if (info.isInstalled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(info.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(info.packageName, flags)
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(info.apkPath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(info.apkPath, flags)
            }
        }
    }

    private fun describePermission(name: String, granted: Boolean?): PermissionEntry {
        val permInfo = try {
            pm.getPermissionInfo(name, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
        val protection = when {
            permInfo == null -> PermissionProtection.UNKNOWN
            else -> {
                val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    permInfo.protection
                } else {
                    @Suppress("DEPRECATION")
                    permInfo.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
                }
                when (base) {
                    PermissionInfo.PROTECTION_NORMAL -> PermissionProtection.NORMAL
                    PermissionInfo.PROTECTION_DANGEROUS -> PermissionProtection.DANGEROUS
                    PermissionInfo.PROTECTION_SIGNATURE,
                    @Suppress("DEPRECATION") PermissionInfo.PROTECTION_SIGNATURE_OR_SYSTEM ->
                        PermissionProtection.SIGNATURE
                    else -> PermissionProtection.INTERNAL
                }
            }
        }
        return PermissionEntry(
            name = name,
            protection = protection,
            granted = granted,
            description = permInfo?.loadDescription(pm)?.toString()
        )
    }

    private fun ComponentInfo.toEntry(
        kind: ComponentKind,
        permission: String?,
        authority: String? = null
    ) = ComponentEntry(
        kind = kind,
        name = name,
        exported = exported,
        permission = permission,
        authority = authority
    )
}
