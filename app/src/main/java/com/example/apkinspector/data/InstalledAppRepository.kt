package com.example.apkinspector.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.example.apkinspector.model.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Access to the apps installed on this device.
 * An interface so ViewModels depend on the abstraction, not on PackageManager
 * (Repository pattern, Advanced State Management deck).
 */
interface InstalledAppRepository {
    suspend fun getInstalledApps(): List<InstalledApp>
    suspend fun getApp(packageName: String): InstalledApp
}

class DeviceInstalledAppRepository(
    private val context: Context
) : InstalledAppRepository {

    override suspend fun getInstalledApps(): List<InstalledApp> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager

            // PackageInfoFlags only exists on API 33+; older devices use the int overload.
            val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }

            packages.mapNotNull { info -> info.toInstalledApp(pm) }
                .sortedBy { it.name.lowercase() }
        }

    override suspend fun getApp(packageName: String): InstalledApp =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager

            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }

            info.toInstalledApp(pm)
                ?: error("Application information missing for $packageName")
        }

    private fun PackageInfo.toInstalledApp(pm: PackageManager): InstalledApp? {
        val appInfo = applicationInfo ?: return null

        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            longVersionCode
        } else {
            @Suppress("DEPRECATION")
            versionCode.toLong()
        }

        return InstalledApp(
            name = pm.getApplicationLabel(appInfo).toString(),
            packageName = packageName,
            versionName = versionName ?: "Unknown",
            apkPath = appInfo.sourceDir,
            versionCode = code
        )
    }
}
