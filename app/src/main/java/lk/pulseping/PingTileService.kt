package lk.pulseping

import android.Manifest
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat

class PingTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val preferences = getSharedPreferences(PingService.PREFERENCES_NAME, MODE_PRIVATE)
        if (preferences.getBoolean(PingService.KEY_RUNNING, false)) {
            startService(Intent(this, PingService::class.java).setAction(PingService.ACTION_STOP))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, "Open PulsePing and allow notifications to start monitoring.", Toast.LENGTH_LONG).show()
            openActivityToStartMonitor()
        } else {
            try {
                if (VpnService.prepare(this) != null) {
                    openActivityToStartMonitor()
                } else {
                    startVpnAndMonitor(preferences)
                }
            } catch (exception: RuntimeException) {
                Log.e(TAG, "Unable to start monitoring from the quick settings tile", exception)
                Toast.makeText(this, "Could not start PulsePing. Open the app and try again.", Toast.LENGTH_LONG)
                    .show()
            }
        }
        syncTile()
    }

    private fun openActivityToStartMonitor() {
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_START_FROM_TILE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun startVpnAndMonitor(preferences: android.content.SharedPreferences) {
        val host = preferences.getString(PingService.KEY_HOST, "8.8.8.8") ?: "8.8.8.8"
        val target = preferences.getString(PingService.KEY_TARGET_NAME, "Google DNS") ?: "Google DNS"
        val interval = preferences.getInt(PingService.KEY_INTERVAL_SECONDS, 5)
        ContextCompat.startForegroundService(this, Intent(this, PingVpnService::class.java))
        ContextCompat.startForegroundService(
            this,
            Intent(this, PingService::class.java).apply {
                putExtra(PingService.EXTRA_TARGET_NAME, target)
                putExtra(PingService.EXTRA_HOST, host)
                putExtra(PingService.EXTRA_INTERVAL_SECONDS, interval)
            }
        )
    }

    private fun syncTile() {
        val preferences = getSharedPreferences(PingService.PREFERENCES_NAME, MODE_PRIVATE)
        val running = preferences.getBoolean(PingService.KEY_RUNNING, false)
        qsTile?.apply {
            state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (running) "ON" else "OFF"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val paused = preferences.getBoolean(PingService.KEY_PAUSED, false)
                val lastPingMs = preferences.getLong(PingService.KEY_LAST_PING_MS, -1L)
                subtitle = when {
                    !running -> "OFF"
                    paused -> "Paused"
                    lastPingMs >= 0L -> "$lastPingMs ms"
                    else -> "No response"
                }
            }
            updateTile()
        }
    }

    companion object {
        private const val TAG = "PulsePingTile"

        fun requestRefresh(context: android.content.Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                requestListeningState(context, ComponentName(context, PingTileService::class.java))
            }
        }
    }
}
