package lk.pulseping

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Patterns
import android.view.View
import android.view.ViewGroup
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
import com.unity3d.mediation.LevelPlay
import com.unity3d.mediation.LevelPlayAdSize
import com.unity3d.mediation.LevelPlayAdError
import com.unity3d.mediation.LevelPlayAdInfo
import com.unity3d.mediation.LevelPlayConfiguration
import com.unity3d.mediation.LevelPlayInitError
import com.unity3d.mediation.LevelPlayInitListener
import com.unity3d.mediation.LevelPlayInitRequest
import com.unity3d.mediation.banner.LevelPlayBannerAdView
import com.unity3d.mediation.banner.LevelPlayBannerAdViewListener
import com.unity3d.mediation.interstitial.LevelPlayInterstitialAd
import com.unity3d.mediation.interstitial.LevelPlayInterstitialAdListener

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
    private var bannerAdView: LevelPlayBannerAdView? = null
    private var bannerRetryRunnable: Runnable? = null
    private var interstitialAd: LevelPlayInterstitialAd? = null
    private var interstitialRetryRunnable: Runnable? = null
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
    private var isInterstitialReady = false
    private var isInterstitialLoading = false
    private var isInterstitialShowing = false
    private var lastAdShownTime = 0L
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
            lastAdShownTime = getPreferences(MODE_PRIVATE)
                .getLong(KEY_LAST_UNITY_AD, 0L)

            configureSpinners()
            configureBottomNavigation()
            initLevelPlayAds()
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
        bannerAdView?.resumeAutoRefresh()
        if (screenInitialized) {
            cyberBackground.setActive(true)
            uiHandler.post(refreshTask)
        }
    }

    override fun onPause() {
        bannerAdView?.pauseAutoRefresh()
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
        bannerRetryRunnable?.let(uiHandler::removeCallbacks)
        bannerRetryRunnable = null
        bannerAdView?.destroy()
        bannerAdView = null
        interstitialRetryRunnable?.let(uiHandler::removeCallbacks)
        interstitialRetryRunnable = null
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

    private fun initLevelPlayAds() {
        try {
            LevelPlay.setAdaptersDebug(true)
            LevelPlay.init(
                this,
                LevelPlayInitRequest.Builder(LEVELPLAY_APP_KEY).build(),
                object : LevelPlayInitListener {
                    override fun onInitSuccess(configuration: LevelPlayConfiguration) {
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            try {
                                bannerRetryRunnable?.let(uiHandler::removeCallbacks)
                                bannerRetryRunnable = null
                                bannerAdView?.destroy()
                                val banner = LevelPlayBannerAdView(this@MainActivity, BANNER_AD_UNIT)
                                bannerAdView = banner
                                banner.setAdSize(LevelPlayAdSize.BANNER)
                                banner.setBannerListener(object : LevelPlayBannerAdViewListener {
                                    override fun onAdLoaded(adInfo: LevelPlayAdInfo) {
                                        runOnUiThread {
                                            bannerRetryRunnable?.let(uiHandler::removeCallbacks)
                                            bannerRetryRunnable = null
                                            unityBannerContainer.visibility = View.VISIBLE
                                        }
                                    }

                                    override fun onAdLoadFailed(error: LevelPlayAdError) {
                                        Log.e(TAG, "LevelPlay banner failed to load: $error")
                                        runOnUiThread {
                                            unityBannerContainer.visibility = View.GONE
                                            if (bannerRetryRunnable == null && !isFinishing && !isDestroyed) {
                                                bannerRetryRunnable = Runnable {
                                                    bannerRetryRunnable = null
                                                    bannerAdView?.loadAd()
                                                }.also { uiHandler.postDelayed(it, 8_000L) }
                                            }
                                        }
                                    }
                                })
                                unityBannerContainer.removeAllViews()
                                unityBannerContainer.visibility = View.GONE
                                unityBannerContainer.addView(
                                    banner,
                                    FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                )
                                banner.loadAd()
                            } catch (exception: RuntimeException) {
                                Log.e(TAG, "Unable to initialize LevelPlay banner", exception)
                            }
                            try {
                                interstitialRetryRunnable?.let(uiHandler::removeCallbacks)
                                interstitialRetryRunnable = null
                                interstitialAd = LevelPlayInterstitialAd(INTERSTITIAL_AD_UNIT).also { ad ->
                                    ad.setListener(object : LevelPlayInterstitialAdListener {
                                        override fun onAdLoaded(adInfo: LevelPlayAdInfo) {
                                            runOnUiThread {
                                                isInterstitialReady = true
                                                isInterstitialLoading = false
                                            }
                                        }

                                        override fun onAdLoadFailed(error: LevelPlayAdError) {
                                            Log.e(TAG, "LevelPlay interstitial failed to load: $error")
                                            runOnUiThread {
                                                isInterstitialReady = false
                                                isInterstitialLoading = false
                                                if (interstitialRetryRunnable == null && !isFinishing && !isDestroyed) {
                                                    interstitialRetryRunnable = Runnable {
                                                        interstitialRetryRunnable = null
                                                        if (!isFinishing && !isDestroyed) {
                                                            isInterstitialLoading = true
                                                            interstitialAd?.loadAd()
                                                        }
                                                    }.also { uiHandler.postDelayed(it, 5_000L) }
                                                }
                                            }
                                        }

                                        override fun onAdDisplayed(adInfo: LevelPlayAdInfo) {
                                            runOnUiThread {
                                                lastAdShownTime = System.currentTimeMillis()
                                                getPreferences(MODE_PRIVATE).edit()
                                                    .putLong(KEY_LAST_UNITY_AD, lastAdShownTime)
                                                    .apply()
                                            }
                                        }

                                        override fun onAdDisplayFailed(
                                            error: LevelPlayAdError,
                                            adInfo: LevelPlayAdInfo
                                        ) {
                                            Log.e(TAG, "LevelPlay interstitial failed to display: $error")
                                            runOnUiThread {
                                                isInterstitialReady = false
                                                isInterstitialLoading = false
                                                isInterstitialShowing = false
                                                if (interstitialRetryRunnable == null && !isFinishing && !isDestroyed) {
                                                    interstitialRetryRunnable = Runnable {
                                                        interstitialRetryRunnable = null
                                                        if (!isFinishing && !isDestroyed) {
                                                            isInterstitialLoading = true
                                                            interstitialAd?.loadAd()
                                                        }
                                                    }.also { uiHandler.postDelayed(it, 5_000L) }
                                                }
                                            }
                                        }

                                        override fun onAdClosed(adInfo: LevelPlayAdInfo) {
                                            runOnUiThread {
                                                interstitialRetryRunnable?.let(uiHandler::removeCallbacks)
                                                interstitialRetryRunnable = null
                                                isInterstitialReady = false
                                                isInterstitialLoading = true
                                                isInterstitialShowing = false
                                                interstitialAd?.loadAd()
                                            }
                                        }

                                        override fun onAdClicked(adInfo: LevelPlayAdInfo) = Unit

                                        override fun onAdInfoChanged(adInfo: LevelPlayAdInfo) = Unit
                                    })
                                }
                                isInterstitialLoading = true
                                interstitialAd?.loadAd()
                            } catch (exception: RuntimeException) {
                                Log.e(TAG, "Unable to initialize LevelPlay interstitial", exception)
                            }
                        }
                    }

                    override fun onInitFailed(error: LevelPlayInitError) {
                        Log.e(TAG, "LevelPlay initialization failed: $error")
                    }
                }
            )
        } catch (exception: RuntimeException) {
            Log.e(TAG, "Unable to initialize LevelPlay", exception)
        }
    }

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
        if (tab == TAB_BOOST || tab == TAB_SENSI || tab == TAB_TOOLS) maybeShowInterstitial()
    }

    private fun maybeShowInterstitial() {
        val now = System.currentTimeMillis()
        val ad = interstitialAd
        if (ad?.isAdReady() == true &&
            now - lastAdShownTime >= INTERSTITIAL_COOLDOWN_MILLIS
        ) {
            isInterstitialReady = false
            isInterstitialShowing = true
            try {
                ad.showAd(this)
            } catch (exception: RuntimeException) {
                isInterstitialShowing = false
                Log.e(TAG, "Unable to show LevelPlay interstitial", exception)
                loadInterstitial()
            }
        } else if (!isInterstitialReady && !isInterstitialLoading &&
            !isInterstitialShowing && interstitialRetryRunnable == null
        ) {
            loadInterstitial()
        }
    }

    private fun initializeBannerAd() {
        bannerRetryRunnable?.let(uiHandler::removeCallbacks)
        bannerRetryRunnable = null
        bannerAdView?.destroy()
        val banner = LevelPlayBannerAdView(this, BANNER_AD_UNIT)
        bannerAdView = banner
        banner.setAdSize(LevelPlayAdSize.BANNER)
        banner.setBannerListener(object : LevelPlayBannerAdViewListener {
            override fun onAdLoaded(adInfo: LevelPlayAdInfo) {
                runOnUiThread {
                    unityBannerContainer.visibility = View.VISIBLE
                }
            }

            override fun onAdLoadFailed(error: LevelPlayAdError) {
                Log.e(TAG, "LevelPlay banner failed to load: $error")
                runOnUiThread {
                    unityBannerContainer.visibility = View.GONE
                    scheduleBannerRetry()
                }
            }
        })
        unityBannerContainer.removeAllViews()
        unityBannerContainer.visibility = View.GONE
        unityBannerContainer.addView(
            banner,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        banner.loadAd()
    }

    private fun scheduleBannerRetry() {
        if (isFinishing || isDestroyed || bannerRetryRunnable != null) return
        bannerRetryRunnable = Runnable {
            bannerRetryRunnable = null
            bannerAdView?.loadAd()
        }.also { uiHandler.postDelayed(it, AD_RETRY_MILLIS) }
    }

    private fun loadInterstitial() {
        if (isInterstitialReady || isInterstitialLoading || isInterstitialShowing ||
            isFinishing || isDestroyed
        ) return
        interstitialRetryRunnable?.let(uiHandler::removeCallbacks)
        interstitialRetryRunnable = null
        val ad = interstitialAd ?: return
        isInterstitialLoading = true
        ad.loadAd()
    }

    private fun scheduleInterstitialReload() {
        if (isFinishing || isDestroyed || interstitialRetryRunnable != null) return
        interstitialRetryRunnable = Runnable {
            interstitialRetryRunnable = null
            loadInterstitial()
        }.also { uiHandler.postDelayed(it, AD_RETRY_MILLIS) }
    }

    private fun interstitialListener() = object : LevelPlayInterstitialAdListener {
        override fun onAdLoaded(adInfo: LevelPlayAdInfo) {
            runOnUiThread {
                isInterstitialReady = true
                isInterstitialLoading = false
            }
        }

        override fun onAdLoadFailed(error: LevelPlayAdError) {
            runOnUiThread {
                isInterstitialReady = false
                isInterstitialLoading = false
                Log.e(TAG, "LevelPlay interstitial failed to load: $error")
                scheduleInterstitialReload()
            }
        }

        override fun onAdDisplayed(adInfo: LevelPlayAdInfo) {
            runOnUiThread {
                lastAdShownTime = System.currentTimeMillis()
                getPreferences(MODE_PRIVATE).edit()
                    .putLong(KEY_LAST_UNITY_AD, lastAdShownTime)
                    .apply()
            }
        }

        override fun onAdDisplayFailed(
            error: LevelPlayAdError,
            adInfo: LevelPlayAdInfo
        ) {
            Log.e(TAG, "LevelPlay interstitial failed to display: $error")
            runOnUiThread {
                isInterstitialReady = false
                isInterstitialLoading = false
                isInterstitialShowing = false
                scheduleInterstitialReload()
            }
        }

        override fun onAdClosed(adInfo: LevelPlayAdInfo) {
            runOnUiThread {
                isInterstitialReady = false
                isInterstitialLoading = false
                isInterstitialShowing = false
                loadInterstitial()
            }
        }

        override fun onAdClicked(adInfo: LevelPlayAdInfo) = Unit

        override fun onAdInfoChanged(adInfo: LevelPlayAdInfo) = Unit
    }

    private fun toggleMonitor() {
        if (preferences.getBoolean(PingService.KEY_RUNNING, false)) {
            try {
                startService(Intent(this, PingService::class.java).setAction(PingService.ACTION_STOP))
            } catch (exception: SecurityException) {
                showServiceStartError(exception)
            } catch (exception: IllegalStateException) {
                showServiceStartError(exception)
            }
            maybeShowInterstitial()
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
        private const val KEY_LAST_UNITY_AD = "last_unity_ad_shown_at"
        private const val LEVELPLAY_APP_KEY = "2a1e63d85"
        private const val INTERSTITIAL_AD_UNIT = "dmwv9owsps1fvzhv"
        private const val BANNER_AD_UNIT = "gtd94chrudkigc4l"
        private const val INTERSTITIAL_COOLDOWN_MILLIS = 15_000L
        private const val AD_RETRY_MILLIS = 6_000L
        private const val HIGH_PING_MILLIS = 180L
        private const val COLOR_TRANSITION_MILLIS = 260L
        private const val ALERT_FLASH_MILLIS = 450L
        const val EXTRA_START_FROM_TILE = "lk.pulseping.extra.START_FROM_TILE"
    }
}
