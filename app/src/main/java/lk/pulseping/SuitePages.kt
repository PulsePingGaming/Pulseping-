package lk.pulseping

import android.animation.ValueAnimator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.os.StatFs
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebView
import android.view.Window
import android.view.WindowManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.animation.LinearInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.roundToInt

class SuitePages(
    private val context: Context,
    private val window: Window,
    private val openNetworkLockSettings: () -> Unit,
    sensiPage: ScrollView,
    private val requestSensiUnlock: () -> Unit
) {
    val boostPage: ScrollView = page()
    val sensiPage: ScrollView = sensiPage
    val toolsPage: ScrollView = page()
    private val resultValues = linkedMapOf<String, Int>()
    private val metricAnimators = mutableMapOf<String, ValueAnimator>()
    private val barAnimators = mutableMapOf<ProgressBar, ValueAnimator>()
    private val nativeAdWebViews = linkedMapOf<ScrollView, WebView>()
    private val loadedNativeAds = mutableSetOf<WebView>()
    private lateinit var gameModeButtons: List<TextView>
    private lateinit var brandSpinner: Spinner
    private lateinit var ramSpinner: Spinner
    private lateinit var refreshSpinner: Spinner
    private lateinit var playstyleSpinner: Spinner
    private lateinit var tierButtons: List<TextView>
    private lateinit var detectedBadge: TextView
    private lateinit var resetDeviceButton: Button
    private lateinit var tierPreview: TextView
    private lateinit var sensiUnlockedContainer: LinearLayout
    private lateinit var sensiUnlockButton: Button
    private lateinit var sensiUnlockContainer: FrameLayout
    private lateinit var vipButtonFrame: FrameLayout
    private lateinit var vipGlowHalo: View
    private lateinit var shimmerView: View
    private var vipHaloAnimator: ObjectAnimator? = null
    private var vipShimmerAnimator: ObjectAnimator? = null
    private var vipPulseAnimator: ObjectAnimator? = null
    private var sensiUnlocked = false
    private lateinit var diagnosticsNetwork: TextView
    private lateinit var diagnosticsModel: TextView
    private lateinit var diagnosticsOs: TextView
    private lateinit var diagnosticsPackets: TextView
    private lateinit var ramUsageValue: TextView
    private lateinit var ramUsageGauge: BoostGaugeView
    private lateinit var cacheFreedBadge: TextView
    private lateinit var thermalValue: TextView
    private lateinit var thermalBadge: TextView
    private lateinit var storageValue: TextView
    private lateinit var storageProgress: ProgressBar
    private lateinit var displayRefreshValue: TextView
    private lateinit var displayResolutionValue: TextView
    private lateinit var batteryPercentageValue: TextView
    private lateinit var batteryVoltageValue: TextView
    private lateinit var gamingDndSwitch: Switch
    private lateinit var maxBrightnessSwitch: Switch
    private lateinit var keepAwakeSwitch: Switch
    private lateinit var dnsScanButton: Button
    private lateinit var dnsScanResult: TextView
    private val detectedDevice by lazy { DeviceDetector.detect(context) }
    private val uiHandler = Handler(Looper.getMainLooper())
    private val dnsScanExecutor = Executors.newFixedThreadPool(DNS_SCAN_TARGETS.size)
    private var selectedTier = TIER_NORMAL
    private var selectedGameMode = FREE_FIRE_MODE
    private var lastDpi: Int? = null
    private var lastFireSize: Int? = null
    private var brightnessEnabled = false
    private var previousBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    private var memoryBoostAnimating = false
    private var keepScreenAwake = false

    init {
        buildBoostPage()
        buildSensiPage()
        buildToolsPage()
    }

    fun destroy() {
        dnsScanExecutor.shutdownNow()
        metricAnimators.values.forEach(ValueAnimator::cancel)
        barAnimators.values.forEach(ValueAnimator::cancel)
        stopVipButtonAnimations()
        nativeAdWebViews.values.forEach { webView ->
            webView.stopLoading()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        nativeAdWebViews.clear()
        loadedNativeAds.clear()
        if (keepScreenAwake) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun setActivePage(page: ScrollView?) {
        nativeAdWebViews.forEach { (adPage, webView) ->
            if (adPage === page) {
                if (loadedNativeAds.add(webView)) {
                    webView.loadDataWithBaseURL(
                        NATIVE_AD_BASE_URL,
                        NATIVE_AD_HTML,
                        "text/html",
                        "UTF-8",
                        null
                    )
                }
                webView.onResume()
            } else {
                webView.onPause()
            }
        }
    }

    fun pauseNativeAds() {
        nativeAdWebViews.values.forEach(WebView::onPause)
    }

    private fun addNativeSponsoredCard(root: LinearLayout, page: ScrollView) {
        val adCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(0xFF110B0E.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFF2A151B.toInt())
            }
        }
        adCard.addView(
            text("SPONSORED", 9, R.color.text_secondary, true),
            matchWrap(dp(18))
        )
        val webView = WebView(context).apply {
            setBackgroundColor(0xFF110B0E.toInt())
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            minimumHeight = dp(130)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        }
        adCard.addView(webView, matchWrap())
        root.addView(adCard, matchWrap().apply { bottomMargin = dp(12) })
        nativeAdWebViews[page] = webView
    }

    fun refreshBoostMetrics() {
        if (!::ramUsageGauge.isInitialized) return
        val memoryInfo = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memoryInfo)
        if (memoryInfo.totalMem > 0L) {
            val usedBytes = (memoryInfo.totalMem - memoryInfo.availMem).coerceAtLeast(0L)
            val usedPercent = (usedBytes * 100L / memoryInfo.totalMem).toInt().coerceIn(0, 100)
            ramUsageValue.text = "${usedBytes.toGigabytes()} / ${memoryInfo.totalMem.toGigabytes()} GB USED"
            if (!memoryBoostAnimating) ramUsageGauge.progress = usedPercent
        } else {
            ramUsageValue.text = "RAM TELEMETRY UNAVAILABLE"
            if (!memoryBoostAnimating) ramUsageGauge.progress = 0
        }

        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temperature = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        if (temperature == Int.MIN_VALUE) {
            thermalValue.text = "--.- °C"
            thermalBadge.text = "UNAVAILABLE"
            thermalBadge.setTextColor(color(R.color.text_secondary))
        } else {
            val celsius = temperature / 10f
            thermalValue.text = "%.1f °C".format(java.util.Locale.US, celsius)
            val status = when {
                celsius < 39f -> "OPTIMAL" to 0xFF00C781.toInt()
                celsius <= 42f -> "WARM" to 0xFFFFB020.toInt()
                else -> "HOT" to color(R.color.crimson)
            }
            thermalBadge.text = status.first
            thermalBadge.setTextColor(status.second)
        }
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        batteryPercentageValue.text = if (level >= 0 && scale > 0) {
            "${(level * 100 / scale).coerceIn(0, 100)}%"
        } else {
            "--%"
        }
        val voltage = battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        batteryVoltageValue.text = if (voltage > 0) "$voltage mV" else "-- mV"

        val statFs = StatFs(Environment.getDataDirectory().path)
        val totalStorage = statFs.totalBytes.coerceAtLeast(0L)
        val freeStorage = statFs.availableBytes.coerceIn(0L, totalStorage)
        storageValue.text = "${freeStorage.toGigabytes()} GB FREE  /  ${totalStorage.toGigabytes()} GB"
        val usedPercent = if (totalStorage > 0L) {
            ((totalStorage - freeStorage) * 100L / totalStorage).toInt()
        } else 0
        storageProgress.progress = usedPercent

        @Suppress("DEPRECATION")
        val display = context.getSystemService(WindowManager::class.java)?.defaultDisplay
        val refreshRate = display?.refreshRate ?: 60f
        displayRefreshValue.text = when {
            refreshRate >= 110f -> "120 Hz"
            refreshRate >= 85f -> "90 Hz"
            else -> "60 Hz"
        }
        @Suppress("DEPRECATION")
        val mode = display?.mode
        displayResolutionValue.text = mode?.let { "${it.physicalWidth} × ${it.physicalHeight}" } ?: "Resolution unavailable"
        updateGamingToggleStates()
    }

    fun updateSensiUnlockState(unlockedUntil: Long) {
        val remainingMillis = unlockedUntil - System.currentTimeMillis()
        if (remainingMillis <= 0L) {
            sensiUnlocked = false
            sensiUnlockButton.isEnabled = true
            sensiUnlockButton.text = SENSI_UNLOCK_BUTTON_LABEL
            sensiUnlockedContainer.visibility = View.GONE
            sensiUnlockedContainer.alpha = 1f
            sensiUnlockedContainer.translationY = 0f
            applyVipButtonStyle(active = false)
            startVipButtonAnimations()
            return
        }

        sensiUnlocked = true
        sensiUnlockButton.isEnabled = false
        stopVipButtonAnimations()
        val remainingMinutes = (remainingMillis + 59_999L) / 60_000L
        sensiUnlockButton.text = "✅ VIP VAULT ACTIVE (${remainingMinutes}M LEFT)"
        applyVipButtonStyle(active = true)
        sensiUnlockedContainer.visibility = View.VISIBLE
        sensiUnlockedContainer.alpha = 1f
        sensiUnlockedContainer.translationY = 0f
    }

    private fun startVipButtonAnimations() {
        if (!::sensiUnlockButton.isInitialized || !sensiUnlockButton.isEnabled) return

        if (vipHaloAnimator == null) {
            vipHaloAnimator = ObjectAnimator.ofFloat(vipGlowHalo, "alpha", 0.25f, 1f).apply {
                duration = 550L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        }

        if (vipShimmerAnimator == null) {
            shimmerView.post {
                if (!sensiUnlockButton.isEnabled || vipShimmerAnimator != null) return@post
                vipShimmerAnimator = ObjectAnimator.ofFloat(
                    shimmerView,
                    "translationX",
                    -400f,
                    900f
                ).apply {
                    duration = 1_100L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    start()
                }
            }
        }

        if (vipPulseAnimator == null) {
            vipPulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
                vipButtonFrame,
                PropertyValuesHolder.ofFloat("scaleX", 1f, 1.045f, 1f),
                PropertyValuesHolder.ofFloat("scaleY", 1f, 1.045f, 1f)
            ).apply {
                duration = 700L
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        }
    }

    private fun stopVipButtonAnimations() {
        vipHaloAnimator?.cancel()
        vipHaloAnimator = null
        vipShimmerAnimator?.cancel()
        vipShimmerAnimator = null
        vipPulseAnimator?.cancel()
        vipPulseAnimator = null
        if (::vipGlowHalo.isInitialized) vipGlowHalo.alpha = 0.25f
        if (::shimmerView.isInitialized) shimmerView.translationX = 0f
        if (::vipButtonFrame.isInitialized) {
            vipButtonFrame.scaleX = 1f
            vipButtonFrame.scaleY = 1f
        }
    }

    private fun applyVipButtonStyle(active: Boolean) {
        val gradientColors = if (active) {
            intArrayOf(0xFF00C781.toInt(), 0xFFFF1744.toInt())
        } else {
            intArrayOf(0xFFFF1744.toInt(), 0xFFFF9100.toInt(), 0xFFFFD600.toInt())
        }
        val strokeColor = if (active) 0xFFB9F6CA.toInt() else 0xFFFFF59D.toInt()
        sensiUnlockContainer.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            gradientColors
        ).apply {
            cornerRadius = dp(16).toFloat()
            setStroke(dp(2.5f), strokeColor)
        }
        vipGlowHalo.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            if (active) {
                intArrayOf(0x6600C781.toInt(), 0x80FF1744.toInt())
            } else {
                intArrayOf(0x66FFD600, 0x80FF1744.toInt())
            }
        ).apply { cornerRadius = dp(20).toFloat() }
        vipGlowHalo.alpha = if (active) 0.35f else 0.25f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            sensiUnlockContainer.outlineSpotShadowColor =
                if (active) 0xFF00C781.toInt() else 0xFFFFD600.toInt()
        }
    }

    private fun buildBoostPage() {
        val root = content(boostPage)
        root.setPadding(dp(18), dp(18), dp(18), dp(88))
        addHeader(root, "ROG PERFORMANCE COCKPIT", "REDMAGIC-INSPIRED LIVE GAMING TELEMETRY.")
        addNativeSponsoredCard(root, boostPage)

        addSectionTitle(root, "MEMORY SYSTEM  ·  LIVE")
        val ramCard = card(root)
        ramUsageGauge = BoostGaugeView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(160), dp(160)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        ramCard.addView(ramUsageGauge)
        ramUsageValue = text("RAM TELEMETRY  ·  CHECKING", 11, R.color.text_secondary, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        }
        ramCard.addView(ramUsageValue, matchWrap(dp(28)))
        val ramBoostButton = text("⚡  BOOST RAM & CACHE", 13, R.color.text_primary, true).apply {
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            elevation = dp(6).toFloat()
            background = background(R.color.crimson, R.color.crimson, 24)
        }
        ramCard.addView(ramBoostButton, matchWrap(dp(50)))
        cacheFreedBadge = text("⚡ Freed Background Cache", 11, R.color.neon_green, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = background(R.color.surface_alt, R.color.neon_green, 18)
            visibility = View.GONE
        }
        ramCard.addView(cacheFreedBadge, matchWrap(dp(38)))
        ramBoostButton.setOnClickListener {
            ramBoostButton.isEnabled = false
            cacheFreedBadge.visibility = View.GONE
            memoryBoostAnimating = true
            val current = ramUsageGauge.progress
            ValueAnimator.ofInt(current, 0).apply {
                duration = 500L
                addUpdateListener { ramUsageGauge.progress = it.animatedValue as Int }
                doOnEnd {
                    val failedDeletes = try {
                        context.cacheDir.listFiles()
                            .orEmpty()
                            .count { !it.deleteRecursively() }
                    } catch (exception: SecurityException) {
                        Log.e(TAG, "Unable to clear PulsePing temporary cache", exception)
                        1
                    }
                    val memoryInfo = ActivityManager.MemoryInfo()
                    context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memoryInfo)
                    val measuredUsage = if (memoryInfo.totalMem > 0L) {
                        ((memoryInfo.totalMem - memoryInfo.availMem).coerceAtLeast(0L) * 100L /
                            memoryInfo.totalMem).toInt().coerceIn(0, 100)
                    } else 0
                    ValueAnimator.ofInt(0, measuredUsage).apply {
                        duration = 650L
                        addUpdateListener { ramUsageGauge.progress = it.animatedValue as Int }
                        doOnEnd {
                            memoryBoostAnimating = false
                            ramBoostButton.isEnabled = true
                            refreshBoostMetrics()
                            if (failedDeletes == 0) {
                                cacheFreedBadge.visibility = View.VISIBLE
                                toast("PulsePing cache cleared. Android manages other apps' memory.")
                            } else {
                                toast("Some PulsePing cache files could not be cleared.")
                            }
                        }
                        start()
                    }
                }
                start()
            }
        }

        addSectionTitle(root, "LIVE HARDWARE TELEMETRY")
        val telemetryRowOne = telemetryRow(root)
        val thermalCard = telemetryCard(telemetryRowOne, "♨", "THERMAL GUARD")
        val thermalLine = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        thermalValue = text("--.- °C", 20, R.color.text_primary, true)
        thermalLine.addView(thermalValue, LinearLayout.LayoutParams(0, dp(32), 1f))
        thermalBadge = text("CHECKING", 9, R.color.neon_green, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = background(R.color.surface_alt, R.color.border, 10)
        }
        thermalLine.addView(thermalBadge)
        thermalCard.addView(thermalLine, matchWrap(dp(38)))
        thermalCard.addView(text("BATTERY TEMPERATURE", 9, R.color.text_secondary, true), matchWrap(dp(20)))

        val storageCard = telemetryCard(telemetryRowOne, "▤", "STORAGE SPACE")
        storageValue = text("CHECKING STORAGE", 11, R.color.text_primary, true)
        storageCard.addView(storageValue, matchWrap(dp(36)))
        storageProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(color(R.color.crimson))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(color(R.color.border))
        }
        storageCard.addView(storageProgress, matchWrap(dp(6)))

        val telemetryRowTwo = telemetryRow(root)
        val displayCard = telemetryCard(telemetryRowTwo, "▣", "DISPLAY ENGINE")
        displayRefreshValue = text("60 Hz", 20, R.color.text_primary, true)
        displayCard.addView(displayRefreshValue, matchWrap(dp(30)))
        displayResolutionValue = text("CHECKING RESOLUTION", 10, R.color.text_secondary, true)
        displayCard.addView(displayResolutionValue, matchWrap(dp(24)))

        val batteryCard = telemetryCard(telemetryRowTwo, "ϟ", "BATTERY POWER")
        batteryPercentageValue = text("--%", 20, R.color.text_primary, true)
        batteryCard.addView(batteryPercentageValue, matchWrap(dp(30)))
        batteryVoltageValue = text("-- mV", 10, R.color.text_secondary, true)
        batteryCard.addView(batteryVoltageValue, matchWrap(dp(24)))

        addSectionTitle(root, "GAMING QUICK TOGGLES")
        gamingDndSwitch = addToggleCard(
            root,
            "◉",
            "GAMING DND MODE",
            "Silence incoming calls & pop-up alerts"
        ) { enabled -> setGamingDnd(enabled) }
        maxBrightnessSwitch = addToggleCard(
            root,
            "☼",
            "MAX BRIGHTNESS (100%)",
            "Lock peak screen visibility for matches"
        ) { enabled -> setMaxBrightness(enabled) }
        keepAwakeSwitch = addToggleCard(
            root,
            "◷",
            "KEEP SCREEN AWAKE",
            "Prevent screen dimming while in lobby"
        ) { enabled ->
            keepScreenAwake = enabled
            if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            true
        }

        addSectionTitle(root, "NETWORK MODE")
        val networkCard = card(root)
        networkCard.addView(
            text("Opens Android's radio settings where supported. Carrier and device policies control available modes.", 11, R.color.text_secondary),
            matchWrap(dp(54))
        )
        networkCard.addView(button("4G LTE ONLY  ·  NETWORK LOCK").apply {
            setOnClickListener { openNetworkLockSettings() }
        }, matchWrap(dp(48)))
        refreshBoostMetrics()
    }

    private fun setGamingDnd(enabled: Boolean): Boolean {
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        if (notificationManager == null) {
            toast("Notification controls are unavailable on this device.")
            return false
        }
        if (enabled && !notificationManager.isNotificationPolicyAccessGranted) {
            toast("Allow PulsePing notification access to enable Gaming DND.")
            try {
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (exception: RuntimeException) {
                Log.e(TAG, "Unable to open notification policy settings", exception)
                toast("Unable to open notification policy settings.")
            }
            return false
        }

        try {
            val filter = if (enabled) NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else NotificationManager.INTERRUPTION_FILTER_ALL
            notificationManager.setInterruptionFilter(filter)
            return true
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to change Gaming DND mode", exception)
            toast("Android denied the Gaming DND change.")
            return false
        }
    }

    private fun setMaxBrightness(enabled: Boolean): Boolean {
        val attributes = window.attributes
        if (!enabled) {
            attributes.screenBrightness = previousBrightness
            brightnessEnabled = false
        } else {
            previousBrightness = attributes.screenBrightness
            attributes.screenBrightness = 1f
            brightnessEnabled = true
        }
        window.attributes = attributes
        return true
    }

    private fun updateGamingToggleStates() {
        if (!::gamingDndSwitch.isInitialized) return
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val dndOn = notificationManager?.isNotificationPolicyAccessGranted == true &&
            notificationManager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY
        gamingDndSwitch.setOnCheckedChangeListener(null)
        gamingDndSwitch.isChecked = dndOn
        attachGamingDndListener()
        maxBrightnessSwitch.setOnCheckedChangeListener(null)
        maxBrightnessSwitch.isChecked = brightnessEnabled
        keepAwakeSwitch.setOnCheckedChangeListener(null)
        keepAwakeSwitch.isChecked = keepScreenAwake
        maxBrightnessSwitch.setOnCheckedChangeListener { _, checked -> setMaxBrightness(checked) }
        keepAwakeSwitch.setOnCheckedChangeListener { _, checked ->
            keepScreenAwake = checked
            if (checked) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun attachGamingDndListener() {
        gamingDndSwitch.setOnCheckedChangeListener(object : CompoundButton.OnCheckedChangeListener {
            override fun onCheckedChanged(button: CompoundButton, checked: Boolean) {
                if (!setGamingDnd(checked)) {
                    button.setOnCheckedChangeListener(null)
                    button.isChecked = false
                    button.setOnCheckedChangeListener(this)
                }
            }
        })
    }

    private fun Long.toGigabytes(): String =
        "%.1f".format(java.util.Locale.US, this / 1024.0 / 1024.0 / 1024.0)

    private fun runDnsSpeedScan() {
        val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
        val network = connectivityManager?.activeNetwork
        if (network == null) {
            dnsScanResult.text = "No active SIM or Wi-Fi network is available."
            return
        }
        dnsScanButton.isEnabled = false
        dnsScanButton.text = "SCANNING DNS SERVERS..."
        dnsScanResult.text = "Testing all four servers in parallel on the active network."
        val probes = DNS_SCAN_TARGETS.map { (name, address) ->
            dnsScanExecutor.submit<Pair<String, Long?>>() {
                name to scanDnsTarget(network, address)
            }
        }
        dnsScanExecutor.execute {
            val results = probes.mapIndexed { index, future ->
                try {
                    future.get(DNS_SCAN_TIMEOUT_MILLIS + 500L, TimeUnit.MILLISECONDS)
                } catch (exception: TimeoutException) {
                    Log.w(TAG, "DNS speed scan timed out for ${DNS_SCAN_TARGETS[index].first}", exception)
                    DNS_SCAN_TARGETS[index].first to null
                } catch (exception: ExecutionException) {
                    Log.w(TAG, "DNS speed scan failed for ${DNS_SCAN_TARGETS[index].first}", exception.cause)
                    DNS_SCAN_TARGETS[index].first to null
                } catch (exception: InterruptedException) {
                    Thread.currentThread().interrupt()
                    DNS_SCAN_TARGETS[index].first to null
                }
            }
            uiHandler.post {
                dnsScanButton.isEnabled = true
                dnsScanButton.text = "RUN DNS SPEED SCAN"
                val fastest = results.filter { it.second != null }.minByOrNull { it.second!! }
                dnsScanResult.text = buildString {
                    if (fastest == null) {
                        append("No DNS server responded over UDP/53.")
                    } else {
                        append("FASTEST · ${fastest.first}  ·  ${fastest.second} ms\n")
                    }
                    append(results.joinToString("\n") { (name, latency) ->
                        "$name  ·  ${latency?.let { "$it ms" } ?: "NO RESPONSE"}"
                    })
                }
                dnsScanResult.setTextColor(color(if (fastest == null) R.color.danger else R.color.neon_green))
            }
        }
    }

    private fun scanDnsTarget(network: Network, address: String): Long? {
        val destination = InetAddress.getByName(address)
        val queryId = SystemClock.elapsedRealtime().toInt() and 0xffff
        val query = DnsProbe.createQuery(queryId)
        return DatagramSocket().use { socket ->
            socket.soTimeout = DNS_SCAN_TIMEOUT_MILLIS
            network.bindSocket(socket)
            socket.connect(destination, DNS_SCAN_PORT)
            val startedAt = SystemClock.elapsedRealtime()
            socket.send(DatagramPacket(query, query.size))
            val response = ByteArray(512)
            val packet = DatagramPacket(response, response.size)
            socket.receive(packet)
            if (DnsProbe.isValidResponse(packet, queryId)) {
                SystemClock.elapsedRealtime() - startedAt
            } else {
                null
            }
        }
    }

    private fun ValueAnimator.doOnEnd(action: () -> Unit) {
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) = action()
        })
    }

    private fun page(): ScrollView = ScrollView(context).apply {
        isFillViewport = true
        setBackgroundColor(color(R.color.background))
        visibility = View.GONE
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }, LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun content(page: ScrollView): LinearLayout = page.getChildAt(0) as LinearLayout

    private fun buildSensiPage() {
        val root = content(sensiPage)
        addHeader(root, "SENSI LAB", "DEVICE-MATCHED SENSITIVITY & DPI VAULT.")
        addNativeSponsoredCard(root, sensiPage)
        val deviceCard = card(root)
        deviceCard.addView(
            text("AUTO-DETECTED DEVICE PROFILE", 11, R.color.crimson, true),
            matchWrap(dp(28))
        )
        val ramLabel = detectedDevice.ramAmount
            .removeSuffix("GB")
            .removeSuffix(".0")
        deviceCard.addView(
            text(
                "📱 ${detectedDevice.displayName} · $ramLabel GB RAM · ${detectedDevice.refreshRate}",
                13,
                R.color.text_primary,
                true
            ).apply {
                setPadding(0, dp(5), 0, dp(12))
            },
            matchWrap()
        )
        deviceCard.clipChildren = false
        deviceCard.clipToPadding = false
        vipButtonFrame = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }
        vipGlowHalo = View(context)
        sensiUnlockContainer = FrameLayout(context).apply {
            clipToOutline = true
            elevation = dp(12).toFloat()
        }
        vipButtonFrame.addView(
            vipGlowHalo,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        vipButtonFrame.addView(
            sensiUnlockContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        )
        shimmerView = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0x00FFFFFF, 0x99FFFFFF.toInt(), 0x00FFFFFF)
            )
            rotation = 18f
        }
        sensiUnlockButton = button(SENSI_UNLOCK_BUTTON_LABEL).apply {
            textSize = 12f
            maxLines = 2
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(22))
            setTextColor(Color.WHITE)
            setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), 0xFFFFD54F.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = null
            setOnClickListener {
                if (sensiUnlocked) return@setOnClickListener
                requestSensiUnlock()
            }
        }
        sensiUnlockContainer.addView(
            shimmerView,
            FrameLayout.LayoutParams(dp(140), ViewGroup.LayoutParams.MATCH_PARENT)
        )
        sensiUnlockContainer.addView(
            sensiUnlockButton,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val unlockBadge = text("FREE • TAP TO UNLOCK", 8, R.color.text_primary, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(1), dp(8), dp(1))
            background = GradientDrawable().apply {
                setColor(0x99000000.toInt())
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), 0xFFFFE57F.toInt())
            }
            setTextColor(0xFFFFF3C4.toInt())
        }
        sensiUnlockContainer.addView(
            unlockBadge,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(17),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(4) }
        )
        applyVipButtonStyle(active = false)
        deviceCard.addView(vipButtonFrame, matchWrap(dp(96)))
        startVipButtonAnimations()

        sensiUnlockedContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        root.addView(sensiUnlockedContainer, matchWrap())
        val unlockedRoot = sensiUnlockedContainer

        detectedBadge = text(
            "📱 DETECTED: ${detectedDevice.displayName} · ${detectedDevice.ramAmount} · ${detectedDevice.refreshRate}",
            11,
            R.color.neon_green,
            true
        ).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = background(R.color.surface, R.color.neon_green, 12)
        }
        unlockedRoot.addView(detectedBadge, matchWrap(dp(46)))
        resetDeviceButton = button("RESET TO MY PHONE").apply {
            visibility = View.GONE
            setOnClickListener {
                selectDetectedDevice()
                toast("Sensitivity profile reset to this phone")
            }
        }
        unlockedRoot.addView(resetDeviceButton, matchWrap(dp(48)))

        addSectionTitle(unlockedRoot, "SECTION A — COMPLETE SENSITIVITY MODES")
        val profile = card(unlockedRoot)
        profile.addView(text("GAME MODE", 10, R.color.text_secondary, true), matchWrap(dp(22)))
        val modeBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        gameModeButtons = listOf("Free Fire (0–200)", "PUBG Mobile").mapIndexed { index, label ->
            text(label, 12, R.color.text_secondary, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(12), dp(6), dp(12))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedGameMode = index
                    updateGameModeButtons()
                    recalculateSensitivity()
                }
                modeBar.addView(this, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                })
            }
        }
        profile.addView(modeBar, matchWrap(dp(54)))
        brandSpinner = addSelector(
            profile,
            "DEVICE BRAND",
            listOf(
                "Auto-Detect (This Phone)",
                "Infinix",
                "Tecno",
                "itel",
                "Samsung",
                "Xiaomi / Redmi / POCO",
                "Realme",
                "OPPO",
                "Vivo",
                "iQOO",
                "OnePlus",
                "Motorola",
                "Huawei",
                "Honor",
                "Google Pixel",
                "Asus ROG"
            )
        )
        ramSpinner = addSelector(profile, "RAM", listOf("2GB", "3GB", "4GB", "6GB", "8GB", "12GB+"))
        refreshSpinner = addSelector(profile, "REFRESH RATE", listOf("60Hz", "90Hz", "120Hz", "144Hz"))
        profile.addView(
            text("CURRENT SCREEN DENSITY: ${detectedDevice.densityDpi} DPI", 11, R.color.text_secondary, true),
            matchWrap(dp(30))
        )
        playstyleSpinner = addSelector(
            profile,
            "PLAYSTYLE",
            listOf(
                "One-Tap Headshot (Desert Eagle / M1887)",
                "SMG Rush Drag (MP40 / UMP)",
                "Balanced / All-Rounder",
                "Sniper / Long Range"
            )
        )
        listOf(brandSpinner, ramSpinner, refreshSpinner, playstyleSpinner)
            .forEach {
                it.onItemSelectedListener = selectorListener {
                    updateDetectedSelection()
                    recalculateSensitivity()
                }
            }
        selectDetectedDevice()

        val tierCard = card(unlockedRoot)
        tierCard.addView(text("Choose how fast or controlled your profile feels.", 12, R.color.text_secondary), matchWrap(dp(28)))
        val tierBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        tierButtons = listOf(
            TIER_HIGH to "HIGH\nFast One-Tap",
            TIER_NORMAL to "NORMAL\nBalanced",
            TIER_LOW to "LOW\nPrecision Control"
        ).map { (tier, label) ->
            text(label, 10, R.color.text_secondary, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(10), dp(4), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedTier = tier
                    updateTierButtons()
                    recalculateSensitivity()
                }
                tierBar.addView(this, LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                })
            }
        }
        tierCard.addView(tierBar, matchWrap())
        tierPreview = text("", 10, R.color.text_primary).apply {
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(8), 0, 0)
        }
        tierCard.addView(tierPreview, matchWrap())

        addSectionTitle(unlockedRoot, "MODE VALUES — GENERAL THROUGH FIRE BUTTON")
        val resultsCard = card(unlockedRoot)
        listOf("General", "Red Dot", "2x Scope", "4x Scope", "Sniper Scope", "Free Look").forEach { label ->
            addSensitivityRow(resultsCard, label)
        }
        val fireSize = text("Fire Button Size: 0%", 13, R.color.text_primary, true).apply { tag = "FIRE" }
        resultsCard.addView(fireSize, matchWrap(dp(30)))

        addSectionTitle(unlockedRoot, "SECTION B — EXACT DEVELOPER DPI")
        val dpiCard = card(unlockedRoot)
        val dpiValue = text("Safe tournament Smallest Width: 0 dp", 14, R.color.text_primary, true)
            .apply { tag = "DPI" }
        dpiCard.addView(dpiValue, matchWrap(dp(36)))
        dpiCard.addView(
            text(
                "Settings → About Phone → tap Build Number 7 times → Developer Options → Smallest Width. Record your current value before changing it.",
                12,
                R.color.text_secondary
            ).apply { setLineSpacing(dp(3).toFloat(), 1f) },
            matchWrap()
        )

        addSectionTitle(unlockedRoot, "SECTION C — TOUCH & POINTER OPTIMIZATION")
        val touchCard = card(unlockedRoot)
        listOf(
            "Pointer Speed: Max (100%)",
            "Touch & Hold Delay: Short",
            "Window & Transition Animation Scale: 0.5x",
            "Game Booster Touch Sampling: Ultra, when supported"
        ).forEach { addGuideLine(touchCard, it) }

        addSectionTitle(unlockedRoot, "SECTION D — WEAPON-SPECIFIC DRAG TECHNIQUES")
        val weaponCard = card(unlockedRoot)
        listOf(
            "M1887 / M1014 · J-Drag Technique · Place white aim slightly below chest/feet, then swipe down-then-up in a sharp J curve. Fire Button: 48%.",
            "Desert Eagle / Woodpecker · Straight Fast Drag · Lock the white crosshair at neck height and make a crisp vertical flick. Fire Button: 44%.",
            "MP40 / UMP · Smooth Curved Drag · Use a controlled medium drag following the enemy head direction. Fire Button: 50%."
        ).forEach { addGuideLine(weaponCard, it) }

        addSectionTitle(unlockedRoot, "SECTION E — PRO HEADSHOT MECHANICS")
        val mechanicsCard = card(unlockedRoot)
        listOf(
            "White-to-Red Aim Lock: track the crosshair transition before firing.",
            "Pre-Aim at Chest/Neck Height: keep the reticle near the target's upper body.",
            "Quick Weapon Switch Timing: switch after the first shot when the weapon's recovery allows.",
            "Zero-Jitter 4G Ping Sync: use PulsePing LK to monitor ping and jitter; wait for a stable connection. Network tools cannot guarantee zero jitter."
        ).forEach { addGuideLine(mechanicsCard, it) }

        val copyButton = button("1-TAP COPY ALL CONFIG")
        unlockedRoot.addView(copyButton, matchWrap(dp(52)))
        copyButton.setOnClickListener {
            clipboard(profileSummary())
            toast("All SENSI configuration copied")
        }

        val saveCard = card(unlockedRoot)
        addSectionTitle(saveCard, "SAVED PROFILES")
        (1..3).forEach { slot ->
            val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val save = button("SAVE SLOT $slot")
            val load = button("LOAD SLOT $slot")
            actions.addView(save, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(5) })
            actions.addView(load, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(5) })
            saveCard.addView(actions, matchWrap(dp(52)))
            save.setOnClickListener { saveProfile(slot) }
            load.setOnClickListener { loadProfile(slot) }
        }
        updateGameModeButtons()
        updateTierButtons()
        recalculateSensitivity()
    }

    private fun recalculateSensitivity() {
        val gameMax = if (selectedGameMode == PUBG_MODE) 300 else 200
        val base = sensitivityBase(selectedTier)
        val multipliers = linkedMapOf(
            "General" to 1f,
            "Red Dot" to 0.94f,
            "2x Scope" to 0.82f,
            "4x Scope" to 0.68f,
            "Sniper Scope" to 0.46f,
            "Free Look" to 0.72f
        )
        val root = content(sensiPage)
        root.findViewWithTag<ProgressBar>("BAR:General")?.max = gameMax
        multipliers.forEach { (label, multiplier) ->
            val value = (base * multiplier).roundToInt().coerceIn(0, gameMax)
            resultValues[label] = value
            val bar = root.findViewWithTag<ProgressBar>("BAR:$label")
            bar?.max = gameMax
            val valueText = root.findViewWithTag<TextView>("VALUE:$label")
            animateProgress(bar, value)
            valueText?.text = value.toString()
        }
        val dpi = recommendedDpi()
        val fire = (when (selectedTier) {
            TIER_HIGH -> 48
            TIER_LOW -> 55
            else -> 52
        } + if (playstyleSpinner.selectedItemPosition == 1) -2 else 0)
            .coerceIn(35, 60)
        animateMetric(root.findViewWithTag<TextView>("DPI"), "dpi", lastDpi, dpi) {
            "Safe tournament Smallest Width: $it dp"
        }
        animateMetric(root.findViewWithTag<TextView>("FIRE"), "fire", lastFireSize, fire) {
            "Fire Button Size: $it%"
        }
        lastDpi = dpi
        lastFireSize = fire
        updateTierPreview(multipliers)
    }

    private fun sensitivityBase(tier: String): Int {
        val gameMax = if (selectedGameMode == PUBG_MODE) 300 else 200
        val range = when (tier) {
            TIER_HIGH -> if (gameMax == 200) 185..200 else 270..300
            TIER_LOW -> if (gameMax == 200) 130..155 else 195..232
            else -> if (gameMax == 200) 160..180 else 240..270
        }
        val base = when (tier) {
            TIER_HIGH -> if (gameMax == 200) 192 else 288
            TIER_LOW -> if (gameMax == 200) 143 else 215
            else -> if (gameMax == 200) 170 else 255
        }
        val brandAdjustment = when (brandSpinner.selectedItemPosition) {
            1, 2, 3 -> -3
            4, 5, 6 -> -2
            7, 8, 9 -> -1
            10, 11, 12, 13, 14 -> 1
            15 -> 3
            else -> 0
        }
        val ramAdjustment = (ramSpinner.selectedItemPosition - 2).coerceIn(-2, 3)
        val refreshAdjustment = refreshSpinner.selectedItemPosition * 2
        val playstyleAdjustment = when (playstyleSpinner.selectedItemPosition) {
            0 -> 4
            1 -> 2
            3 -> -5
            else -> 0
        }
        return (base + brandAdjustment + ramAdjustment + refreshAdjustment + playstyleAdjustment)
            .coerceIn(range.first, range.last)
    }

    private fun recommendedDpi(): Int {
        val ramGigabytes = ramSpinner.selectedItem?.toString()
            ?.substringBefore("GB")
            ?.trim()
            ?.removeSuffix("+")
            ?.toIntOrNull()
            ?: 4
        val ramBasedDpi = when {
            ramGigabytes <= 4 -> 510
            ramGigabytes <= 6 -> 545
            else -> 585
        }
        @Suppress("DEPRECATION")
        val displayWidth = context.getSystemService(WindowManager::class.java)
            ?.defaultDisplay
            ?.mode
            ?.physicalWidth
            ?: context.resources.displayMetrics.widthPixels
        val resolutionAdjustment = when {
            displayWidth >= 1440 -> 10
            displayWidth in 1..720 -> -10
            else -> 0
        }
        return ramBasedDpi + resolutionAdjustment
    }

    private fun updateTierPreview(multipliers: Map<String, Float>) {
        if (!::tierPreview.isInitialized) return
        val gameMax = if (selectedGameMode == PUBG_MODE) 300 else 200
        val tierLabels = listOf(
            TIER_HIGH to "HIGH",
            TIER_NORMAL to "NORMAL",
            TIER_LOW to "LOW"
        )
        tierPreview.text = tierLabels.joinToString("\n") { (tier, label) ->
            val base = sensitivityBase(tier)
            val values = multipliers.values.map { (base * it).roundToInt().coerceIn(0, gameMax) }
            val fire = (when (tier) {
                TIER_HIGH -> 48
                TIER_LOW -> 55
                else -> 52
            } + if (playstyleSpinner.selectedItemPosition == 1) -2 else 0).coerceIn(35, 60)
            "$label · G ${values[0]} · R ${values[1]} · 2x ${values[2]} · 4x ${values[3]} · S ${values[4]} · F ${values[5]} · FIRE $fire% · DPI ${recommendedDpi()} dp"
        }
    }

    private fun selectDetectedDevice() {
        brandSpinner.setSelection(DeviceDetector.brandPosition(detectedDevice.manufacturer))
        ramSpinner.setSelection(listOf("2GB", "3GB", "4GB", "6GB", "8GB", "12GB+")
            .indexOf(detectedDevice.ramTier).coerceAtLeast(0))
        refreshSpinner.setSelection(listOf("60Hz", "90Hz", "120Hz", "144Hz")
            .indexOf(detectedDevice.refreshRate).coerceAtLeast(0))
        updateDetectedSelection()
        recalculateSensitivity()
    }

    private fun updateDetectedSelection() {
        if (!::resetDeviceButton.isInitialized) return
        val matchesDetectedDevice =
            brandSpinner.selectedItemPosition == DeviceDetector.brandPosition(detectedDevice.manufacturer) &&
                ramSpinner.selectedItem?.toString() == detectedDevice.ramTier &&
                refreshSpinner.selectedItem?.toString() == detectedDevice.refreshRate
        resetDeviceButton.visibility = if (matchesDetectedDevice) View.GONE else View.VISIBLE
    }

    private fun animateMetric(
        view: TextView?,
        key: String,
        previous: Int?,
        destination: Int,
        label: (Int) -> String
    ) {
        view ?: return
        metricAnimators.remove(key)?.cancel()
        if (previous == null || previous == destination) {
            view.text = label(destination)
            return
        }
        metricAnimators[key] = ValueAnimator.ofInt(previous, destination).apply {
            duration = 350L
            addUpdateListener { view.text = label(it.animatedValue as Int) }
            start()
        }
    }

    private fun updateTierButtons() {
        tierButtons.forEachIndexed { index, pill ->
            val tier = listOf(TIER_HIGH, TIER_NORMAL, TIER_LOW)[index]
            val active = selectedTier == tier
            pill.setTextColor(color(if (active) R.color.text_primary else R.color.text_secondary))
            pill.background = background(
                if (active) R.color.crimson else R.color.surface_alt,
                if (active) R.color.crimson else R.color.border,
                12
            )
        }
    }

    private fun updateGameModeButtons() {
        gameModeButtons.forEachIndexed { index, pill ->
            val active = selectedGameMode == index
            pill.setTextColor(color(if (active) R.color.text_primary else R.color.text_secondary))
            pill.background = background(
                if (active) R.color.crimson else R.color.surface_alt,
                if (active) R.color.crimson else R.color.border,
                12
            )
        }
    }

    private fun profileSummary(): String = buildString {
        appendLine("PulsePing LK — ALL SENSI MODES")
        appendLine("Game: ${gameModeButtons[selectedGameMode].text}")
        appendLine("Device: ${brandSpinner.selectedItem} · ${ramSpinner.selectedItem} · ${refreshSpinner.selectedItem}")
        appendLine("Playstyle: ${playstyleSpinner.selectedItem}")
        val multipliers = listOf(1f, 0.94f, 0.82f, 0.68f, 0.46f, 0.72f)
        listOf(TIER_LOW to "LOW", TIER_NORMAL to "NORMAL", TIER_HIGH to "HIGH").forEach { (tier, label) ->
            val max = if (selectedGameMode == PUBG_MODE) 300 else 200
            val base = sensitivityBase(tier)
            val values = multipliers.map { (base * it).roundToInt().coerceIn(0, max) }
            val fire = (when (tier) {
                TIER_HIGH -> 48
                TIER_LOW -> 55
                else -> 52
            } + if (playstyleSpinner.selectedItemPosition == 1) -2 else 0).coerceIn(35, 60)
            appendLine("$label — General ${values[0]}, Red Dot ${values[1]}, 2x ${values[2]}, 4x ${values[3]}, Sniper ${values[4]}, Free Look ${values[5]}, Fire Button $fire%, DPI ${recommendedDpi()} dp")
        }
        appendLine("DPI steps: Settings > About Phone > tap Build Number 7 times > Developer Options > Smallest Width")
        appendLine("Touch: Pointer Speed Max, Touch & Hold Short, animations 0.5x, Game Booster Touch Sampling Ultra")
        appendLine("M1887/M1014 — J-Drag: place white aim slightly below chest/feet, then swipe down-then-up in a sharp J curve. Fire Button 48%.")
        appendLine("Desert Eagle/Woodpecker — Straight Fast Drag: lock the white crosshair at neck height and make a crisp vertical flick. Fire Button 44%.")
        appendLine("MP40/UMP — Smooth Curved Drag: use a controlled medium drag following the enemy head direction. Fire Button 50%.")
        appendLine("White-to-Red Aim Lock: track the crosshair transition before firing.")
        appendLine("Pre-Aim at Chest/Neck Height; time quick weapon switches around weapon recovery.")
        appendLine("Monitor ping/jitter with PulsePing LK; wait for stable 4G. Network tools cannot guarantee zero jitter.")
    }

    private fun addGuideLine(parent: LinearLayout, label: String) {
        parent.addView(
            text("•  $label", 12, R.color.text_secondary).apply {
                setPadding(0, dp(5), 0, dp(5))
                setLineSpacing(dp(2).toFloat(), 1f)
            },
            matchWrap()
        )
    }

    private fun saveProfile(slot: Int) {
        context.getSharedPreferences(SENSI_PREFERENCES, Context.MODE_PRIVATE).edit()
            .putBoolean("slot_${slot}_saved", true)
            .putInt("slot_${slot}_game", selectedGameMode)
            .putInt("slot_${slot}_brand", brandSpinner.selectedItemPosition)
            .putInt("slot_${slot}_ram", ramSpinner.selectedItemPosition)
            .putInt("slot_${slot}_refresh", refreshSpinner.selectedItemPosition)
            .putInt("slot_${slot}_playstyle", playstyleSpinner.selectedItemPosition)
            .putString("slot_${slot}_tier", selectedTier)
            .apply()
        toast("Profile saved to slot $slot")
    }

    private fun loadProfile(slot: Int) {
        val saved = context.getSharedPreferences(SENSI_PREFERENCES, Context.MODE_PRIVATE)
        if (!saved.getBoolean("slot_${slot}_saved", false)) {
            toast("Slot $slot is empty")
            return
        }
        selectedGameMode = saved.getInt("slot_${slot}_game", FREE_FIRE_MODE).coerceIn(FREE_FIRE_MODE, PUBG_MODE)
        updateGameModeButtons()
        brandSpinner.setSelection(saved.getInt("slot_${slot}_brand", 0))
        ramSpinner.setSelection(saved.getInt("slot_${slot}_ram", 2))
        refreshSpinner.setSelection(saved.getInt("slot_${slot}_refresh", 0))
        playstyleSpinner.setSelection(saved.getInt("slot_${slot}_playstyle", 2))
        selectedTier = saved.getString("slot_${slot}_tier", TIER_NORMAL) ?: TIER_NORMAL
        updateTierButtons()
        recalculateSensitivity()
        toast("Profile loaded from slot $slot")
    }

    private fun addSensitivityRow(parent: LinearLayout, label: String) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(7), 0, dp(7))
        }
        val title = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        title.addView(text(label, 13, R.color.text_primary), LinearLayout.LayoutParams(0, dp(24), 1f))
        title.addView(text("0", 13, R.color.neon_green, true).apply { tag = "VALUE:$label" })
        row.addView(title, matchWrap())
        val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 200
            progress = 0
            val track = GradientDrawable().apply {
                setColor(color(R.color.border))
                cornerRadius = dp(3).toFloat()
            }
            val fill = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(color(R.color.crimson), color(R.color.neon_green))
            ).apply {
                cornerRadius = dp(3).toFloat()
            }
            progressDrawable = LayerDrawable(
                arrayOf(track, ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL))
            ).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            tag = "BAR:$label"
        }
        row.addView(bar, matchWrap(dp(6)))
        parent.addView(row, matchWrap())
    }

    private fun buildToolsPage() {
        val root = content(toolsPage)
        addHeader(root, "PRO TOOLS", "YOUR PRE-MATCH EDGE STARTS HERE")
        addNativeSponsoredCard(root, toolsPage)
        addSectionTitle(root, "DEVICE & NETWORK DIAGNOSTICS")
        val diagnostics = card(root)
        diagnosticsNetwork = text("Network: Checking…", 12, R.color.text_primary, true)
        diagnosticsModel = text(
            "Device: ${detectedDevice.displayName} · ${detectedDevice.ramAmount} RAM · ${detectedDevice.refreshRate}",
            12,
            R.color.text_primary
        )
        diagnosticsOs = text("OS: ${detectedDevice.osVersion}", 12, R.color.text_primary)
        diagnosticsPackets = text("Transport probes: 0 · Failed: 0", 12, R.color.neon_green, true)
        listOf(diagnosticsNetwork, diagnosticsModel, diagnosticsOs, diagnosticsPackets)
            .forEach { diagnostics.addView(it, matchWrap(dp(28))) }

        addSectionTitle(root, "1-TAP DNS SPEED SCAN")
        val dnsCard = card(root)
        dnsScanButton = button("RUN DNS SPEED SCAN")
        dnsScanResult = text(
            "Tests Google, Cloudflare, Quad9, and OpenDNS with parallel DNS queries on your active network.",
            12,
            R.color.text_secondary
        ).apply {
            setPadding(0, dp(8), 0, 0)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        dnsCard.addView(dnsScanButton, matchWrap(dp(48)))
        dnsCard.addView(dnsScanResult, matchWrap())
        dnsScanButton.setOnClickListener { runDnsSpeedScan() }

        addSectionTitle(root, "ESPORTS NICKNAME GENERATOR")
        val namesCard = card(root)
        val nameInput = EditText(context).apply {
            hint = "Enter your gamer name..."
            setHintTextColor(color(R.color.text_secondary))
            setTextColor(color(R.color.text_primary))
            setSingleLine()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = background(R.color.surface_alt, R.color.crimson, 10)
        }
        namesCard.addView(nameInput, matchWrap(dp(48)))
        val nameList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun renderNames(name: String) {
            nameList.removeAllViews()
            val cleanName = name.trim().ifBlank { "PulseGamer" }
            val styles = listOf(
                "꧁༒☬${cleanName}☬༒꧂",
                "么 ${cleanName.uppercase()} ×͜×",
                "⚡ ${cleanName} 亗",
                "★彡[${cleanName}]彡★",
                "▄︻デ${cleanName}══━一",
                "❖ ズ${cleanName}ヅ ❖",
                "☠︎︎ ${cleanName} ☠︎︎",
                "乡${cleanName}乡",
                "ツ ${cleanName} OP",
                "♛ ${cleanName} ♛",
                "父 ${cleanName} 父",
                "『${cleanName}』⚡"
            )
            styles.forEach { nickname ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                }
                row.addView(text(nickname, 13, R.color.text_primary, true).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                row.addView(button("COPY").apply {
                    textSize = 11f
                    setOnClickListener {
                        clipboard(nickname)
                        toast("Copied!")
                    }
                }, LinearLayout.LayoutParams(dp(74), dp(40)).apply {
                    marginStart = dp(6)
                })
                nameList.addView(row, matchWrap(dp(44)))
            }
        }
        namesCard.addView(nameList, matchWrap())
        val generate = button("GENERATE")
        namesCard.addView(generate, matchWrap(dp(46)))
        generate.setOnClickListener { renderNames(nameInput.text.toString()) }

        val shareSquad = button("SHARE WITH SQUAD").apply {
            setTextColor(color(R.color.text_primary))
            setOnClickListener {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(
                        Intent.EXTRA_TEXT,
                        "🔥 Stop 999+ Ping in Free Fire & PUBG! 0% Ban Risk (No-VPN) + 4G Lock + Auto Headshot Sensi. Download PulsePing LK free: https://pulsepinggaming.github.io/Pulsepinglk/"
                    )
                }
                context.startActivity(Intent.createChooser(share, "SHARE WITH SQUAD"))
            }
        }
        root.addView(shareSquad, matchWrap(dp(52)).apply { bottomMargin = dp(88) })

        addSectionTitle(root, "PRO SYMBOLS · TAP TO COPY")
        val symbolsCard = card(root)
        listOf("亗", "༄ᶦᶰᵈ᭄", "ツ", "×͜×", "Ⓥ").forEach { symbol ->
            symbolsCard.addView(text(symbol, 18, R.color.text_primary, true).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    clipboard(symbol)
                    toast("Symbol copied")
                }
            }, matchWrap(dp(42)))
        }

        addSectionTitle(root, "COLORED GUILD BIO · TAP TO COPY")
        val bioCard = card(root)
        listOf(
            "[FF0000]亗 RED ZONE 亗",
            "[00FF00]★ GREEN SQUAD ★",
            "[FFD700]༄ᶦᶰᵈ᭄ GOLD ELITE"
        ).forEach { bio ->
            bioCard.addView(text(bio, 13, R.color.text_primary, true).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(7), dp(8), dp(7))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    clipboard(bio)
                    toast("Guild bio copied")
                }
            }, matchWrap(dp(44)))
        }

        addSectionTitle(root, "PRE-GAME LAG FIX")
        val checklist = card(root)
        val tasks = listOf(
            "Close unused background apps",
            "Use a stable Wi-Fi or mobile connection",
            "Pause active downloads and updates",
            "Enable your device's game mode",
            "Keep the device cool and charged",
            "Choose a nearby in-game server"
        )
        val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = tasks.size
            progressTintList = android.content.res.ColorStateList.valueOf(color(R.color.neon_green))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(color(R.color.border))
        }
        val percentage = text("GAME READY  ·  0%", 12, R.color.neon_green, true)
        checklist.addView(percentage, matchWrap(dp(28)))
        checklist.addView(progress, matchWrap(dp(7)))
        val checkBoxes = mutableListOf<CheckBox>()
        tasks.forEach { task ->
            val check = CheckBox(context).apply {
                text = task
                setTextColor(color(R.color.text_primary))
                buttonTintList = android.content.res.ColorStateList.valueOf(color(R.color.crimson))
            }
            checkBoxes.add(check)
            checklist.addView(check, matchWrap(dp(44)))
            check.setOnCheckedChangeListener { _, _ ->
                val done = checkBoxes.count { it.isChecked }
                val target = (done * 100 / tasks.size)
                ValueAnimator.ofInt(progress.progress, target).apply {
                    duration = 280L
                    addUpdateListener { progress.progress = it.animatedValue as Int }
                    start()
                }
                percentage.text = "GAME READY  ·  $target%"
            }
        }
        root.addView(text(
            "Network probes, sensitivity suggestions, and game-readiness checks are informational; results vary by device, network, and game.",
            12,
            R.color.text_secondary
        ), matchWrap(dp(58)))
    }

    fun updateDiagnostics(
        networkType: String,
        localIpAddress: String,
        probesSent: Int,
        probesFailed: Int
    ) {
        if (!::diagnosticsNetwork.isInitialized) return
        diagnosticsNetwork.text = "Network: $networkType · $localIpAddress"
        diagnosticsPackets.text = "Transport probes: $probesSent · Failed: $probesFailed"
    }

    private fun addHeader(parent: LinearLayout, title: String, subtitle: String) {
        parent.addView(text(title, 20, R.color.crimson, true), matchWrap(dp(32)))
        parent.addView(text(subtitle, 10, R.color.text_secondary, true), matchWrap(dp(24)))
    }

    private fun telemetryRow(parent: LinearLayout): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 2f
            parent.addView(this, matchWrap().apply {
                bottomMargin = dp(8)
            })
        }

    private fun telemetryCard(parent: LinearLayout, icon: String, title: String): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), dp(10), dp(11), dp(10))
            background = background(R.color.surface, R.color.crimson, 14)
            minimumHeight = dp(116)
        }
        parent.addView(card, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        })
        val heading = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        heading.addView(text(icon, 14, R.color.crimson, true), LinearLayout.LayoutParams(dp(20), dp(22)))
        heading.addView(text(title, 9, R.color.text_secondary, true), LinearLayout.LayoutParams(0, dp(22), 1f))
        card.addView(heading, matchWrap(dp(24)))
        return card
    }

    private fun addToggleCard(
        parent: LinearLayout,
        icon: String,
        title: String,
        subtitle: String,
        onChange: (Boolean) -> Boolean
    ): Switch {
        val toggleCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(10), dp(12), dp(10))
            background = background(R.color.surface, R.color.border, 14)
        }
        parent.addView(toggleCard, matchWrap(dp(76)).apply {
            bottomMargin = dp(8)
        })
        toggleCard.addView(text(icon, 20, R.color.crimson, true).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(34), dp(44)))
        val copy = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        copy.addView(text(title, 11, R.color.text_primary, true), matchWrap(dp(23)))
        copy.addView(text(subtitle, 9, R.color.text_secondary), matchWrap(dp(20)))
        toggleCard.addView(copy, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(5)
        })
        val toggle = Switch(context).apply {
            showText = false
            thumbTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(color(R.color.crimson), color(R.color.text_secondary))
            )
            trackTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(
                    android.graphics.Color.argb(150, 255, 30, 66),
                    android.graphics.Color.argb(90, 169, 148, 154)
                )
            )
        }
        toggleCard.addView(toggle, LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(4) })
        toggle.setOnCheckedChangeListener(object : CompoundButton.OnCheckedChangeListener {
            override fun onCheckedChanged(button: CompoundButton, checked: Boolean) {
                if (!onChange(checked)) {
                    button.setOnCheckedChangeListener(null)
                    button.isChecked = false
                    button.setOnCheckedChangeListener(this)
                }
            }
        })
        return toggle
    }

    private fun addSectionTitle(parent: LinearLayout, label: String) {
        parent.addView(text(label, 10, R.color.crimson, true).apply {
            letterSpacing = 0.1f
            setPadding(0, dp(15), 0, dp(7))
        }, matchWrap(dp(42)))
    }

    private fun card(parent: LinearLayout, minimumHeight: Int = 0): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            background = background(R.color.surface, R.color.border, 16)
            if (minimumHeight > 0) this.minimumHeight = dp(minimumHeight)
        }.also { parent.addView(it, matchWrap()) }
    }

    private fun addSelector(parent: LinearLayout, label: String, options: List<String>): Spinner {
        parent.addView(text(label, 10, R.color.text_secondary, true), matchWrap(dp(22)))
        val spinner = Spinner(context).apply {
            tag = label
            adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_item, options) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    (super.getView(position, convertView, parent) as TextView).apply {
                        setTextColor(color(R.color.text_primary))
                        textSize = 14f
                    }
                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                    (super.getDropDownView(position, convertView, parent) as TextView).apply {
                        setTextColor(color(R.color.text_primary))
                        setBackgroundColor(color(R.color.surface))
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                    }
            }.also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            background = background(R.color.surface_alt, R.color.border, 10)
            setPadding(dp(10), 0, dp(10), 0)
        }
        parent.addView(spinner, matchWrap(dp(46)))
        return spinner
    }

    private fun selectorListener(onSelected: () -> Unit) =
        object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) = onSelected()
        }

    private fun button(label: String): Button = Button(context).apply {
        text = label
        textSize = 12f
        setTextColor(Color.WHITE)
        background = background(R.color.crimson, R.color.crimson, 12)
        stateListAnimator = null
    }

    private fun text(label: CharSequence, size: Int, colorId: Int, bold: Boolean = false): TextView =
        TextView(context).apply {
            text = label
            textSize = size.toFloat()
            setTextColor(color(colorId))
            if (bold) {
                typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
                letterSpacing = 0.08f
            }
        }

    private fun background(fill: Int, stroke: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color(fill))
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), color(stroke))
    }

    private fun animateProgress(bar: ProgressBar?, value: Int) {
        bar ?: return
        barAnimators.remove(bar)?.cancel()
        barAnimators[bar] = android.animation.ObjectAnimator.ofInt(
            bar,
            "progress",
            bar.progress,
            value
        ).apply {
            duration = 400L
            addUpdateListener { bar.progress = it.animatedValue as Int }
            start()
        }
    }

    private fun clipboard(value: String) {
        val manager = context.getSystemService(ClipboardManager::class.java)
        manager.setPrimaryClip(ClipData.newPlainText("PulsePing", value))
    }

    private fun toast(value: String) = Toast.makeText(context, value, Toast.LENGTH_SHORT).show()
    private fun color(resource: Int): Int = androidx.core.content.ContextCompat.getColor(context, resource)
    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
    private fun dp(value: Float): Int = (value * context.resources.displayMetrics.density).roundToInt()
    private fun matchWrap(height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)

    companion object {
        private const val SENSI_UNLOCK_BUTTON_LABEL =
            "👑 UNLOCK VIP HEADSHOT & PRO DPI VAULT ✨"
        private const val TAG = "PulsePingSuite"
        private const val DNS_SCAN_PORT = 53
        private const val DNS_SCAN_TIMEOUT_MILLIS = 1_200
        private val DNS_SCAN_TARGETS = listOf(
            "GOOGLE" to "8.8.8.8",
            "CLOUDFLARE" to "1.1.1.1",
            "QUAD9" to "9.9.9.9",
            "OPENDNS" to "208.67.222.222"
        )
        private const val SENSI_PREFERENCES = "pulseping_sensitivity"
        private const val FREE_FIRE_MODE = 0
        private const val PUBG_MODE = 1
        private const val TIER_HIGH = "HIGH"
        private const val TIER_NORMAL = "NORMAL"
        private const val TIER_LOW = "LOW"
        private const val NATIVE_AD_BASE_URL = "https://pulseping.com/"
        private const val NATIVE_AD_HTML = """<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>html,body{background:#110B0E;color:#FFFFFF;margin:0;padding:6px;min-height:130px;}</style>
</head>
<body>
<script async fetchpriority="high" data-cfasync="false" src="https://bauval.org/21/ced3ffe407ff5eb0aa868bf9f4fb510f"></script>
<div id="container-ced3ffe407ff5eb0aa868bf9f4fb510f"></div>
</body>
</html>"""
    }
}
