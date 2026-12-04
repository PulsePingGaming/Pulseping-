package lk.pulseping

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.net.wifi.WifiManager
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class PingVpnService : VpnService() {
    private var vpnInterface: ParcelFileDescriptor? = null
    private var tunnelThread: Thread? = null
    private var probeExecutor: ScheduledExecutorService? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastForwardErrorAt = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopService()
            return START_NOT_STICKY
        }
        if (vpnInterface != null) return START_STICKY

        try {
            startAsForeground()
            acquireSignalLocks()
            vpnInterface = Builder()
                .setSession("PulsePing LK")
                .addAddress(TUN_ADDRESS, 32)
                .addDnsServer(LOCAL_DNS_ADDRESS)
                .addRoute(LOCAL_DNS_ADDRESS, 32)
                .setMtu(TUN_MTU)
                .establish()
                ?: throw IllegalStateException("Android did not establish the DNS tunnel")

            getSharedPreferences(PingService.PREFERENCES_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_VPN_RUNNING, true)
                .apply()
            PingTileService.requestRefresh(this)
            startTunnel(vpnInterface!!)
            startKeepAliveProbes()
        } catch (exception: IOException) {
            handleStartupFailure(startId, exception)
        } catch (exception: RuntimeException) {
            handleStartupFailure(startId, exception)
        }
        return START_STICKY
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, PingVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("PulsePing · DNS stabilizer")
            .setContentText("DNS-only tunnel active")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "STOP", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
                ?: throw IllegalStateException("Notification service is unavailable")
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "DNS stabilizer", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "DNS-only VPN status" }
            )
        }
    }

    private fun startTunnel(descriptor: ParcelFileDescriptor) {
        tunnelThread = Thread({ runTunnel(descriptor) }, "PulsePingDnsTunnel").apply {
            isDaemon = true
            start()
        }
    }

    private fun runTunnel(descriptor: ParcelFileDescriptor) {
        try {
            val input = FileInputStream(descriptor.fileDescriptor)
            val output = FileOutputStream(descriptor.fileDescriptor)
            val packetBuffer = ByteArray(TUN_MTU)
            while (!Thread.currentThread().isInterrupted && vpnInterface === descriptor) {
                try {
                    val packetLength = input.read(packetBuffer)
                    if (packetLength <= 0) continue
                    val response = forwardDnsPacket(packetBuffer, packetLength) ?: continue
                    output.write(response)
                } catch (exception: IOException) {
                    if (vpnInterface === descriptor) {
                        reportForwardError(exception)
                        stopSelf()
                    }
                    return
                } catch (exception: RuntimeException) {
                    reportForwardError(exception)
                }
            }
        } catch (exception: IOException) {
            if (vpnInterface === descriptor) {
                reportForwardError(exception)
                stopSelf()
            }
        }
    }

    private fun forwardDnsPacket(packet: ByteArray, packetLength: Int): ByteArray? {
        if (packetLength < IPV4_HEADER_LENGTH) return null
        val ipHeaderLength = (packet[0].toInt() and 0x0f) * 4
        val totalLength = unsignedShort(packet, 2)
        if ((packet[0].toInt() ushr 4 and 0x0f) != 4 ||
            ipHeaderLength < IPV4_HEADER_LENGTH ||
            totalLength > packetLength ||
            totalLength < ipHeaderLength + UDP_HEADER_LENGTH ||
            (packet[9].toInt() and 0xff) != IP_PROTOCOL_UDP
        ) {
            return null
        }

        val fragmentField = unsignedShort(packet, 6)
        if (fragmentField and IPV4_FRAGMENT_MASK != 0) return null

        val destination = ByteArray(4)
        System.arraycopy(packet, 16, destination, 0, destination.size)
        if (!destination.contentEquals(LOCAL_DNS_BYTES)) return null
        val udpOffset = ipHeaderLength
        val sourcePort = unsignedShort(packet, udpOffset)
        val destinationPort = unsignedShort(packet, udpOffset + 2)
        val udpLength = unsignedShort(packet, udpOffset + 4)
        if (destinationPort != DNS_PORT ||
            udpLength < UDP_HEADER_LENGTH ||
            udpOffset + udpLength > totalLength
        ) {
            return null
        }

        val dnsOffset = udpOffset + UDP_HEADER_LENGTH
        val dnsLength = udpLength - UDP_HEADER_LENGTH
        if (dnsLength < DNS_HEADER_LENGTH) return null
        val dnsQuery = packet.copyOfRange(dnsOffset, dnsOffset + dnsLength)
        val dnsResponse = exchangeDns(CLOUDFLARE_DNS, dnsQuery)
            ?: exchangeDns(GOOGLE_DNS, dnsQuery)
            ?: return null
        if (ipHeaderLength + UDP_HEADER_LENGTH + dnsResponse.size > TUN_MTU) return null
        return createIpv4UdpResponse(
            packet,
            ipHeaderLength,
            sourcePort,
            dnsResponse
        )
    }

    private fun exchangeDns(server: String, query: ByteArray): ByteArray? {
        return try {
            DatagramSocket().use { socket ->
                if (!protect(socket)) {
                    throw IOException("Unable to protect DNS socket from VPN routing")
                }
                socket.soTimeout = DNS_TIMEOUT_MILLIS
                val address = InetAddress.getByName(server)
                socket.connect(InetSocketAddress(address, DNS_PORT))
                socket.send(DatagramPacket(query, query.size))
                val responseBuffer = ByteArray(MAX_DNS_PACKET_LENGTH)
                val responsePacket = DatagramPacket(responseBuffer, responseBuffer.size)
                socket.receive(responsePacket)
                if (responsePacket.length < DNS_HEADER_LENGTH ||
                    responseBuffer[0] != query[0] ||
                    responseBuffer[1] != query[1] ||
                    (responseBuffer[2].toInt() and DNS_RESPONSE_FLAG) == 0
                ) {
                    null
                } else {
                    responseBuffer.copyOf(responsePacket.length)
                }
            }
        } catch (exception: SocketTimeoutException) {
            reportForwardError(exception)
            null
        } catch (exception: IOException) {
            reportForwardError(exception)
            null
        }
    }

    private fun createIpv4UdpResponse(
        request: ByteArray,
        ipHeaderLength: Int,
        clientPort: Int,
        dnsResponse: ByteArray
    ): ByteArray {
        val responseLength = ipHeaderLength + UDP_HEADER_LENGTH + dnsResponse.size
        val response = ByteArray(responseLength)
        System.arraycopy(request, 0, response, 0, ipHeaderLength)
        System.arraycopy(request, 16, response, 12, 4)
        System.arraycopy(request, 12, response, 16, 4)
        writeShort(response, 2, responseLength)
        response[6] = 0
        response[7] = 0
        response[10] = 0
        response[11] = 0
        writeShort(response, 10, checksum(response, 0, ipHeaderLength))

        val udpOffset = ipHeaderLength
        writeShort(response, udpOffset, DNS_PORT)
        writeShort(response, udpOffset + 2, clientPort)
        writeShort(response, udpOffset + 4, UDP_HEADER_LENGTH + dnsResponse.size)
        writeShort(response, udpOffset + 6, 0)
        System.arraycopy(dnsResponse, 0, response, udpOffset + UDP_HEADER_LENGTH, dnsResponse.size)
        return response
    }

    private fun startKeepAliveProbes() {
        probeExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "PulsePingDnsKeepAlive").apply { isDaemon = true }
        }.also { executor ->
            executor.scheduleWithFixedDelay(
                {
                    probeDnsServer(CLOUDFLARE_DNS)
                    probeDnsServer(GOOGLE_DNS)
                },
                0L,
                KEEP_ALIVE_INTERVAL_SECONDS,
                TimeUnit.SECONDS
            )
        }
    }

    private fun probeDnsServer(server: String) {
        val queryId = (System.nanoTime() and 0xffff).toInt()
        val query = createDnsQuery(queryId)
        if (exchangeDns(server, query) == null) {
            reportForwardError(IOException("DNS keep-alive probe failed for $server"))
        }
    }

    private fun createDnsQuery(queryId: Int): ByteArray {
        val name = "one.one.one.one".split('.')
        val buffer = ByteBuffer.allocate(DNS_HEADER_LENGTH + name.sumOf { it.length + 1 } + 5)
        buffer.putShort(queryId.toShort())
        buffer.putShort(0x0100.toShort())
        buffer.putShort(1.toShort())
        buffer.putShort(0.toShort())
        buffer.putShort(0.toShort())
        buffer.putShort(0.toShort())
        name.forEach { label ->
            val bytes = label.toByteArray(Charsets.US_ASCII)
            buffer.put(bytes.size.toByte())
            buffer.put(bytes)
        }
        buffer.put(0.toByte())
        buffer.putShort(1.toShort())
        buffer.putShort(1.toShort())
        return buffer.array()
    }

    private fun reportForwardError(exception: Exception) {
        val now = System.currentTimeMillis()
        if (now - lastForwardErrorAt >= ERROR_LOG_INTERVAL_MILLIS) {
            lastForwardErrorAt = now
            Log.w(TAG, "DNS tunnel forwarding/probe failed", exception)
        }
    }

    private fun acquireSignalLocks() {
        try {
            val manager = getSystemService(PowerManager::class.java)
            if (cpuWakeLock == null && manager != null) {
                cpuWakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:Vpn").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to acquire the VPN CPU wake lock", exception)
        }

        try {
            @Suppress("DEPRECATION")
            val manager = getSystemService(WifiManager::class.java)
            if (wifiLock == null && manager != null) {
                @Suppress("DEPRECATION")
                wifiLock = manager.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                    "$TAG:VpnWifi"
                ).apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to acquire the VPN Wi-Fi performance lock", exception)
        }
    }

    private fun releaseSignalLocks() {
        try {
            cpuWakeLock?.takeIf { it.isHeld }?.release()
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to release the VPN CPU wake lock", exception)
        } finally {
            cpuWakeLock = null
        }
        try {
            wifiLock?.takeIf { it.isHeld }?.release()
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to release the VPN Wi-Fi performance lock", exception)
        } finally {
            wifiLock = null
        }
    }

    private fun handleStartupFailure(startId: Int, exception: Exception) {
        Log.e(TAG, "Unable to start the DNS VPN service", exception)
        getSharedPreferences(PingService.PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VPN_RUNNING, false)
            .apply()
        stopSelf(startId)
    }

    private fun stopService() {
        try {
            startService(Intent(this, PingService::class.java).setAction(PingService.ACTION_STOP))
        } catch (exception: RuntimeException) {
            Log.w(TAG, "Unable to stop the ping monitor with the VPN service", exception)
        }
        stopSelf()
    }

    override fun onRevoke() {
        stopService()
        super.onRevoke()
    }

    override fun onDestroy() {
        vpnInterface?.let { descriptor ->
            vpnInterface = null
            try {
                descriptor.close()
            } catch (exception: IOException) {
                Log.w(TAG, "Unable to close the DNS tunnel", exception)
            }
        }
        tunnelThread?.interrupt()
        probeExecutor?.shutdownNow()
        releaseSignalLocks()
        getSharedPreferences(PingService.PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VPN_RUNNING, false)
            .apply()
        PingTileService.requestRefresh(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
        super.onDestroy()
    }

    private fun unsignedShort(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)

    private fun writeShort(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 8).toByte()
        bytes[offset + 1] = value.toByte()
    }

    private fun checksum(bytes: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var index = offset
        val end = offset + length
        while (index + 1 < end) {
            sum += unsignedShort(bytes, index)
            index += 2
        }
        if (index < end) sum += (bytes[index].toInt() and 0xff) shl 8
        while (sum ushr 16 != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    override fun onBind(intent: Intent?) = super.onBind(intent)

    companion object {
        private const val TAG = "PulsePingVpn"
        private const val CHANNEL_ID = "pulseping_dns_vpn"
        private const val NOTIFICATION_ID = 2418
        private const val TUN_ADDRESS = "10.0.0.2"
        private const val CLOUDFLARE_DNS = "1.1.1.1"
        private const val GOOGLE_DNS = "8.8.8.8"
        private const val TUN_MTU = 1500
        private const val DNS_PORT = 53
        private const val IP_PROTOCOL_UDP = 17
        private const val IPV4_HEADER_LENGTH = 20
        private const val UDP_HEADER_LENGTH = 8
        private const val DNS_HEADER_LENGTH = 12
        private const val MAX_DNS_PACKET_LENGTH = 65535
        private const val DNS_TIMEOUT_MILLIS = 1200
        private const val KEEP_ALIVE_INTERVAL_SECONDS = 30L
        private const val ERROR_LOG_INTERVAL_MILLIS = 10_000L
        private const val DNS_RESPONSE_FLAG = 0x80
        private const val IPV4_FRAGMENT_MASK = 0x3fff
        const val ACTION_STOP = "lk.pulseping.action.STOP_VPN"
        const val KEY_VPN_RUNNING = "vpn_running"
        private const val LOCAL_DNS_ADDRESS = "10.0.0.1"
        private val LOCAL_DNS_BYTES = byteArrayOf(10, 0, 0, 1)
    }
}
