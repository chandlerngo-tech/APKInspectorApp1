package com.example.apkinspector.data

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Observed (runtime) evidence about another app, from Android's usage statistics services. */
data class RuntimeSnapshot(
    val windowDays: Int,
    val foregroundMillis: Long?,
    val lastUsedMillis: Long?,
    val appBytes: Long?,
    val dataBytes: Long?,
    val cacheBytes: Long?,
    val wifiRxBytes: Long?,
    val wifiTxBytes: Long?,
    val mobileRxBytes: Long?,
    val mobileTxBytes: Long?,
    val recentEvents: List<UsageEventItem>,
    val notes: List<String>
)

data class UsageEventItem(val timeMillis: Long, val type: String, val className: String?)

/**
 * Reads what Android lets a normal app observe about other apps once the user
 * grants "Usage access" in Settings. Process lists, memory of other apps, system
 * calls and hardware activity are NOT available to a normal app; those need
 * adb / Perfetto from a computer (see the README).
 */
class RuntimeRepository(private val context: Context) {

    fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Deprecated in API 37 but still the documented check for apps that support API 29+.
            @Suppress("DEPRECATION")
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    suspend fun snapshot(packageName: String): RuntimeSnapshot = withContext(Dispatchers.IO) {
        val notes = mutableListOf<String>()
        val end = System.currentTimeMillis()
        val start = end - TimeUnit.DAYS.toMillis(WINDOW_DAYS.toLong())
        val uid = context.packageManager.getApplicationInfo(packageName, 0).uid

        // Usage time
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val usage = runCatching { usm.queryAndAggregateUsageStats(start, end)[packageName] }
            .onFailure { notes += "Usage stats unavailable: ${it.message}" }.getOrNull()

        // Recent lifecycle events (activity resumed / paused, foreground service, …)
        val events = mutableListOf<UsageEventItem>()
        runCatching {
            val result = usm.queryEvents(end - TimeUnit.DAYS.toMillis(1), end)
            val e = UsageEvents.Event()
            while (result.hasNextEvent()) {
                result.getNextEvent(e)
                if (e.packageName == packageName) {
                    events += UsageEventItem(e.timeStamp, eventName(e.eventType), e.className)
                }
            }
        }.onFailure { notes += "Usage events unavailable: ${it.message}" }

        // Storage used
        val storage = runCatching {
            context.getSystemService(StorageStatsManager::class.java)
                .queryStatsForPackage(StorageManager.UUID_DEFAULT, packageName, Process.myUserHandle())
        }.onFailure { notes += "Storage stats unavailable: ${it.message}" }.getOrNull()

        // Network traffic by this app's UID
        val nsm = context.getSystemService(NetworkStatsManager::class.java)
        fun traffic(type: Int, label: String): Pair<Long, Long>? = runCatching {
            var rx = 0L; var tx = 0L
            nsm.querySummary(type, null, start, end).use { stats ->
                val bucket = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(bucket)
                    if (bucket.uid == uid) { rx += bucket.rxBytes; tx += bucket.txBytes }
                }
            }
            rx to tx
        }.onFailure { notes += "Network stats ($label) unavailable: ${it.message}" }
            .getOrNull()
        // NetworkStatsManager.querySummary still takes the legacy ConnectivityManager.TYPE_* values.
        @Suppress("DEPRECATION") val wifiType = ConnectivityManager.TYPE_WIFI
        @Suppress("DEPRECATION") val mobileType = ConnectivityManager.TYPE_MOBILE
        val wifi = traffic(wifiType, "Wi-Fi")
        val mobile = traffic(mobileType, "mobile")

        RuntimeSnapshot(
            windowDays = WINDOW_DAYS,
            foregroundMillis = usage?.totalTimeInForeground,
            lastUsedMillis = usage?.lastTimeUsed?.takeIf { it > 0 },
            appBytes = storage?.appBytes,
            dataBytes = storage?.dataBytes,
            cacheBytes = storage?.cacheBytes,
            wifiRxBytes = wifi?.first, wifiTxBytes = wifi?.second,
            mobileRxBytes = mobile?.first, mobileTxBytes = mobile?.second,
            recentEvents = events.sortedByDescending { it.timeMillis }.take(40),
            notes = notes
        )
    }

    private fun eventName(type: Int): String = when (type) {
        UsageEvents.Event.ACTIVITY_RESUMED -> "Activity resumed"
        UsageEvents.Event.ACTIVITY_PAUSED -> "Activity paused"
        UsageEvents.Event.ACTIVITY_STOPPED -> "Activity stopped"
        UsageEvents.Event.FOREGROUND_SERVICE_START -> "Foreground service started"
        UsageEvents.Event.FOREGROUND_SERVICE_STOP -> "Foreground service stopped"
        UsageEvents.Event.CONFIGURATION_CHANGE -> "Configuration change"
        UsageEvents.Event.USER_INTERACTION -> "User interaction"
        UsageEvents.Event.SHORTCUT_INVOCATION -> "Shortcut used"
        UsageEvents.Event.STANDBY_BUCKET_CHANGED -> "Standby bucket changed"
        else -> "Event $type"
    }

    companion object {
        const val WINDOW_DAYS = 7
    }
}
