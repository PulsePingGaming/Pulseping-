package lk.pulseping

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

class PingService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var workerThread: HandlerThread
    private lateinit var workerHandler: Handler
    private lateinit var notificationManager: NotificationManager
    private val recentLines = ArrayDeque<String>()
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var paused = false

    private var targetName = "Network node"
    private var host = "8.8.8.8"
    private var intervalMillis = 5000L
    private var sampleCount = 0
    private var failedCount = 0
    private var lastSuccessfulPing: Long? = null
    private var jitterTotal = 0L
    private var jitterSamples = 0
    private var jitterAverage: Long? = null
    private var lastPingText: String? = null
    private var initialized = false
    private val preferences by lazy {
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
    }

    override fun onCreate() {
        super.onCreate()
        try {
            notificationManager = checkNotNull(getSystemService(NotificationManager::class.java)) {
                "Notification service is unavailable"
            }
            workerThread = HandlerThread("PulsePingProbe").apply { start() }
            workerHandler = Handler(workerThread.looper)
            createNotificationChannel()
            initialized = true
        } catch (exception: RuntimeException) {
            Log.e(TAG, "Unable to initialize the monitor service", exception)
            if (::workerThread.isInitialized) workerThread.quitSafely()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!initialized) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP -> {
                preferences.edit()
                    .putBoolean(KEY_RUNNING, false)
                    .putBoolean(KEY_PAUSED, false)
                    .apply()
                PingTileService.requestRefresh(this)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                paused = true
                workerHandler.removeCallbacksAndMessages(null)
                releaseSignalLocks()
                preferences.edit().putBoolean(KEY_PAUSED, true).apply()
                updateNotification()
                PingTileService.requestRefresh(this)
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                paused = false
                preferences.edit().putBoolean(KEY_PAUSED, false).apply()
                acquireSignalLocks()
                updateNotification()
                PingTileService.requestRefresh(this)
                scheduleProbe(0L)
                return START_NOT_STICKY
            }
        }

        targetName = intent?.getStringExtra(EXTRA_TARGET_NAME) ?: targetName
        host = intent?.getStringExtra(EXTRA_HOST) ?: host
        intervalMillis = (intent?.getIntExtra(EXTRA_INTERVAL_SECONDS, 5) ?: 5).coerceIn(2, 10) * 1000L
        paused = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Notification permission is not granted; refusing to start the foreground monitor")
            stopSelf(startId)
            return START_NOT_STICKY
        }

        preferences.edit()
            .putBoolean(KEY_RUNNING, true)
            .putBoolean(KEY_PAUSED, false)
            .putString(KEY_TARGET_NAME, targetName)
            .putString(KEY_HOST, host)
            .putInt(KEY_INTERVAL_SECONDS, (intervalMillis / 1000L).toInt())
            .putString(KEY_PING, null)
            .putLong(KEY_LAST_PING_MS, -1L)
            .putString(KEY_JITTER, null)
            .putFloat(KEY_LOSS, 0f)
            .putString(KEY_LOG, "")
            .putString(KEY_HISTORY, "")
            .putInt(KEY_PROBES_SENT, 0)
            .putInt(KEY_PROBES_FAILED, 0)
            .apply()
        sampleCount = 0
        failedCount = 0
        lastSuccessfulPing = null
        jitterTotal = 0L
        jitterSamples = 0
        jitterAverage = null
        lastPingText = null
        recentLines.clear()

        try {
            startAsForeground()
            acquireSignalLocks()
            updateNotification()
            PingTileService.requestRefresh(this)
            scheduleProbe(0L)
        } catch (exception: SecurityException) {
            handleStartupFailure(startId, exception)
        } catch (exception: IllegalStateException) {
            handleStartupFailure(startId, exception)
        }
        return START_NOT_STICKY
    }

    private fun handleStartupFailure(startId: Int, exception: RuntimeException) {
        Log.e(TAG, "Unable to start the foreground monitor", exception)
        preferences.edit().putBoolean(KEY_RUNNING, false).putBoolean(KEY_PAUSED, false).apply()
        PingTileService.requestRefresh(this)
        stopSelf(startId)
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun scheduleProbe(delayMillis: Long) {
        workerHandler.removeCallbacksAndMessages(null)
        val task = object : Runnable {
            override fun run() {
                if (paused) return
                val stabilization = stabilizeNetwork()
                recordTransportStats(stabilization)
                val pingStartedAt = SystemClock.elapsedRealtime()
                val reachable = try {
                    InetAddress.getByName(host).isReachable(PROBE_TIMEOUT_MILLIS.toInt())
                } catch (_: IOException) {
                    false
                }
                val elapsed = SystemClock.elapsedRealtime() - pingStartedAt
                if (!paused) {
                    recordProbe(reachable, elapsed)
                    mainHandler.post { updateNotification() }
                    PingTileService.requestRefresh(this@PingService)
                    workerHandler.postDelayed(this, intervalMillis)
                }
            }
        }
        workerHandler.postDelayed(task, delayMillis)
    }

    private fun stabilizeNetwork(): ProbeStats {
        val connectivityManager = getSystemService(ConnectivityManager::class.java)
        val network = connectivityManager?.activeNetwork
            ?: return ProbeStats(attempts = 1, dropped = 1)
        var attempts = 0
        for (port in listOf(TCP_PORT_HTTPS, TCP_PORT_DNS)) {
            for (address in FALLBACK_ADDRESSES) {
                attempts++
                if (tcpProbe(network, address, port)) {
                    return ProbeStats(attempts, attempts - 1)
                }
            }
        }
        for (address in FALLBACK_ADDRESSES) {
            attempts++
            if (udpDnsProbe(network, address)) {
                return ProbeStats(attempts, attempts - 1)
            }
        }
        return ProbeStats(attempts, attempts)
    }

    private fun tcpProbe(network: Network, address: String, port: Int): Boolean {
        return try {
            network.socketFactory.createSocket().use { socket ->
                val destination = network.getAllByName(address).firstOrNull() ?: return false
                socket.connect(InetSocketAddress(destination, port), SOCKET_TIMEOUT_MILLIS)
                socket.isConnected
            }
        } catch (_: IOException) {
            false
        }
    }

    private fun udpDnsProbe(network: Network, address: String): Boolean {
        val queryId = SystemClock.elapsedRealtime().toInt() and 0xffff
        val query = createDnsQuery(queryId)
        return try {
            DatagramSocket().use { socket ->
                socket.soTimeout = SOCKET_TIMEOUT_MILLIS
                network.bindSocket(socket)
                socket.connect(InetAddress.getByName(address), UDP_DNS_PORT)
                socket.send(DatagramPacket(query, query.size))
                val response = ByteArray(512)
                val packet = DatagramPacket(response, response.size)
                socket.receive(packet)
                val responseId = ((packet.data[0].toInt() and 0xff) shl 8) or
                    (packet.data[1].toInt() and 0xff)
                packet.length >= DNS_HEADER_LENGTH && responseId == queryId
            }
        } catch (_: IOException) {
            false
        }
    }

    private fun createDnsQuery(queryId: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeShort(queryId)
            output.writeShort(0x0100)
            output.writeShort(1)
            output.writeShort(0)
            output.writeShort(0)
            output.writeShort(0)
            DNS_PROBE_HOST.split('.').forEach { label ->
                val encoded = label.toByteArray(Charsets.US_ASCII)
                output.writeByte(encoded.size)
                output.write(encoded)
            }
            output.writeByte(0)
            output.writeShort(1)
            output.writeShort(1)
        }
        return bytes.toByteArray()
    }

    private fun recordTransportStats(stats: ProbeStats) {
        preferences.edit()
            .putInt(
                KEY_PROBES_SENT,
                preferences.getInt(KEY_PROBES_SENT, 0) + stats.attempts
            )
            .putInt(
                KEY_PROBES_FAILED,
                preferences.getInt(KEY_PROBES_FAILED, 0) + stats.dropped
            )
            .apply()
    }

    private fun acquireSignalLocks() {
        try {
            val powerManager = getSystemService(PowerManager::class.java)
            if (cpuWakeLock == null && powerManager != null) {
                cpuWakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "$TAG:Monitor"
                ).apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to acquire the CPU wake lock", exception)
        }

        try {
            @Suppress("DEPRECATION")
            val manager = getSystemService(WifiManager::class.java)
            if (wifiLock == null && manager != null) {
                @Suppress("DEPRECATION")
                wifiLock = manager.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                    "$TAG:WifiMonitor"
                ).apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to acquire the Wi-Fi performance lock", exception)
        }
    }

    private fun releaseSignalLocks() {
        try {
            cpuWakeLock?.takeIf { it.isHeld }?.release()
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to release the CPU wake lock", exception)
        } finally {
            cpuWakeLock = null
        }
        try {
            wifiLock?.takeIf { it.isHeld }?.release()
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to release the Wi-Fi performance lock", exception)
        } finally {
            wifiLock = null
        }
    }

    private fun recordProbe(reachable: Boolean, elapsedMillis: Long) {
        sampleCount++
        val timestamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = if (reachable) {
            val ping = elapsedMillis.coerceAtLeast(1L)
            lastSuccessfulPing?.let {
                jitterTotal += kotlin.math.abs(ping - it)
                jitterSamples++
            }
            lastSuccessfulPing = ping
            jitterAverage = if (jitterSamples == 0) 0L else jitterTotal / jitterSamples
            lastPingText = ping.toString()
            "[$timestamp]  $host  ${ping} ms  OK"
        } else {
            failedCount++
            lastPingText = null
            "[$timestamp]  $host  TIMEOUT"
        }
        val history = preferences.getString(KEY_HISTORY, "")
            .orEmpty()
            .split(',')
            .filter { it.isNotBlank() }
            .toMutableList()
        history.add(if (reachable) lastPingText.orEmpty() else "-1")
        while (history.size > MAX_HISTORY_SAMPLES) history.removeAt(0)

        recentLines.addLast(line)
        while (recentLines.size > MAX_LOG_LINES) recentLines.removeFirst()

        val packetLoss = failedCount * 100f / sampleCount
        preferences.edit()
            .putString(KEY_PING, lastPingText)
            .putLong(KEY_LAST_PING_MS, lastPingText?.toLongOrNull() ?: -1L)
            .putString(KEY_JITTER, jitterAverage?.toString())
            .putFloat(KEY_LOSS, packetLoss)
            .putString(KEY_LOG, recentLines.joinToString("\n"))
            .putString(KEY_HISTORY, history.joinToString(","))
            .apply()
    }

    private fun updateNotification() {
        notificationManager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val isPaused = paused
        val ping = preferences.getString(KEY_PING, null)
        val loss = preferences.getFloat(KEY_LOSS, 0f)
        val hasProbe = !preferences.getString(KEY_LOG, "").isNullOrBlank()
        val highPing = ping?.toLongOrNull()?.let { it > HIGH_PING_MILLIS } ?: false
        val state = when {
            isPaused -> "Paused"
            !hasProbe -> "Waiting for first probe"
            ping == null -> "Host not responding"
            highPing -> "High response time · $ping ms"
            loss >= UNSTABLE_LOSS_PERCENT -> "Unstable · $ping ms · ${loss.toInt()}% session loss"
            else -> "Stable · $ping ms"
        }
        val toggleAction = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        val toggleLabel = if (isPaused) "RESUME" else "PAUSE"

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("PulsePing · $targetName")
            .setContentText(state)
            .setStyle(Notification.BigTextStyle().bigText("$state · $host"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(activityPendingIntent())
            .addAction(
                if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                toggleLabel,
                servicePendingIntent(toggleAction, if (isPaused) 2 else 1)
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "STOP",
                servicePendingIntent(ACTION_STOP, 3)
            )
            .build()
    }

    private fun activityPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PingService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Network monitor",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent ping and stability status"
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        paused = true
        if (::workerHandler.isInitialized) workerHandler.removeCallbacksAndMessages(null)
        if (::workerThread.isInitialized) workerThread.quitSafely()
        releaseSignalLocks()
        stopService(Intent(this, PingVpnService::class.java))
        preferences.edit()
            .putBoolean(KEY_RUNNING, false)
            .putBoolean(KEY_PAUSED, false)
            .apply()
        PingTileService.requestRefresh(this)
        if (::notificationManager.isInitialized) {
            try {
                notificationManager.cancel(NOTIFICATION_ID)
            } catch (exception: SecurityException) {
                Log.w(TAG, "Unable to dismiss the monitor notification", exception)
            }
        }
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground data-sync time limit reached; stopping the monitor")
        stopSelf(startId)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "PulsePingService"
        const val PREFERENCES_NAME = "pulseping_monitor"
        const val KEY_RUNNING = "isRunning"
        const val KEY_PAUSED = "paused"
        const val KEY_TARGET_NAME = "target_name"
        const val KEY_HOST = "host"
        const val KEY_INTERVAL_SECONDS = "interval_seconds"
        const val KEY_PING = "ping"
        const val KEY_LAST_PING_MS = "lastPingMs"
        const val KEY_JITTER = "jitter"
        const val KEY_LOSS = "loss"
        const val KEY_LOG = "log"
        const val KEY_HISTORY = "ping_history"
        const val KEY_PROBES_SENT = "packets_sent"
        const val KEY_PROBES_FAILED = "packets_dropped"

        const val EXTRA_TARGET_NAME = "target_name"
        const val EXTRA_HOST = "host"
        const val EXTRA_INTERVAL_SECONDS = "interval_seconds"

        const val ACTION_PAUSE = "lk.pulseping.action.PAUSE"
        const val ACTION_RESUME = "lk.pulseping.action.RESUME"
        const val ACTION_STOP = "lk.pulseping.action.STOP"

        private const val CHANNEL_ID = "pulseping_monitor"
        private const val NOTIFICATION_ID = 2417
        private const val PROBE_TIMEOUT_MILLIS = 1500L
        private const val MAX_LOG_LINES = 12
        private const val MAX_HISTORY_SAMPLES = 30
        private const val HIGH_PING_MILLIS = 180L
        private const val UNSTABLE_LOSS_PERCENT = 20f
        private const val TCP_PORT_HTTPS = 443
        private const val TCP_PORT_DNS = 53
        private const val UDP_DNS_PORT = 53
        private const val SOCKET_TIMEOUT_MILLIS = 500
        private const val DNS_HEADER_LENGTH = 12
        private const val DNS_PROBE_HOST = "one.one.one.one"
        private val FALLBACK_ADDRESSES = listOf("ff.garena.com", "1.1.1.1", "8.8.8.8")

        private data class ProbeStats(val attempts: Int, val dropped: Int)
    }
}
