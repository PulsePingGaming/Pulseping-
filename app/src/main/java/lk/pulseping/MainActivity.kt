package lk.pulseping

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Patterns
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.animation.ValueAnimator
import android.animation.ObjectAnimator
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    private lateinit var preferences: SharedPreferences
    private lateinit var powerButton: PulseCoreView
    private lateinit var unityBannerContainer: FrameLayout
    private lateinit var serviceStatus: TextView
    private lateinit var pingValue: TextView
    private lateinit var jitterValue: TextView
    private lateinit var lossValue: TextView
    private lateinit var probesSentValue: TextView
    private lateinit var probesFailedValue: TextView
    private lateinit var logText: TextView
    private lateinit var alertBanner: TextView
    private lateinit var pingGraph: PingGraphView
    private lateinit var targetSpinner: Spinner
    private lateinit var customHostInput: EditText
    private lateinit var pulseRadar: PulseRadarView
    private lateinit var reactorOuterRing: SegmentedReactorRingView
    private lateinit var reactorInnerRing: SegmentedReactorRingView
    private lateinit var cyberBackground: CyberBackgroundView
    private lateinit var signalStrengthValue: TextView
    private var adsterraBannerWebView: WebView? = null
    private var lastBannerReloadAt = 0L
    private lateinit var tabContent: android.widget.FrameLayout
    private lateinit var suitePages: SuitePages
    private var selectedTab = TAB_PINGER
    private var lastAnimatedPing: String? = null
    private var lastObservedHistory: String? = null
    private var currentSignalColor = Color.TRANSPARENT
    private var colorAnimator: ValueAnimator? = null
    private var alertAnimator: ObjectAnimator? = null
    private var pendingServiceIntent: Intent? = null
    private var screenInitialized = false
    private val uiHandler = Handler(Looper.getMainLooper())
    private val refreshTask = object : Runnable {
        override fun run() {
            refreshMonitorState()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            @Suppress("DEPRECATION")
            val maximumRefreshRate = windowManager.defaultDisplay.supportedModes
                .maxOfOrNull { it.refreshRate }
                ?: 60f
            window.attributes = window.attributes.apply {
                preferredRefreshRate = minOf(120f, maximumRefreshRate)
            }
            setContentView(R.layout.activity_main)

            val rootContainer = findViewById<View>(R.id.rootContainer)
            ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, windowInsets ->
                val systemBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
                view.setPadding(
                    view.paddingLeft,
                    systemBars.top,
                    view.paddingRight,
                    systemBars.bottom
                )
                windowInsets
            }
            ViewCompat.requestApplyInsets(rootContainer)

            preferences = getSharedPreferences(PingService.PREFERENCES_NAME, MODE_PRIVATE)
            powerButton = findViewById(R.id.powerButton)
            serviceStatus = findViewById(R.id.serviceStatus)
            pingValue = findViewById(R.id.pingValue)
            jitterValue = findViewById(R.id.jitterValue)
            lossValue = findViewById(R.id.lossValue)
            probesSentValue = findViewById(R.id.probesSentValue)
            probesFailedValue = findViewById(R.id.probesFailedValue)
            logText = findViewById(R.id.logText)
            alertBanner = findViewById(R.id.alertBanner)
            pingGraph = findViewById(R.id.pingGraph)
            targetSpinner = findViewById(R.id.targetSpinner)
            customHostInput = findViewById(R.id.customHostInput)
            pulseRadar = findViewById(R.id.pulseRadar)
            reactorOuterRing = findViewById(R.id.reactorOuterRing)
            reactorInnerRing = findViewById(R.id.reactorInnerRing)
            reactorOuterRing.setRingIndex(0)
            reactorInnerRing.setRingIndex(1)
            signalStrengthValue = findViewById(R.id.signalStrengthValue)
            unityBannerContainer = findViewById(R.id.unityBannerContainer)
            tabContent = findViewById(R.id.tabContent)
            cyberBackground = CyberBackgroundView(this)
            tabContent.addView(
                cyberBackground,
                0,
                android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            configureSpinners()
            configureBottomNavigation()
            initializeAdsterraBanner()
            powerButton.setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                it.animate().scaleX(0.94f).scaleY(0.94f).setDuration(65L).withEndAction {
                    it.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(180L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(2f))
                        .start()
                }.start()
                toggleMonitor()
            }
            refreshMonitorState()
            screenInitialized = true
            if (intent.getBooleanExtra(EXTRA_START_FROM_TILE, false)) {
                uiHandler.post { if (!isFinishing) toggleMonitor() }
            }
        } catch (exception: RuntimeException) {
            Log.e(TAG, "Unable to initialize the main screen", exception)
            Toast.makeText(this, "PulsePing could not start. Please reinstall the app.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        adsterraBannerWebView?.onResume()
        if (screenInitialized) {
            cyberBackground.setActive(true)
            uiHandler.post(refreshTask)
        }
    }

    override fun onPause() {
        adsterraBannerWebView?.onPause()
        uiHandler.removeCallbacks(refreshTask)
        if (screenInitialized) {
            pulseRadar.setActive(false)
            pingGraph.setActive(false)
            cyberBackground.setActive(false)
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (::suitePages.isInitialized) suitePages.destroy()
        adsterraBannerWebView?.let { webView ->
            webView.stopLoading()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        adsterraBannerWebView = null
        super.onDestroy()
    }

    private fun configureSpinners() {
        val targets = listOf(
            "AUTO SMART",
            "GOOGLE  ·  8.8.8.8",
            "CLOUDFLARE  ·  1.1.1.1",
            "QUAD9  ·  9.9.9.9",
            "OPENDNS  ·  208.67.222.222",
            "CUSTOM IP"
        )
        val targetAdapter = themedAdapter(targets)
        targetSpinner.adapter = targetAdapter

        targetSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit

            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                customHostInput.visibility = if (position == TARGET_CUSTOM) View.VISIBLE else View.GONE
            }
        }
    }

    private fun initializeAdsterraBanner() {
        val webView = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webViewClient = object : WebViewClient() {
                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    return url?.let { openAdLinkExternally(Uri.parse(it)) } ?: false
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest
                ): Boolean = openAdLinkExternally(request.url)
            }
        }
        adsterraBannerWebView = webView
        unityBannerContainer.visibility = View.VISIBLE
        unityBannerContainer.addView(
            webView,
            FrameLayout.LayoutParams(dp(320), dp(50), android.view.Gravity.CENTER)
        )
        webView.loadDataWithBaseURL(
            "https://github.io/",
            ADSTERRA_BANNER_HTML,
            "text/html",
            "UTF-8",
            null
        )
        lastBannerReloadAt = SystemClock.elapsedRealtime()
    }

    private fun openAdLinkExternally(uri: Uri): Boolean {
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        } catch (exception: ActivityNotFoundException) {
            Log.w(TAG, "Unable to open ad link: $uri", exception)
            true
        } catch (exception: SecurityException) {
            Log.w(TAG, "Unable to open ad link: $uri", exception)
            true
        }
    }

    private fun refreshAdsterraBanner() {
        val webView = adsterraBannerWebView ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBannerReloadAt < BANNER_REFRESH_COOLDOWN_MILLIS) return
        lastBannerReloadAt = now
        webView.reload()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun themedAdapter(items: List<String>): ArrayAdapter<String> {
        return object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                return (super.getView(position, convertView, parent) as TextView).apply {
                    setTextColor(getColor(R.color.text_primary))
                    textSize = 14f
                }
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                    setTextColor(getColor(R.color.text_primary))
                    setBackgroundColor(getColor(R.color.surface))
                    setPadding(16, 14, 16, 14)
                    textSize = 14f
                }
            }
        }.apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
    }

    private fun configureBottomNavigation() {
        suitePages = SuitePages(this, window) { openNetworkLockSettings() }
        tabContent.addView(suitePages.sensiPage)
        tabContent.addView(suitePages.toolsPage)
        tabContent.addView(suitePages.boostPage)
        listOf(
            R.id.navPinger to TAB_PINGER,
            R.id.navBoost to TAB_BOOST,
            R.id.navSensi to TAB_SENSI,
            R.id.navTools to TAB_TOOLS
        ).forEach { (viewId, tab) ->
            findViewById<TextView>(viewId).setOnClickListener { selectTab(tab) }
        }
    }

    private fun selectTab(tab: Int) {
        if (selectedTab == tab) return
        selectedTab = tab
        val pages = listOf(
            findViewById<View>(R.id.monitorScroll),
            suitePages.boostPage,
            suitePages.sensiPage,
            suitePages.toolsPage
        )
        pages.forEachIndexed { index, page ->
            val selected = index == tab
            page.visibility = if (selected) View.VISIBLE else View.GONE
            if (selected) {
                page.alpha = 0f
                page.translationY = 9f * resources.displayMetrics.density
                page.animate().alpha(1f).translationY(0f).setDuration(180L).start()
                val content = (page as? ViewGroup)?.getChildAt(0) as? ViewGroup
                for (index in 0 until (content?.childCount ?: 0)) {
                    val child = content?.getChildAt(index) ?: continue
                    child.alpha = 0f
                    child.translationY = 8f * resources.displayMetrics.density
                    child.scaleX = 0.985f
                    child.scaleY = 0.985f
                    child.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setStartDelay(index * 24L)
                        .setDuration(220L)
                        .start()
                }
            }
        }
        listOf(R.id.navPinger, R.id.navBoost, R.id.navSensi, R.id.navTools).forEachIndexed { index, id ->
            findViewById<TextView>(id).setTextColor(
                getColor(if (index == tab) R.color.crimson else R.color.text_secondary)
            )
        }
        if (tab == TAB_BOOST || tab == TAB_SENSI || tab == TAB_TOOLS) {
            refreshAdsterraBanner()
        }
    }

    private fun toggleMonitor() {
        if (preferences.getBoolean(PingService.KEY_RUNNING, false)) {
            refreshAdsterraBanner()
            try {
                startService(Intent(this, PingService::class.java).setAction(PingService.ACTION_STOP))
            } catch (exception: SecurityException) {
                showServiceStartError(exception)
            } catch (exception: IllegalStateException) {
                showServiceStartError(exception)
            }
            return
        }

        val (targetName, host) = selectedTarget() ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingServiceIntent = createServiceIntent(targetName, host)
            try {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            } catch (exception: SecurityException) {
                pendingServiceIntent = null
                showServiceStartError(exception)
            } catch (exception: IllegalStateException) {
                pendingServiceIntent = null
                showServiceStartError(exception)
            }
            return
        }

        startMonitorService(createServiceIntent(targetName, host))
    }

    private fun startMonitorService(serviceIntent: Intent) {
        try {
            androidx.core.content.ContextCompat.startForegroundService(this, serviceIntent)
        } catch (exception: SecurityException) {
            showServiceStartError(exception)
        } catch (exception: IllegalStateException) {
            showServiceStartError(exception)
        }
    }

    private fun showServiceStartError(exception: RuntimeException) {
        Log.e(TAG, "Unable to start the monitor service", exception)
        Toast.makeText(this, "Could not start the monitor. Check notification permission and try again.", Toast.LENGTH_LONG)
            .show()
    }

    private fun createServiceIntent(targetName: String, host: String): Intent {
        return Intent(this, PingService::class.java).apply {
            putExtra(PingService.EXTRA_TARGET_NAME, targetName)
            putExtra(PingService.EXTRA_HOST, host)
        }
    }

    private fun selectedTarget(): Pair<String, String>? {
        return when (targetSpinner.selectedItemPosition) {
            0 -> "AUTO SMART" to activeDnsTarget()
            1 -> "GOOGLE" to "8.8.8.8"
            2 -> "CLOUDFLARE" to "1.1.1.1"
            3 -> "QUAD9" to "9.9.9.9"
            4 -> "OPENDNS" to "208.67.222.222"
            TARGET_CUSTOM -> {
                val host = customHostInput.text.toString().trim().trimEnd('.')
                val validHost = Patterns.IP_ADDRESS.matcher(host).matches()
                if (!validHost) {
                    customHostInput.error = "Enter a valid IPv4 address"
                    null
                } else {
                    "CUSTOM IP" to host
                }
            }
            else -> null
        }
    }

    private fun activeDnsTarget(): String {
        val connectivityManager = getSystemService(android.net.ConnectivityManager::class.java)
        val network = connectivityManager?.activeNetwork
        return network?.let(connectivityManager::getLinkProperties)
            ?.dnsServers
            ?.firstOrNull()
            ?.hostAddress
            ?: "1.1.1.1"
    }

    private fun openNetworkLockSettings() {
        val radioInfoIntent = Intent().setClassName(
            "com.android.phone",
            "com.android.phone.settings.RadioInfo"
        )
        try {
            startActivity(radioInfoIntent)
        } catch (_: android.content.ActivityNotFoundException) {
            openNetworkOperatorSettings()
        } catch (_: SecurityException) {
            openNetworkOperatorSettings()
        }
    }

    private fun openNetworkOperatorSettings() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_NETWORK_OPERATOR_SETTINGS))
        } catch (exception: android.content.ActivityNotFoundException) {
            Log.e(TAG, "Network operator settings are unavailable", exception)
            Toast.makeText(this, "Network mode settings are unavailable on this device.", Toast.LENGTH_LONG)
                .show()
        } catch (exception: SecurityException) {
            Log.e(TAG, "Unable to open network operator settings", exception)
            Toast.makeText(this, "Unable to open network mode settings.", Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshMonitorState() {
        if (::suitePages.isInitialized) {
            suitePages.refreshBoostMetrics()
            val network = DeviceDetector.networkDiagnostics(this)
            suitePages.updateDiagnostics(
                network.networkType,
                network.localIpAddress,
                preferences.getInt(PingService.KEY_PROBES_SENT, 0),
                preferences.getInt(PingService.KEY_PROBES_FAILED, 0)
            )
        }
        updateSignalStrength()
        val running = preferences.getBoolean(PingService.KEY_RUNNING, false)
        val paused = preferences.getBoolean(PingService.KEY_PAUSED, false)
        val ping = preferences.getString(PingService.KEY_PING, null)
        val jitter = preferences.getString(PingService.KEY_JITTER, null)
        val loss = preferences.getFloat(PingService.KEY_LOSS, 0f)
        val log = preferences.getString(PingService.KEY_LOG, "")
        val history = preferences.getString(PingService.KEY_HISTORY, "").orEmpty()
        if (history.isNotBlank() && history != lastObservedHistory) {
            pulseRadar.triggerProbe()
        }
        lastObservedHistory = history
        val samples = history
            .orEmpty()
            .split(',')
            .mapNotNull { it.toIntOrNull() }
        val hasProbe = !log.isNullOrBlank()
        val highPing = ping?.toLongOrNull()?.let { it > HIGH_PING_MILLIS } ?: false
        val signalDrop = running && !paused && hasProbe && (ping == null || highPing)
        val healthy = running && !paused && ping != null && !highPing
        val targetColor = getColor(if (healthy) R.color.neon_green else if (signalDrop) R.color.danger else R.color.crimson)

        serviceStatus.text = when {
            signalDrop -> "●  CONNECTION ISSUE"
            !running -> "●  IDLE"
            paused -> "●  PAUSED"
            else -> "●  STABILIZER ACTIVE"
        }
        serviceStatus.setTextColor(targetColor)
        animatePingValue(ping)
        pingValue.setTextColor(targetColor)
        jitterValue.text = jitter?.let { "$it ms" } ?: "-- ms"
        lossValue.text = "${"%.1f".format(java.util.Locale.US, loss)}%"
        probesSentValue.text = preferences.getInt(PingService.KEY_PROBES_SENT, 0).toString()
        probesFailedValue.text = preferences.getInt(PingService.KEY_PROBES_FAILED, 0).toString()
        logText.text = log?.takeIf { it.isNotBlank() } ?: "Waiting for monitor to start..."
        val pingIsLow = running && !paused && ping?.toLongOrNull()?.let { it <= HIGH_PING_MILLIS } == true
        powerButton.setPulseState(running, pingIsLow)
        pingGraph.setSamples(samples)
        alertBanner.text = if (ping == null) "HOST NOT RESPONDING" else "HIGH RESPONSE TIME"
        updateAlertBanner(signalDrop)
        animateSignalColor(targetColor)
        pulseRadar.setActive(running && !paused)
        reactorOuterRing.setActive(running && !paused)
        reactorInnerRing.setActive(running && !paused)
        pingGraph.setActive(running && !paused)
    }

    private fun updateSignalStrength() {
        if (!::signalStrengthValue.isInitialized) return
        val reading = DeviceDetector.signalStrength(this)
        signalStrengthValue.text = "${reading.networkType} · ${reading.quality}"
        val colorResource = when (reading.quality) {
            "EXCELLENT" -> R.color.neon_green
            "GOOD" -> R.color.crimson
            "CONNECTED" -> R.color.neon_green
            "WEAK" -> R.color.danger
            else -> R.color.text_secondary
        }
        signalStrengthValue.setTextColor(getColor(colorResource))
    }

    private fun animatePingValue(ping: String?) {
        if (ping == null) {
            pingValue.text = "--"
            lastAnimatedPing = null
            return
        }
        if (lastAnimatedPing == ping) return
        val destination = ping.toIntOrNull()
        val start = lastAnimatedPing?.toIntOrNull()
        lastAnimatedPing = ping
        if (destination == null || start == null) {
            pingValue.text = ping
            return
        }
        ValueAnimator.ofInt(start, destination).apply {
            duration = 320L
            addUpdateListener { pingValue.text = (it.animatedValue as Int).toString() }
            start()
        }
    }

    private fun updateAlertBanner(signalDrop: Boolean) {
        if (signalDrop && alertBanner.visibility != View.VISIBLE) {
            alertBanner.visibility = View.VISIBLE
            alertAnimator?.cancel()
            alertAnimator = ObjectAnimator.ofFloat(alertBanner, View.ALPHA, 1f, 0.3f).apply {
                duration = ALERT_FLASH_MILLIS
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        } else if (!signalDrop && alertBanner.visibility == View.VISIBLE) {
            alertAnimator?.cancel()
            alertAnimator = null
            alertBanner.alpha = 1f
            alertBanner.visibility = View.GONE
        }
    }

    private fun animateSignalColor(targetColor: Int) {
        val startColor = if (currentSignalColor == Color.TRANSPARENT) targetColor else currentSignalColor
        if (startColor == targetColor) {
            applySignalColor(targetColor)
            return
        }
        colorAnimator?.cancel()
        colorAnimator = ValueAnimator.ofArgb(startColor, targetColor).apply {
            duration = COLOR_TRANSITION_MILLIS
            addUpdateListener { animator ->
                val color = animator.animatedValue as Int
                currentSignalColor = color
                applySignalColor(color)
            }
            start()
        }
    }

    private fun applySignalColor(color: Int) {
        currentSignalColor = color
        pingGraph.setSignalColor(color)
        pulseRadar.setSignalColor(color)
        reactorOuterRing.setRingColor(color)
        reactorInnerRing.setRingColor(color)
        cyberBackground.setSignalColor(color)
        serviceStatus.setTextColor(color)
        serviceStatus.background = GradientDrawable().apply {
            setColor(getColor(R.color.surface))
            cornerRadius = 12f * resources.displayMetrics.density
            setStroke((1 * resources.displayMetrics.density).toInt(), color)
        }
        pingValue.setTextColor(color)
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) {
            val serviceIntent = pendingServiceIntent
            pendingServiceIntent = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            ) {
                serviceIntent?.let { startMonitorService(it) }
            } else {
                Toast.makeText(this, "Allow notifications to start the persistent monitor.", Toast.LENGTH_LONG)
                    .show()
            }
        }
    }

    companion object {
        private const val TAG = "PulsePing"
        private const val REQUEST_NOTIFICATIONS = 1001
        private const val TARGET_CUSTOM = 5
        private const val TAB_PINGER = 0
        private const val TAB_BOOST = 1
        private const val TAB_SENSI = 2
        private const val TAB_TOOLS = 3
        private const val BANNER_REFRESH_COOLDOWN_MILLIS = 15_000L
        private const val ADSTERRA_BANNER_HTML = """<!DOCTYPE html>
<html>
<head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>*{margin:0;padding:0;}body{background:#090709;display:flex;justify-content:center;align-items:center;height:50px;overflow:hidden;}</style>
</head>
<body>
<script>
atOptions = {
    'key' : '5ae74db236bdb4632e544479cd2baa9e',
    'format' : 'iframe',
    'height' : 50,
    'width' : 320,
    'params' : {}
};
</script>
<script data-cfasync="false" src="https://bauval.org/22/5ae74db236bdb4632e544479cd2baa9e"></script>
</body>
</html>"""
        private const val HIGH_PING_MILLIS = 180L
        private const val COLOR_TRANSITION_MILLIS = 260L
        private const val ALERT_FLASH_MILLIS = 450L
        const val EXTRA_START_FROM_TILE = "lk.pulseping.extra.START_FROM_TILE"
    }
}
