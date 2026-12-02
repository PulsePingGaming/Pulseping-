package lk.pulseping

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.view.WindowManager

data class DeviceProfile(
    val manufacturer: String,
    val model: String,
    val displayName: String,
    val osVersion: String,
    val ramAmount: String,
    val ramTier: String,
    val refreshRate: String,
    val densityDpi: Int
)

data class NetworkDiagnostics(
    val networkType: String,
    val localIpAddress: String
)

data class SignalReading(
    val networkType: String,
    val quality: String,
    val dbm: Int?
)

object DeviceDetector {
    fun detect(context: Context): DeviceProfile {
        val manufacturer = Build.MANUFACTURER
            .trim()
            .ifBlank { "Unknown" }
            .replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.trim().ifBlank { "Unknown device" }
        val displayName = if (model.contains(manufacturer, ignoreCase = true)) {
            model
        } else {
            "$manufacturer $model"
        }
        val memoryInfo = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memoryInfo)
        val ramAmount = memoryInfo.totalMem
            .takeIf { it > 0L }
            ?.let { "%.1fGB".format(java.util.Locale.US, it / 1024.0 / 1024.0 / 1024.0) }
            ?: "Unknown RAM"
        val ramTier = memoryInfo.totalMem
            .takeIf { it > 0L }
            ?.let(::ramTier)
            ?: "4GB"
        @Suppress("DEPRECATION")
        val refreshHz = context.getSystemService(WindowManager::class.java)
            ?.defaultDisplay
            ?.refreshRate
            ?: 60f
        val refreshRate = listOf(60, 90, 120, 144).minBy { kotlin.math.abs(it - refreshHz) }

        return DeviceProfile(
            manufacturer = manufacturer,
            model = model,
            displayName = displayName,
            osVersion = "Android ${Build.VERSION.RELEASE}",
            ramAmount = ramAmount,
            ramTier = ramTier,
            refreshRate = "${refreshRate}Hz",
            densityDpi = context.resources.displayMetrics.densityDpi
        )
    }

    fun brandPosition(manufacturer: String): Int {
        val brand = manufacturer.lowercase()
        return when {
            "infinix" in brand -> 0
            "samsung" in brand -> 1
            "xiaomi" in brand || "redmi" in brand || "poco" in brand -> 2
            "realme" in brand -> 3
            "vivo" in brand || "oppo" in brand -> 4
            "huawei" in brand || "honor" in brand -> 6
            else -> 7
        }
    }

    fun networkDiagnostics(context: Context): NetworkDiagnostics {
        val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
            ?: return NetworkDiagnostics("Offline", "Unavailable")
        val network = connectivityManager.activeNetwork
            ?: return NetworkDiagnostics("Offline", "Unavailable")
        val capabilities = connectivityManager.getNetworkCapabilities(network)
        val type = when {
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Mobile Data"
            else -> "Connected"
        }
        val address = connectivityManager.getLinkProperties(network)
            ?.linkAddresses
            ?.asSequence()
            ?.map { it.address }
            ?.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?.hostAddress
            ?: "Unavailable"
        return NetworkDiagnostics(type, address)
    }

    fun signalStrength(context: Context): SignalReading {
        val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
        val network = connectivityManager?.activeNetwork
        val capabilities = if (network != null) {
            connectivityManager.getNetworkCapabilities(network)
        } else {
            null
        }
        val networkType = when {
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "WI-FI"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "MOBILE DATA"
            capabilities != null -> "NETWORK"
            else -> "OFFLINE"
        }
        val isWifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val capabilityStrength = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            capabilities?.signalStrength?.takeIf {
                it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED
            }
        } else {
            null
        }
        val dbm = capabilityStrength ?: if (isWifi) wifiRssi(context) else null
        val quality = when {
            dbm == null -> "UNAVAILABLE"
            dbm >= -70 -> "EXCELLENT"
            dbm >= -85 -> "GOOD"
            else -> "WEAK"
        }
        return SignalReading(networkType, quality, dbm)
    }

    private fun wifiRssi(context: Context): Int? {
        return try {
            @Suppress("DEPRECATION")
            context.getSystemService(WifiManager::class.java)
                ?.connectionInfo
                ?.rssi
                ?.takeIf { it != -127 }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun ramTier(totalBytes: Long): String {
        val gigabytes = totalBytes / 1024.0 / 1024.0 / 1024.0
        return when {
            gigabytes < 2.5 -> "2GB"
            gigabytes < 3.5 -> "3GB"
            gigabytes < 5.0 -> "4GB"
            gigabytes < 7.0 -> "6GB"
            gigabytes < 10.0 -> "8GB"
            else -> "12GB+"
        }
    }
}
