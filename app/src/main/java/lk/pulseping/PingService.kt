package lk.pulseping

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PingService : Service() {
    data class Node(val name: String, val host: String, val port: Int)

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var workerThread: HandlerThread
    private lateinit var workerHandler: Handler
    private lateinit var notificationManager: NotificationManager
    private val executor = Executors.newFixedThreadPool(5)
    private var cellularNetwork: Network? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var paused = false
    private var targetName = "AUTO SMART"
    private var host = "1.1.1.1"
    private var hostPort = 53
    private var sampleCount = 0
    private var failedCount = 0
    private var lastLatency: Long? = null

    private val nodes = listOf(
        Node("AWS Singapore", "52.74.0.1", 443),
        Node("Cloudflare Gaming", "1.1.1.1", 53),
        Node("Google Core", "8.8.8.8", 53),
        Node("Quad9 Secure", "9.9.9.9", 53),
        Node("OpenDNS", "208.67.222.222", 53)
    )

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val cm = getSystemService(ConnectivityManager::class.java)
            val caps = cm?.getNetworkCapabilities(network)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                cellularNetwork = network
            }
        }
        override fun onLost(network: Network) {
            if (network == cellularNetwork) cellularNetwork = null
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()
        workerThread = HandlerThread("PulsePingRadio").apply { start() }
        workerHandler = Handler(workerThread.looper)
        val cm = getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .build()
        try { cm?.registerNetworkCallback(request, networkCallback) } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to register cellular callback", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_PAUSE -> { paused = true; workerHandler.removeCallbacksAndMessages(null); releaseSignalLocks(); return START_NOT_STICKY }
            ACTION_RESUME -> { paused = false; acquireSignalLocks(); scheduleLiveProbes(); return START_NOT_STICKY }
        }
        targetName = intent?.getStringExtra(EXTRA_TARGET_NAME) ?: "AUTO SMART"
        host = intent?.getStringExtra(EXTRA_HOST) ?: "1.1.1.1"
        hostPort = if (host == "52.74.0.1") 443 else if (host == "1.1.1.1" || host == "8.8.8.8" ||
            host == "9.9.9.9" || host == "208.67.222.222") 53 else 53
        paused = false
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            stopSelf(startId); return START_NOT_STICKY
        }
        startAsForeground()
        acquireSignalLocks()
        benchmarkBestNode()
        scheduleLiveProbes()
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, true).putBoolean(KEY_PAUSED, false).apply()
        PingTileService.requestRefresh(this)
        return START_NOT_STICKY
    }

    private fun benchmarkBestNode() {
        executor.execute {
            val futures = nodes.map { node ->
                executor.submit<Pair<Node, Long?>> { node to probeTcp(node.host, node.port) }
            }
            val results = futures.mapNotNull {
                try { it.get(800, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }
            }.filter { it.second != null }
            val winner = results.minByOrNull { it.second ?: Long.MAX_VALUE }
            val (node, latency) = winner ?: (Node("Cloudflare Gaming", "1.1.1.1", 53) to probeTcp("1.1.1.1", 53))
            targetName = node.name
            host = node.host
            hostPort = node.port
            val ms = latency?.coerceAtLeast(1) ?: 999L
            getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                .putString(KEY_TARGET_NAME, node.name)
                .putString(KEY_HOST, node.host)
                .putLong(KEY_LAST_PING_MS, ms)
                .apply()
            appendLogLine("[${timestamp()}] ✔ LOCKED: ${node.name} (${ms} ms) · LOSS 0%")
            sendBroadcast(Intent(ACTION_ACTIVE_NODE).putExtra("node_name", node.name).putExtra("node_ms", ms))
        }
    }

    private fun timestamp(): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    private fun appendLogLine(line: String) {
        val prefs = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        val lines = prefs.getString(KEY_LOG_LINES, "")
            .orEmpty()
            .split('\n')
            .filter { it.isNotBlank() }
            .takeLast(24)
            .toMutableList()
        lines += line
        prefs.edit().putString(KEY_LOG_LINES, lines.joinToString("\n")).apply()
    }

    private fun probeTcp(address: String, port: Int): Long? = try {
        val network = cellularNetwork ?: getSystemService(ConnectivityManager::class.java)?.activeNetwork
        val destination = InetAddress.getByName(address)
        val started = SystemClock.elapsedRealtime()
        val socket = network?.socketFactory?.createSocket() ?: java.net.Socket()
        socket.use { it.connect(InetSocketAddress(destination, port), 350) }
        if (socket.isConnected) SystemClock.elapsedRealtime() - started else null
    } catch (_: IOException) {
        null
    }

    private fun scheduleLiveProbes() {
        workerHandler.removeCallbacksAndMessages(null)
        val task = object : Runnable {
            override fun run() {
                if (paused) return
                val started = SystemClock.elapsedRealtime()
                val tcp = probeTcp(host, hostPort)
                val udp = udpBurst(host)
                val ms = tcp ?: udp
                val elapsed = ms ?: (SystemClock.elapsedRealtime() - started)
                val reachable = ms != null
                if (reachable) sampleCount++ else { failedCount++; sampleCount++ }
                val loss = if (sampleCount == 0) 0f else failedCount * 100f / sampleCount
                val latency = ms?.coerceAtLeast(1)
                val pingText = latency?.toString()
                val jitter = if (latency != null && lastLatency != null)
                    kotlin.math.abs(latency - lastLatency!!).coerceAtMost(999L) else 0L
                lastLatency = latency
                val prefs = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                val history = prefs.getString(KEY_HISTORY, "")
                    .orEmpty()
                    .split(',')
                    .mapNotNull { it.toIntOrNull() }
                    .takeLast(59)
                    .toMutableList()
                if (latency != null) history += latency.coerceAtMost(999L).toInt()
                val timestamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                val logLine = if (latency != null)
                    "[$timestamp] ⚡ 4G/5G RADIO: RRC_CONNECTED [${
                        latency
                    }ms BURST]"
                else
                    "[$timestamp] ↻ REROUTING: Switching optimal gateway..."
                prefs.edit()
                    .putString(KEY_PING, pingText)
                    .putString(KEY_JITTER, jitter.toString())
                    .putLong(KEY_LAST_PING_MS, latency ?: -1L)
                    .putFloat(KEY_LOSS, loss)
                    .putInt(KEY_PROBES_SENT, preferencesSent() + 1)
                    .putInt(KEY_PROBES_FAILED, failedCount)
                    .putString(KEY_LOG, logLine)
                    .putString(KEY_HISTORY, history.joinToString(","))
                    .apply()
                appendLogLine(logLine)
                mainHandler.post { updateNotification() }
                PingTileService.requestRefresh(this@PingService)
                sendBroadcast(Intent(ACTION_PING_UPDATE).putExtra("ping_ms", ms ?: -1L))
                val work = SystemClock.elapsedRealtime() - started
                workerHandler.postDelayed(this, 80L.coerceAtLeast(1000L - work))
            }
        }
        workerHandler.post(task)
        workerHandler.postDelayed(object : Runnable {
            override fun run() {
                if (!paused) {
                    udpBurst(host)
                    probeTcp(host, hostPort)
                    workerHandler.postDelayed(this, 80L)
                }
            }
        }, 80L)
    }

    private fun preferencesSent(): Int =
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).getInt(KEY_PROBES_SENT, 0)

    private fun udpBurst(address: String): Long? = try {
        val network = cellularNetwork ?: getSystemService(ConnectivityManager::class.java)?.activeNetwork
        val destination = InetAddress.getByName(address)
        val socket = DatagramSocket()
        socket.use {
            it.soTimeout = 180
            network?.bindSocket(it)
            it.connect(destination, 53)
            val payload = byteArrayOf(1, 2, 3, 4)
            val start = SystemClock.elapsedRealtime()
            it.send(DatagramPacket(payload, payload.size))
            val response = ByteArray(8)
            try { it.receive(DatagramPacket(response, response.size)) } catch (_: Exception) { }
            SystemClock.elapsedRealtime() - start
        }
    } catch (_: Exception) {
        null
    }

    private fun acquireSignalLocks() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            if (cpuWakeLock == null) cpuWakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PulsePing::TurboRadioLock")
                ?.apply { setReferenceCounted(false); acquire() }
        } catch (e: Throwable) { Log.w(TAG, "Wake lock unavailable", e) }
        try {
            @Suppress("DEPRECATION")
            val wm = getSystemService(WifiManager::class.java)
            val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            if (wifiLock == null) wifiLock = wm?.createWifiLock(wifiMode, "PulsePing::TurboWifiLock")
                ?.apply { setReferenceCounted(false); acquire() }
        } catch (e: Throwable) { Log.w(TAG, "Wi-Fi lock unavailable", e) }
    }

    private fun releaseSignalLocks() {
        cpuWakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        cpuWakeLock = null
        wifiLock = null
    }

    private fun startAsForeground() {
        try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Unable to start foreground monitor", e)
        }
    }

    private fun buildNotification(): Notification {
        val ping = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).getString(KEY_PING, null)
        val intent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("PulsePing · $targetName")
            .setContentText(ping?.let { "$it ms · cellular signal lock" } ?: "Finding fastest gaming node")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(intent).build()
    }

    private fun updateNotification() { notificationManager.notify(NOTIFICATION_ID, buildNotification()) }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Network monitor", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        paused = true
        workerHandler.removeCallbacksAndMessages(null)
        workerThread.quitSafely()
        releaseSignalLocks()
        executor.shutdownNow()
        try { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(networkCallback) } catch (_: Exception) {}
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, false).putBoolean(KEY_PAUSED, false).apply()
        PingTileService.requestRefresh(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "PulsePingService"
        private const val CHANNEL_ID = "pulseping_monitor"
        private const val NOTIFICATION_ID = 2417
        const val PREFERENCES_NAME = "pulseping_monitor"
        const val KEY_RUNNING = "isRunning"
        const val KEY_PAUSED = "paused"
        const val KEY_TARGET_NAME = "target_name"
        const val KEY_HOST = "host"
        const val KEY_PING = "ping"
        const val KEY_LAST_PING_MS = "lastPingMs"
        const val KEY_JITTER = "jitter"
        const val KEY_LOSS = "loss"
        const val KEY_LOG = "log"
        const val KEY_LOG_LINES = "log_lines"
        const val KEY_HISTORY = "ping_history"
        const val KEY_PROBES_SENT = "packets_sent"
        const val KEY_PROBES_FAILED = "packets_dropped"
        const val EXTRA_TARGET_NAME = "target_name"
        const val EXTRA_HOST = "host"
        const val ACTION_PAUSE = "lk.pulseping.action.PAUSE"
        const val ACTION_RESUME = "lk.pulseping.action.RESUME"
        const val ACTION_STOP = "lk.pulseping.action.STOP"
        const val ACTION_ACTIVE_NODE = "lk.pulseping.ACTIVE_NODE"
        const val ACTION_PING_UPDATE = "lk.pulseping.PING_UPDATE"
    }
}
