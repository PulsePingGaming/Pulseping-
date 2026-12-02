package lk.pulseping

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyManager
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
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true ->
                cellularNetworkType(context)
            capabilities != null -> "NETWORK"
            else -> "OFFLINE"
        }
        val isWifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val capabilityStrength = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            capabilities?.signalStrength?.takeIf {
                it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && !it.isInvalidSignalStrength()
            }
        } else {
            null
        }
        val dbm = capabilityStrength
            ?: if (isWifi) wifiRssi(context) else cellularDbm(context)
        val quality = when {
            dbm == null && hasInternet -> "CONNECTED"
            dbm == null -> "UNAVAILABLE"
            dbm >= -70 -> "EXCELLENT"
            dbm >= -85 -> "GOOD"
            else -> "WEAK"
        }
        return SignalReading(networkType, quality, dbm)
    }

    private fun cellularNetworkType(context: Context): String {
        val networkType = try {
            context.getSystemService(TelephonyManager::class.java)?.dataNetworkType
        } catch (_: SecurityException) {
            null
        }
        return when (networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            TelephonyManager.NETWORK_TYPE_LTE_CA -> "4.5G LTE"
            TelephonyManager.NETWORK_TYPE_LTE -> "4G"
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_CDMA,
            TelephonyManager.NETWORK_TYPE_1xRTT,
            TelephonyManager.NETWORK_TYPE_IDEN,
            TelephonyManager.NETWORK_TYPE_GSM -> "2G"
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_EVDO_B,
            TelephonyManager.NETWORK_TYPE_EHRPD,
            TelephonyManager.NETWORK_TYPE_HSPAP -> "3G"
            else -> "4G/5G"
        }
    }

    private fun cellularDbm(context: Context): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            context.getSystemService(TelephonyManager::class.java)
                ?.signalStrength
                ?.dbm
                ?.takeUnless { it.isInvalidSignalStrength() }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun wifiRssi(context: Context): Int? {
        return try {
            @Suppress("DEPRECATION")
            context.getSystemService(WifiManager::class.java)
                ?.connectionInfo
                ?.rssi
                ?.takeUnless { it.isInvalidSignalStrength() }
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

    private fun Int.isInvalidSignalStrength(): Boolean =
        this == INVALID_SIGNAL_STRENGTH || this == Int.MAX_VALUE

    private const val INVALID_SIGNAL_STRENGTH = -127
}
