package lk.pulseping

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class PingService : Service() {
    data class Node(val name: String, val host: String, val port: Int)

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var workerThread: HandlerThread
    private lateinit var workerHandler: Handler
    private lateinit var notificationManager: NotificationManager
    private val executor = Executors.newFixedThreadPool(6)
    @Volatile private var lastNetwork: Network? = null
    @Volatile private var autoMode = false
    private var latencySum = 0L
    private var jitterSum = 0L
    private var minLatency = Long.MAX_VALUE
    private var maxLatency = 0L
    private var lastAlertAt = 0L
    private var keepAlive: ScheduledExecutorService? = null
    private var keepAliveCleanup: Runnable? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var paused = false
    private var targetName = "AUTO SMART"
    @Volatile private var host = "1.1.1.1"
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
            val changed = network != lastNetwork
            lastNetwork = network
            if (changed && autoMode && !paused) benchmarkBestNode()
        }
        override fun onLost(network: Network) {
            if (network == lastNetwork) lastNetwork = null
        }
    }

    private val deviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val prefs = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                if (prefs.getBoolean(KEY_STOP_SCREEN_OFF, false)) stopSelf()
                return
            }
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (prefs.getBoolean(KEY_STOP_LOW_BATTERY, false) && !charging &&
                level >= 0 && level * 100 / scale <= 15) stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()
        workerThread = HandlerThread("PulsePingRadio").apply { start() }
        workerHandler = Handler(workerThread.looper)
        val cm = getSystemService(ConnectivityManager::class.java)
        lastNetwork = cm?.activeNetwork
        try { cm?.registerDefaultNetworkCallback(networkCallback) } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to register network callback", e)
        }
        registerReceiver(deviceReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_PAUSE -> { paused = true; workerHandler.removeCallbacksAndMessages(null); stopKeepAlive(); releaseSignalLocks(); return START_NOT_STICKY }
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
        sampleCount = 0; failedCount = 0; lastLatency = null
        latencySum = 0; jitterSum = 0; minLatency = Long.MAX_VALUE; maxLatency = 0
        autoMode = targetName == "AUTO SMART"
        if (autoMode) benchmarkBestNode()
        scheduleLiveProbes()
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, true).putBoolean(KEY_PAUSED, false).apply()
        PingTileService.requestRefresh(this)
        return START_NOT_STICKY
    }

    private fun benchmarkBestNode() {
        executor.execute {
            val futures = nodes.map { node ->
                executor.submit<Pair<Node, Long?>> { node to medianLatency(node) }
            }
            val results = futures.mapNotNull {
                try { it.get(4, TimeUnit.SECONDS) } catch (_: Exception) { null }
            }
            results.forEach { (node, ms) ->
                Log.i(TAG, "Benchmark ${node.name}: ${ms ?: "failed"} ms")
            }
            // Keep the current server if every node failed.
            val (node, latency) = results.filter { it.second != null }
                .minByOrNull { it.second!! } ?: return@execute
            targetName = node.name
            host = node.host
            hostPort = node.port
            val ms = latency!!.coerceAtLeast(1)
            getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                .putString(KEY_TARGET_NAME, node.name)
                .putString(KEY_HOST, node.host)
                .putLong(KEY_LAST_PING_MS, ms)
                .apply()
            appendLogLine("[${timestamp()}] ✔ LOCKED: ${node.name} (${ms} ms) · LOSS 0%")
            sendBroadcast(Intent(ACTION_ACTIVE_NODE).putExtra("node_name", node.name).putExtra("node_ms", ms))
        }
    }

    /** Median of 5 probes; null unless at least 3 of them get a reply. */
    private fun medianLatency(node: Node): Long? {
        val samples = (1..5).mapNotNull {
            if (node.port == 53) udpProbe(node.host) else probeTcp(node.host, node.port)
        }.sorted()
        return if (samples.size >= 3) samples[samples.size / 2] else null
    }

    private fun checkAlert(latency: Long?) {
        val limit = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).getInt(KEY_ALERT_MS, 0)
        val now = SystemClock.elapsedRealtime()
        if (limit <= 0 || latency == null || latency <= limit || now - lastAlertAt < 30_000) return
        lastAlertAt = now
        mainHandler.post {
            Toast.makeText(this, "High ping: $latency ms", Toast.LENGTH_SHORT).show()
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
        val network = getSystemService(ConnectivityManager::class.java)?.activeNetwork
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
                val ms = tcp ?: udpProbe(host) ?: if (targetName == "CUSTOM IP") probeTcp(host, 443) else null
                val elapsed = ms ?: (SystemClock.elapsedRealtime() - started)
                val reachable = ms != null
                if (reachable) sampleCount++ else { failedCount++; sampleCount++ }
                val loss = if (sampleCount == 0) 0f else failedCount * 100f / sampleCount
                val latency = ms?.coerceAtLeast(1)
                val pingText = latency?.toString()
                val jitter = if (latency != null && lastLatency != null)
                    kotlin.math.abs(latency - lastLatency!!).coerceAtMost(999L) else 0L
                lastLatency = latency
                if (latency != null) {
                    latencySum += latency
                    jitterSum += jitter
                    minLatency = minOf(minLatency, latency)
                    maxLatency = maxOf(maxLatency, latency)
                }
                val ok = sampleCount - failedCount
                val report = if (ok == 0) "No replies (loss 100%)" else
                    "Avg ${latencySum / ok} ms, min $minLatency, max $maxLatency\n" +
                    "Jitter ${jitterSum / ok} ms, loss ${"%.1f".format(Locale.US, loss)}%"
                checkAlert(latency)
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
                    "[$timestamp] $targetName: $latency ms"
                else
                    "[$timestamp] $targetName: no reply"
                prefs.edit()
                    .putString(KEY_PING, pingText)
                    .putString(KEY_JITTER, jitter.toString())
                    .putLong(KEY_LAST_PING_MS, latency ?: -1L)
                    .putFloat(KEY_LOSS, loss)
                    .putInt(KEY_PROBES_SENT, preferencesSent() + 1)
                    .putInt(KEY_PROBES_FAILED, failedCount)
                    .putString(KEY_LOG, logLine)
                    .putString(KEY_REPORT, report)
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
        startKeepAlive()
    }

    private fun preferencesSent(): Int =
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).getInt(KEY_PROBES_SENT, 0)

    /** Sends a small DNS query on a fixed interval without waiting for replies. */
    private fun startKeepAlive() {
        stopKeepAlive()
        val interval = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getLong(KEY_INTERVAL_MS, 200L).coerceIn(100L, 1000L)
        keepAlive = Executors.newSingleThreadScheduledExecutor().also { scheduler ->
            var socket: DatagramSocket? = null
            var socketKey: Pair<String, Network?>? = null
            var queryId = 0
            scheduler.scheduleWithFixedDelay({
                try {
                    val key = host to currentNetwork()
                    if (socket == null || socketKey != key) {
                        socket?.close()
                        socket = DatagramSocket().also {
                            key.second?.bindSocket(it)
                            it.connect(InetAddress.getByName(key.first), 53)
                        }
                        socketKey = key
                    }
                    queryId = (queryId + 1) and 0xffff
                    val query = DnsProbe.createQuery(queryId)
                    socket?.send(DatagramPacket(query, query.size))
                } catch (_: Exception) {
                    socket?.close()
                    socket = null
                }
            }, 0L, interval, TimeUnit.MILLISECONDS)
            // Runs after shutdown(), on the same thread, to close the socket.
            keepAliveCleanup = Runnable { socket?.close() }
        }
    }

    private fun stopKeepAlive() {
        keepAlive?.let { scheduler ->
            keepAliveCleanup?.let { scheduler.execute(it) }
            scheduler.shutdown()
        }
        keepAlive = null
        keepAliveCleanup = null
    }

    private fun currentNetwork(): Network? =
        getSystemService(ConnectivityManager::class.java)?.activeNetwork

    private fun udpProbe(address: String): Long? = try {
        DatagramSocket().use {
            it.soTimeout = 350
            currentNetwork()?.bindSocket(it)
            it.connect(InetAddress.getByName(address), 53)
            val queryId = (SystemClock.elapsedRealtime() and 0xffff).toInt()
            val query = DnsProbe.createQuery(queryId)
            val start = SystemClock.elapsedRealtime()
            it.send(DatagramPacket(query, query.size))
            val response = DatagramPacket(ByteArray(512), 512)
            it.receive(response)
            if (DnsProbe.isValidResponse(response, queryId)) SystemClock.elapsedRealtime() - start else null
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
            .setContentText(ping?.let { "$it ms · monitoring" } ?: "Finding fastest gaming node")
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
        stopKeepAlive()
        releaseSignalLocks()
        try { unregisterReceiver(deviceReceiver) } catch (_: IllegalArgumentException) {}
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
        const val KEY_INTERVAL_MS = "interval_ms"
        const val KEY_ALERT_MS = "alert_ms"
        const val KEY_STOP_LOW_BATTERY = "stop_low_battery"
        const val KEY_STOP_SCREEN_OFF = "stop_screen_off"
        const val KEY_REPORT = "session_report"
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
