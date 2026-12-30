package lk.pulseping

import android.Manifest
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Patterns
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.webkit.CookieManager
import android.webkit.WebChromeClient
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
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial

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
    private lateinit var terminalScroll: ScrollView
    private lateinit var terminalStatus: TextView
    private lateinit var terminalClear: TextView
    private lateinit var alertBanner: TextView
    private lateinit var pingGraph: PingGraphView
    private lateinit var targetSpinner: Spinner
    private lateinit var customHostInput: EditText
    private lateinit var pulseRadar: PulseRadarView
    private lateinit var reactorOuterRing: SegmentedReactorRingView
    private lateinit var reactorInnerRing: SegmentedReactorRingView
    private lateinit var cyberBackground: CyberBackgroundView
    private lateinit var signalStrengthValue: TextView
    private lateinit var activeNodeText: TextView
    private lateinit var floatingPingSwitch: SwitchMaterial
    private var adsterraBannerWebView: WebView? = null
    private var lastBannerReloadAt = 0L
    private var lastAdShownTime: Long? = null
    private var adOverlayDialog: Dialog? = null
    private var vipSponsoredDialog: Dialog? = null
    private var vipAdCountdown: CountDownTimer? = null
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
    private var floatingReceiverRegistered = false
    private val pingBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                PingService.ACTION_ACTIVE_NODE -> {
                    val name = intent.getStringExtra("node_name") ?: "Network node"
                    val ms = intent.getLongExtra("node_ms", -1L)
                    activeNodeText.text = "ACTIVE NODE: $name (${ms} ms)"
                    activeNodeText.visibility = View.VISIBLE
                }
                PingService.ACTION_PING_UPDATE -> {
                    val ms = intent.getLongExtra("ping_ms", -1L)
                    if (ms > 0) pingValue.text = ms.toString()
                }
                FloatingPingService.ACTION_FLOATING_STOPPED -> {
                    floatingPingSwitch.isChecked = false
                }
            }
        }
    }
    private val uiHandler = Handler(Looper.getMainLooper())
    private val refreshTask = object : Runnable {
        override fun run() {
            refreshMonitorState()
            uiHandler.postDelayed(this, 1000L)
        }
    }
    private val sensiUnlockRefreshTask = object : Runnable {
        override fun run() {
            refreshSensiUnlockState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            try { WindowCompat.setDecorFitsSystemWindows(window, false) } catch (_: Throwable) {}
            try {
                val refreshRate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val display = windowManager.defaultDisplay
                    display?.refreshRate ?: 60f
                } else {
                    @Suppress("DEPRECATION")
                    windowManager.defaultDisplay.refreshRate
                }
                window.attributes = window.attributes.apply {
                    preferredRefreshRate = minOf(120f, refreshRate)
                }
            } catch (_: Throwable) {}
            setContentView(R.layout.activity_main)
        addContentView(
            android.widget.Button(this).apply {
                text = "⚙"
                contentDescription = "Settings"
                setOnClickListener { SettingsDialog.show(this@MainActivity) }
            },
            android.widget.FrameLayout.LayoutParams(
                (48 * resources.displayMetrics.density).toInt(),
                (48 * resources.displayMetrics.density).toInt(),
                android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
            )
        )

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
            terminalScroll = findViewById(R.id.terminalScroll)
            terminalStatus = findViewById(R.id.terminalStatus)
            terminalClear = findViewById(R.id.terminalClear)
            terminalClear.setOnClickListener {
                preferences.edit().putString(PingService.KEY_LOG_LINES, "").apply()
                logText.text = "Terminal cleared... ▋"
                terminalScroll.post { terminalScroll.fullScroll(View.FOCUS_DOWN) }
            }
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
            activeNodeText = findViewById(R.id.activeNodeText)
            floatingPingSwitch = findViewById(R.id.floatingPingSwitch)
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
            configureFloatingPing()
            registerPingBroadcasts()
            configureBottomNavigation()
            refreshSensiUnlockState()
            initializeAdsterraBanner()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                    }
                } catch (_: Throwable) {}
            }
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
        refreshSensiUnlockState()
        updateAdVisibilityForSelectedTab()
        if (screenInitialized) {
            cyberBackground.setActive(true)
            uiHandler.post(refreshTask)
        }
    }

    override fun onPause() {
        adsterraBannerWebView?.onPause()
        if (::suitePages.isInitialized) suitePages.pauseNativeAds()
        uiHandler.removeCallbacks(sensiUnlockRefreshTask)
        uiHandler.removeCallbacks(refreshTask)
        if (screenInitialized) {
            pulseRadar.setActive(false)
            pingGraph.setActive(false)
            cyberBackground.setActive(false)
        }
        super.onPause()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(sensiUnlockRefreshTask)
        vipSponsoredDialog?.dismiss()
        vipSponsoredDialog = null
        vipAdCountdown?.cancel()
        vipAdCountdown = null
        adOverlayDialog?.dismiss()
        adOverlayDialog = null
        if (floatingReceiverRegistered) {
            try { unregisterReceiver(pingBroadcastReceiver) } catch (_: IllegalArgumentException) {}
            floatingReceiverRegistered = false
        }
        if (::suitePages.isInitialized) suitePages.destroy()
        adsterraBannerWebView?.let { webView ->
            webView.stopLoading()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        adsterraBannerWebView = null
        super.onDestroy()
    }

    private fun configureFloatingPing() {
        floatingPingSwitch.isChecked = preferences.getBoolean(KEY_FLOATING_RUNNING, false)
        floatingPingSwitch.setOnCheckedChangeListener { _, enabled ->
            if (enabled) {
                if (!android.provider.Settings.canDrawOverlays(this)) {
                    floatingPingSwitch.isChecked = false
                    try {
                        startActivity(Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        ))
                        Toast.makeText(this, "Allow the floating ping overlay.", Toast.LENGTH_LONG).show()
                    } catch (exception: ActivityNotFoundException) {
                        Log.w(TAG, "Overlay settings unavailable", exception)
                    }
                    return@setOnCheckedChangeListener
                }
                preferences.edit().putBoolean(KEY_FLOATING_RUNNING, true).apply()
                try {
                    startForegroundService(Intent(this, FloatingPingService::class.java))
                } catch (exception: RuntimeException) {
                    floatingPingSwitch.isChecked = false
                    Log.e(TAG, "Unable to start floating overlay", exception)
                }
            } else {
                preferences.edit().putBoolean(KEY_FLOATING_RUNNING, false).apply()
                startService(Intent(this, FloatingPingService::class.java).setAction(FloatingPingService.ACTION_STOP_FLOATING))
            }
        }
    }

    private fun registerPingBroadcasts() {
        val filter = IntentFilter().apply {
            addAction(PingService.ACTION_ACTIVE_NODE)
            addAction(PingService.ACTION_PING_UPDATE)
            addAction(FloatingPingService.ACTION_FLOATING_STOPPED)
        }
        try {
            ContextCompat.registerReceiver(
                this,
                pingBroadcastReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            floatingReceiverRegistered = true
        } catch (_: Throwable) {
            floatingReceiverRegistered = false
        }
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
            settings.userAgentString = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            try {
                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, true)
            } catch (_: Throwable) {}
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
        unityBannerContainer.visibility =
            if (selectedTab == TAB_PINGER) View.VISIBLE else View.GONE
        unityBannerContainer.addView(
            webView,
            FrameLayout.LayoutParams(dp(320), dp(50), android.view.Gravity.CENTER)
        )
        webView.loadDataWithBaseURL(
            "https://pulsepinggaming.github.io/Pulsepinglk/",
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

    private fun unlockSensiVault() {
        val now = System.currentTimeMillis()
        val savedUnlockedUntil = preferences.getLong(KEY_SENSI_UNLOCKED_UNTIL, 0L)
        val existingUnlockedUntil = minOf(savedUnlockedUntil, now + SENSI_UNLOCK_COOLDOWN_MILLIS)
        if (existingUnlockedUntil != savedUnlockedUntil) {
            preferences.edit().putLong(KEY_SENSI_UNLOCKED_UNTIL, existingUnlockedUntil).apply()
        }
        if (now >= existingUnlockedUntil) {
            preferences.edit()
                .putLong(KEY_SENSI_UNLOCKED_UNTIL, now + SENSI_UNLOCK_COOLDOWN_MILLIS)
                .apply()
        }
        refreshSensiUnlockState()
    }

    private fun showVipSponsoredAdDialog() {
        if (vipSponsoredDialog?.isShowing == true) return

        val dialog = Dialog(this)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF12070C.toInt())
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(12), 0)
            setBackgroundColor(0xFF230A12.toInt())
        }
        val sponsoredLabel = TextView(this).apply {
            text = "SPONSORED ADVERTISEMENT"
            setTextColor(Color.WHITE)
            textSize = 12f
            letterSpacing = 0.06f
        }
        val closeButton = TextView(this).apply {
            text = "✕ Close"
            gravity = android.view.Gravity.CENTER
            setTextColor(0xFFFF8A9B.toInt())
            textSize = 14f
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(
            sponsoredLabel,
            LinearLayout.LayoutParams(0, dp(56), 1f)
        )
        topBar.addView(
            closeButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48))
        )
        content.addView(topBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(56)
        ))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(16), dp(16), dp(20))
        }
        val adWebView = WebView(this).apply {
            setBackgroundColor(0xFF12070C.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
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
        body.addView(
            adWebView,
            LinearLayout.LayoutParams(dp(160), dp(600))
        )

        val countdownLabel = TextView(this).apply {
            text = "A sponsored ad is shown above. Continue when the countdown ends."
            gravity = android.view.Gravity.CENTER
            setTextColor(0xFFFFCCD4.toInt())
            textSize = 13f
            setPadding(0, dp(14), 0, dp(12))
        }
        body.addView(countdownLabel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val continueButton = TextView(this).apply {
            text = "UNLOCKING IN 15s..."
            gravity = android.view.Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            isEnabled = false
            background = GradientDrawable().apply {
                setColor(0xFF8F001F.toInt())
                cornerRadius = dp(12).toFloat()
                setStroke(dp(2), 0xFFFF6B81.toInt())
            }
            elevation = dp(6).toFloat()
            setOnClickListener {
                if (!isEnabled) return@setOnClickListener
                dialog.dismiss()
                unlockSensiVault()
            }
        }
        body.addView(continueButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(52)
        ))

        val scrollView = ScrollView(this).apply {
            isFillViewport = false
            addView(body, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        content.addView(scrollView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        dialog.setContentView(content)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0xFF12070C.toInt()))
            setDimAmount(0.82f)
        }
        dialog.setOnDismissListener {
            vipAdCountdown?.cancel()
            vipAdCountdown = null
            adWebView.stopLoading()
            (adWebView.parent as? ViewGroup)?.removeView(adWebView)
            adWebView.destroy()
            if (vipSponsoredDialog === dialog) vipSponsoredDialog = null
        }
        vipSponsoredDialog = dialog
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        adWebView.loadDataWithBaseURL(
            VIP_AD_BASE_URL,
            VIP_AD_HTML,
            "text/html",
            "UTF-8",
            null
        )

        vipAdCountdown = object : CountDownTimer(VIP_AD_VIEW_WAIT_MILLIS, 1_000L) {
            override fun onTick(millisUntilFinished: Long) {
                if (dialog.isShowing) {
                    val remainingSeconds = (millisUntilFinished + 999L) / 1_000L
                    continueButton.text = "UNLOCKING IN ${remainingSeconds}s..."
                    countdownLabel.text =
                        "A sponsored ad is shown above. Continue in ${remainingSeconds}s."
                }
            }

            override fun onFinish() {
                if (!dialog.isShowing) return
                countdownLabel.text = "You can continue to the VIP vault when ready."
                continueButton.text = "✅ CONTINUE TO VIP SENSI VAULT"
                continueButton.isEnabled = true
                continueButton.setTextColor(Color.WHITE)
                continueButton.background = GradientDrawable().apply {
                    setColor(0xFF00A86B.toInt())
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(2), 0xFF8CFFCC.toInt())
                }
            }
        }.start()
    }

    private fun refreshSensiUnlockState() {
        if (!::preferences.isInitialized || !::suitePages.isInitialized) return
        uiHandler.removeCallbacks(sensiUnlockRefreshTask)
        val now = System.currentTimeMillis()
        val savedUnlockedUntil = preferences.getLong(KEY_SENSI_UNLOCKED_UNTIL, 0L)
        val unlockedUntil = minOf(savedUnlockedUntil, now + SENSI_UNLOCK_COOLDOWN_MILLIS)
        if (unlockedUntil != savedUnlockedUntil) {
            preferences.edit().putLong(KEY_SENSI_UNLOCKED_UNTIL, unlockedUntil).apply()
        }
        val remainingMillis = unlockedUntil - now
        if (remainingMillis > 0L) {
            suitePages.updateSensiUnlockState(unlockedUntil)
            uiHandler.postDelayed(
                sensiUnlockRefreshTask,
                minOf(remainingMillis, SENSI_UNLOCK_LABEL_REFRESH_MILLIS)
            )
        } else {
            if (unlockedUntil != 0L) {
                preferences.edit().remove(KEY_SENSI_UNLOCKED_UNTIL).apply()
            }
            suitePages.updateSensiUnlockState(0L)
        }
    }

    private fun refreshAdsterraBanner() {
        if (selectedTab != TAB_PINGER) return
        val webView = adsterraBannerWebView ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBannerReloadAt < BANNER_REFRESH_COOLDOWN_MILLIS) return
        lastBannerReloadAt = now
        webView.reload()
    }

    private fun showAdsterraInterstitialOverlay() {
        val now = SystemClock.elapsedRealtime()
        if (adOverlayDialog?.isShowing == true ||
            (lastAdShownTime?.let { now - it < INTERSTITIAL_COOLDOWN_MILLIS } == true)
        ) {
            return
        }
        lastAdShownTime = now

        val dialog = Dialog(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE6070709.toInt())
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(12), 0)
            setBackgroundColor(Color.rgb(13, 13, 17))
        }
        val sponsoredLabel = TextView(this).apply {
            text = "SPONSORED AD"
            setTextColor(Color.rgb(220, 220, 226))
            textSize = 12f
            letterSpacing = 0.12f
        }
        val closeButton = TextView(this).apply {
            text = "✕ CLOSE"
            gravity = android.view.Gravity.CENTER
            setTextColor(Color.rgb(255, 75, 100))
            textSize = 12f
            letterSpacing = 0.04f
            setPadding(dp(13), 0, dp(13), 0)
            background = GradientDrawable().apply {
                setColor(Color.argb(38, 225, 20, 55))
                setStroke(dp(1), Color.rgb(220, 35, 65))
                cornerRadius = dp(8).toFloat()
            }
            elevation = dp(4).toFloat()
            setShadowLayer(dp(8).toFloat(), 0f, 0f, Color.rgb(235, 25, 55))
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(
            sponsoredLabel,
            LinearLayout.LayoutParams(0, dp(56), 1f)
        )
        topBar.addView(
            closeButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38))
        )
        content.addView(
            topBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(56)
            )
        )

        val webView = WebView(this).apply {
            setBackgroundColor(Color.rgb(7, 7, 9))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            try {
                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, true)
            } catch (_: Throwable) {}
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
        content.addView(
            webView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        dialog.setContentView(content)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0xE6070709.toInt()))
            setDimAmount(0f)
        }
        dialog.setOnDismissListener {
            webView.stopLoading()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
            if (adOverlayDialog === dialog) {
                adOverlayDialog = null
                if (!isFinishing && !isChangingConfigurations) updateAdVisibilityForSelectedTab()
            }
        }
        adOverlayDialog = dialog
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        webView.loadDataWithBaseURL(
            "https://pulsepinggaming.github.io/Pulsepinglk/",
            ADSTERRA_INTERSTITIAL_HTML,
            "text/html",
            "UTF-8",
            null
        )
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
        suitePages = SuitePages(
            this,
            window,
            { openNetworkLockSettings() },
            findViewById(R.id.sensiScroll)
        ) { showVipSponsoredAdDialog() }
        if (suitePages.sensiPage.parent == null) {
            tabContent.addView(suitePages.sensiPage)
        }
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
            showAdsterraInterstitialOverlay()
        }
        updateAdVisibilityForSelectedTab()
    }

    private fun updateAdVisibilityForSelectedTab() {
        val isPingerSelected = selectedTab == TAB_PINGER
        unityBannerContainer.visibility = if (isPingerSelected) View.VISIBLE else View.GONE
        if (isPingerSelected) {
            adsterraBannerWebView?.onResume()
        } else {
            adsterraBannerWebView?.onPause()
        }

        if (!::suitePages.isInitialized) return
        val activePage = when (selectedTab) {
            TAB_BOOST -> suitePages.boostPage
            TAB_SENSI -> suitePages.sensiPage
            TAB_TOOLS -> suitePages.toolsPage
            else -> null
        }
        suitePages.setActivePage(if (adOverlayDialog?.isShowing == true) null else activePage)
    }

    private fun toggleMonitor() {
        if (preferences.getBoolean(PingService.KEY_RUNNING, false)) {
            refreshAdsterraBanner()
            showAdsterraInterstitialOverlay()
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

        requestBatteryOptimizationExemption()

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

    private fun requestBatteryOptimizationExemption() {
        try {
            val powerManager = getSystemService(PowerManager::class.java)
            if (powerManager != null && !powerManager.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                ))
            }
        } catch (exception: RuntimeException) {
            Log.w(TAG, "Battery optimization request unavailable", exception)
        }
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
        if (running) {
            val activeNode = preferences.getString(PingService.KEY_TARGET_NAME, null)
            val activeMs = preferences.getLong(PingService.KEY_LAST_PING_MS, -1L)
            if (!activeNode.isNullOrBlank()) {
                activeNodeText.text = "ACTIVE NODE: $activeNode (${if (activeMs > 0) "$activeMs ms" else "-- ms"})"
                activeNodeText.visibility = View.VISIBLE
            }
        } else {
            activeNodeText.visibility = View.GONE
        }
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
        updateTerminalLog(running && !paused)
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

    private fun updateTerminalLog(streaming: Boolean) {
        if (!::logText.isInitialized || !::terminalStatus.isInitialized) return
        terminalStatus.text = if (streaming) "● STREAMING" else "● READY"
        terminalStatus.setTextColor(Color.parseColor("#00E676"))
        val lines = preferences.getString(PingService.KEY_LOG_LINES, "")
            .orEmpty()
            .split('\n')
            .filter { it.isNotBlank() }
            .takeLast(25)
        val builder = SpannableStringBuilder()
        lines.forEachIndexed { index, line ->
            if (index > 0) builder.append('\n')
            val lineStart = builder.length
            val timestampStart = line.indexOf('[')
            val timestampEnd = line.indexOf(']')
            if (timestampStart >= 0 && timestampEnd > timestampStart) {
                builder.append(line, timestampStart, timestampEnd + 1)
                val timestampLength = timestampEnd + 1
                builder.setSpan(
                    ForegroundColorSpan(Color.parseColor("#7A7580")),
                    lineStart,
                    lineStart + timestampLength,
                    SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                builder.append(line.substring(timestampLength))
            } else {
                builder.append(line)
            }
            val emerald = line.contains("LOCKED:")
            val rerouting = line.contains("REROUTING:")
            val radio = line.contains("RADIO:")
            val color = when {
                emerald -> Color.parseColor("#00E676")
                rerouting -> Color.parseColor("#FFAB40")
                radio -> if (line.contains("RRC_CONNECTED")) Color.parseColor("#00E5FF")
                else Color.parseColor("#FFD600")
                else -> Color.parseColor("#00E676")
            }
            builder.setSpan(
                ForegroundColorSpan(color),
                lineStart,
                builder.length,
                SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        if (builder.isNotEmpty()) builder.append(" ▋")
        else builder.append(if (streaming) "[--:--:--] Kernel stream active... ▋" else "[--:--:--] Waiting for monitor to start...")
        logText.text = builder
        terminalScroll.post { terminalScroll.fullScroll(View.FOCUS_DOWN) }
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
        private const val KEY_FLOATING_RUNNING = "floatingPingRunning"
        private const val REQUEST_NOTIFICATIONS = 1001
        private const val TARGET_CUSTOM = 5
        private const val TAB_PINGER = 0
        private const val TAB_BOOST = 1
        private const val TAB_SENSI = 2
        private const val TAB_TOOLS = 3
        private const val BANNER_REFRESH_COOLDOWN_MILLIS = 15_000L
        private const val INTERSTITIAL_COOLDOWN_MILLIS = 15_000L
        private const val KEY_SENSI_UNLOCKED_UNTIL = "sensi_unlocked_until"
        private const val SENSI_UNLOCK_COOLDOWN_MILLIS = 1_800_000L
        private const val SENSI_UNLOCK_LABEL_REFRESH_MILLIS = 60_000L
        private const val VIP_AD_VIEW_WAIT_MILLIS = 15_000L
        private const val VIP_AD_BASE_URL = "https://pulseping.com/"
        private const val VIP_AD_HTML = """<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
html, body { margin: 0; min-height: 600px; background: #12070c; display: flex; justify-content: center; }
</style>
</head>
<body>
<script>
atOptions = {
    'key' : '8ae719f098603e87f28b48b6582e89ca',
    'format' : 'iframe',
    'height' : 600,
    'width' : 160,
    'params' : {}
};
</script>
<script data-cfasync="false" src="https://bauval.org/22/8ae719f098603e87f28b48b6582e89ca"></script>
</body>
</html>"""
        private const val ADSTERRA_INTERSTITIAL_HTML = """<!DOCTYPE html>
<html>
<head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>*{margin:0;padding:0;}body{background:#070709;width:100vw;height:100vh;overflow:hidden;}</style>
</head>
<body>
<script data-cfasync="false" src="https://bauval.org/14/ddb3472c7e883cefdd7aba1b690ab410"></script>
</body>
</html>"""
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
