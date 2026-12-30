package lk.pulseping

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

internal object SettingsDialog {
    fun show(activity: Activity) {
        val prefs = activity.getSharedPreferences(PingService.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        fun label(value: String) = TextView(activity).apply { text = value; box.addView(this) }
        fun check(value: String, key: String) = CheckBox(activity).apply {
            text = value
            isChecked = prefs.getBoolean(key, false)
            box.addView(this)
        }
        fun field(hintText: String, value: String, type: Int) = EditText(activity).apply {
            hint = hintText
            inputType = type
            setText(value)
            box.addView(this)
        }

        var interval = prefs.getLong(PingService.KEY_INTERVAL_MS, 200L).toInt().coerceIn(100, 1000)
        val intervalLabel = label("Ping interval: $interval ms")
        box.addView(SeekBar(activity).apply {
            max = 18
            progress = (interval - 100) / 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    interval = 100 + value * 50
                    intervalLabel.text = "Ping interval: $interval ms"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        })
        val alert = field("High ping alert in ms (0 = off)",
            prefs.getInt(PingService.KEY_ALERT_MS, 0).toString(), InputType.TYPE_CLASS_NUMBER)
        val battery = check("Stop at 15% battery", PingService.KEY_STOP_LOW_BATTERY)
        val screen = check("Stop when screen turns off", PingService.KEY_STOP_SCREEN_OFF)
        label("\nLast session\n" + prefs.getString(PingService.KEY_REPORT, "No data yet"))
        label("\nChanges apply the next time you start the monitor.")

        AlertDialog.Builder(activity)
            .setTitle("Settings")
            .setView(ScrollView(activity).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putLong(PingService.KEY_INTERVAL_MS, interval.toLong())
                    .putInt(PingService.KEY_ALERT_MS, alert.text.toString().toIntOrNull() ?: 0)
                    .putBoolean(PingService.KEY_STOP_LOW_BATTERY, battery.isChecked)
                    .putBoolean(PingService.KEY_STOP_SCREEN_OFF, screen.isChecked)
                    .apply()
            }
            .show()
    }
}
