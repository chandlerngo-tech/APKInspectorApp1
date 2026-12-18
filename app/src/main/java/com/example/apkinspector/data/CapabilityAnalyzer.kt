package com.example.apkinspector.data

import com.example.apkinspector.data.dex.XrefIndex
import com.example.apkinspector.model.LoadedApk
import com.example.apkinspector.model.ManifestReport

/**
 * STATIC capability evidence: what the APK *asks for* (manifest permissions) and
 * what code *it contains that could* use a capability (calls into Android APIs).
 * None of this proves the app actually used the capability at runtime.
 */
data class Capability(
    val name: String,
    val explanation: String,
    val requestedPermissions: List<String>,
    /** Granted state for installed apps (null when unknown, e.g. imported APK). */
    val grantedPermissions: List<String>?,
    /** API classes referenced from DEX, with the number of call sites. */
    val apiReferences: List<Pair<String, Int>>,
    val sampleCallers: List<String>
) {
    val declared: Boolean get() = requestedPermissions.isNotEmpty()
    val referenced: Boolean get() = apiReferences.isNotEmpty()
}

object CapabilityAnalyzer {

    private class Rule(
        val name: String,
        val explanation: String,
        val permissions: List<String>,
        val classPrefixes: List<String>
    )

    private val RULES = listOf(
        Rule("Camera", "Taking photos or video",
            listOf("android.permission.CAMERA"),
            listOf("Landroid/hardware/Camera;", "Landroid/hardware/camera2/", "Landroidx/camera/")),
        Rule("Microphone", "Recording audio",
            listOf("android.permission.RECORD_AUDIO"),
            listOf("Landroid/media/AudioRecord;", "Landroid/media/MediaRecorder;", "Landroid/speech/SpeechRecognizer;")),
        Rule("Location", "Reading the device's position",
            listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION",
                "android.permission.ACCESS_BACKGROUND_LOCATION"),
            listOf("Landroid/location/LocationManager;", "Lcom/google/android/gms/location/")),
        Rule("Sensors", "Motion / environment sensors (accelerometer, gyroscope, …)",
            listOf("android.permission.BODY_SENSORS", "android.permission.HIGH_SAMPLING_RATE_SENSORS",
                "android.permission.ACTIVITY_RECOGNITION"),
            listOf("Landroid/hardware/SensorManager;")),
        Rule("Bluetooth", "Talking to nearby Bluetooth devices",
            listOf("android.permission.BLUETOOTH", "android.permission.BLUETOOTH_CONNECT",
                "android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_ADVERTISE"),
            listOf("Landroid/bluetooth/")),
        Rule("Network", "Internet access and network state",
            listOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.ACCESS_WIFI_STATE"),
            listOf("Ljava/net/URL;", "Ljava/net/HttpURLConnection;", "Ljava/net/Socket;",
                "Lokhttp3/", "Landroid/net/ConnectivityManager;", "Landroid/net/wifi/WifiManager;")),
        Rule("Storage & media", "Reading or writing shared files, photos and media",
            listOf("android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE",
                "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO",
                "android.permission.READ_MEDIA_AUDIO", "android.permission.MANAGE_EXTERNAL_STORAGE"),
            listOf("Landroid/provider/MediaStore", "Landroid/os/Environment;")),
        Rule("Contacts, calls & SMS", "Personal communication data",
            listOf("android.permission.READ_CONTACTS", "android.permission.WRITE_CONTACTS",
                "android.permission.READ_CALL_LOG", "android.permission.CALL_PHONE",
                "android.permission.READ_SMS", "android.permission.SEND_SMS",
                "android.permission.READ_PHONE_STATE"),
            listOf("Landroid/provider/ContactsContract", "Landroid/telephony/SmsManager;",
                "Landroid/telephony/TelephonyManager;", "Landroid/provider/CallLog")),
        Rule("Clipboard", "Reading or writing the clipboard",
            emptyList(), listOf("Landroid/content/ClipboardManager;")),
        Rule("Biometrics", "Fingerprint / face authentication",
            listOf("android.permission.USE_BIOMETRIC", "android.permission.USE_FINGERPRINT"),
            listOf("Landroid/hardware/biometrics/", "Landroidx/biometric/")),
        Rule("Notifications", "Posting notifications",
            listOf("android.permission.POST_NOTIFICATIONS"),
            listOf("Landroid/app/NotificationManager;", "Landroidx/core/app/NotificationManagerCompat;")),
        Rule("Dynamic code", "Loading code or native libraries at runtime",
            emptyList(),
            listOf("Ldalvik/system/DexClassLoader;", "Ldalvik/system/InMemoryDexClassLoader;",
                "Ldalvik/system/PathClassLoader;")),
    )

    fun analyze(apk: LoadedApk, manifest: ManifestReport, xrefs: XrefIndex?): List<Capability> {
        val requested = manifest.permissions.associateBy { it.name }

        return RULES.map { rule ->
            val perms = rule.permissions.filter { it in requested }
            val granted = if (apk.info.isInstalled) perms.filter { requested[it]?.granted == true } else null

            val refs = xrefs?.callSitesByClass
                ?.filterKeys { cls -> rule.classPrefixes.any { cls.startsWith(it) } }
                ?.toList()?.sortedByDescending { it.second }.orEmpty()
            val callers = refs.asSequence()
                .flatMap { (cls, _) -> xrefs?.callersIntoClass(cls).orEmpty().asSequence() }
                .distinct().take(8).toList()

            Capability(rule.name, rule.explanation, perms, granted, refs, callers)
        }.sortedWith(compareByDescending<Capability> { it.declared || it.referenced }.thenBy { it.name })
    }
}
