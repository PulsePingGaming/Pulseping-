package lk.pulseping

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.pm.ServiceInfo
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs

class FloatingPingService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var pill: FrameLayout
    private lateinit var pillText: TextView
    private lateinit var dismissBadge: FrameLayout
    private lateinit var pillParams: WindowManager.LayoutParams
    private lateinit var dismissParams: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f

    private val updateTask = object : Runnable {
        override fun run() {
            updatePing()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotification()
        createPill()
        createDismissBadge()
        handler.post(updateTask)
    }

    private fun createNotification() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = getSystemService(NotificationManager::class.java)
                manager.createNotificationChannel(
                    NotificationChannel("pulseping_overlay", "Floating ping", NotificationManager.IMPORTANCE_LOW)
                )
            }
            val intent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, "pulseping_overlay")
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("PulsePing Floating Overlay")
                .setContentIntent(intent)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    2618,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(2618, notification)
            }
        } catch (e: Throwable) {
            android.util.Log.w("PulsePingFloating", "Unable to start foreground overlay", e)
        }
    }

    private fun createPill() {
        val dot = View(this).apply {
            val size = (6 * resources.displayMetrics.density).toInt()
            layoutParams = FrameLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_VERTICAL }
            setBackgroundResource(android.R.drawable.presence_online)
        }
        pillText = TextView(this).apply {
            text = "-- ms"
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.rgb(0, 230, 118))
            setPadding((8 * resources.displayMetrics.density).toInt(), 0, 0, 0)
        }
        pill = FrameLayout(this).apply {
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setBackgroundDrawable(GradientDrawable().apply {
                setColor(Color.parseColor("#E60D090C"))
                setStroke(dp(1), Color.parseColor("#FF1744"))
                cornerRadius = dp(20).toFloat()
            })
            addView(dot)
            addView(pillText, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10); gravity = Gravity.CENTER_VERTICAL })
        }
        pillParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(20)
            y = dp(160)
        }
        pill.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragOffsetX = event.rawX - pillParams.x
                    dragOffsetY = event.rawY - pillParams.y
                    dismissBadge.visibility = View.VISIBLE
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    pillParams.x = (event.rawX - dragOffsetX).toInt()
                    pillParams.y = (event.rawY - dragOffsetY).toInt()
                    windowManager.updateViewLayout(pill, pillParams)
                    updateDismissTarget(event.rawX, event.rawY)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val metrics = resources.displayMetrics
                    val isZone = event.rawY > metrics.heightPixels - dp(220) &&
                        abs(event.rawX - metrics.widthPixels / 2f) < dp(180).toFloat()
                    if (isZone) stopSelf() else dismissBadge.visibility = View.GONE
                    true
                }
                else -> false
            }
        }
        windowManager.addView(pill, pillParams)
    }

    private fun createDismissBadge() {
        val label = TextView(this).apply {
            text = "✕"
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        dismissBadge = FrameLayout(this).apply {
            addView(label)
            setBackgroundDrawable(GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CC1F070C"))
                setStroke(dp(2), Color.parseColor("#FF1744"))
            })
            visibility = View.GONE
        }
        dismissParams = WindowManager.LayoutParams(
            dp(56), dp(56),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(24)
        }
        windowManager.addView(dismissBadge, dismissParams)
    }

    private fun updateDismissTarget(rawX: Float, rawY: Float) {
        val metrics = resources.displayMetrics
        val inside = rawY > metrics.heightPixels - dp(220) &&
            abs(rawX - metrics.widthPixels / 2f) < dp(180).toFloat()
        dismissBadge.animate().scaleX(if (inside) 1.2f else 1f).scaleY(if (inside) 1.2f else 1f)
            .setDuration(100).start()
    }

    private fun updatePing() {
        val prefs = getSharedPreferences(PingService.PREFERENCES_NAME, MODE_PRIVATE)
        var ms = prefs.getLong(PingService.KEY_LAST_PING_MS, -1L)
        if (!prefs.getBoolean(PingService.KEY_RUNNING, false) || ms < 0) ms = fastProbe()
        pillText.text = if (ms in 0..9999) "$ms ms" else "-- ms"
        pillText.setTextColor(Color.rgb(
            if (ms < 70) 0 else if (ms <= 130) 255 else 255,
            if (ms < 70) 230 else if (ms <= 130) 180 else 23,
            if (ms < 70) 118 else if (ms <= 130) 0 else 68
        ))
    }

    private fun fastProbe(): Long = try {
        val network = getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork
        val socket = network?.socketFactory?.createSocket() ?: Socket()
        socket.use {
            val start = android.os.SystemClock.elapsedRealtime()
            it.connect(InetSocketAddress(InetAddress.getByName("8.8.8.8"), 53), 350)
            if (it.isConnected) android.os.SystemClock.elapsedRealtime() - start else -1L
        }
    } catch (_: Exception) { -1L }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        getSharedPreferences(PingService.PREFERENCES_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean("floatingPingRunning", false)
            .apply()
        try { windowManager.removeView(pill) } catch (_: Exception) {}
        try { windowManager.removeView(dismissBadge) } catch (_: Exception) {}
        sendBroadcast(Intent(ACTION_FLOATING_STOPPED))
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_FLOATING) stopSelf()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_FLOATING_STOPPED = "lk.pulseping.FLOATING_STOPPED"
        const val ACTION_STOP_FLOATING = "lk.pulseping.action.STOP_FLOATING"
    }
}
