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
    val quality: String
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
            "infinix" in brand -> 1
            "tecno" in brand -> 2
            "itel" in brand -> 3
            "samsung" in brand -> 4
            "xiaomi" in brand || "redmi" in brand || "poco" in brand -> 5
            "realme" in brand -> 6
            "oppo" in brand -> 7
            "vivo" in brand -> 8
            "iqoo" in brand -> 9
            "oneplus" in brand -> 10
            "motorola" in brand -> 11
            "huawei" in brand -> 12
            "honor" in brand -> 13
            "google" in brand -> 14
            "asus" in brand -> 15
            else -> 0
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
        val isWifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val isCellular = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val networkType = when {
            isWifi -> "WI-FI"
            isCellular && hasInternet -> "4G/5G"
            isCellular -> cellularNetworkType(context)
            capabilities != null -> "NETWORK"
            else -> "OFFLINE"
        }
        val quality = if (hasInternet && (isWifi || isCellular)) {
            "CONNECTED"
        } else if (isWifi) {
            wifiRssi(context).toWifiSignalQuality()
        } else if (isCellular) {
            cellularSignalLevel(context).toSignalQuality()
        } else {
            "UNAVAILABLE"
        }
        return SignalReading(networkType, quality)
    }

    private fun cellularNetworkType(context: Context): String {
        val networkType = try {
            context.getSystemService(TelephonyManager::class.java)?.dataNetworkType
        } catch (_: SecurityException) {
            null
        }
        return when (networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            19 -> "4.5G LTE"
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

    private fun cellularSignalLevel(context: Context): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return try {
            context.getSystemService(TelephonyManager::class.java)
                ?.signalStrength
                ?.level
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

    private fun Int?.toSignalQuality(): String = when (this) {
        4 -> "EXCELLENT"
        3 -> "GOOD"
        1, 2 -> "WEAK"
        else -> "UNAVAILABLE"
    }

    private fun Int?.toWifiSignalQuality(): String = when {
        this == null || this.isInvalidSignalStrength() -> "UNAVAILABLE"
        this >= -70 -> "EXCELLENT"
        this >= -85 -> "GOOD"
        else -> "WEAK"
    }

    private fun Int.isInvalidSignalStrength(): Boolean =
        this == INVALID_SIGNAL_STRENGTH || this == Int.MAX_VALUE

    private const val INVALID_SIGNAL_STRENGTH = -127
}
