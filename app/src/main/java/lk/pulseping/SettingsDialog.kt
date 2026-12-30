package lk.pulseping

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

internal object SettingsDialog {
    fun show(activity: Activity) {
        val prefs = activity.getSharedPreferences(PingService.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        fun color(id: Int) = activity.getColor(id)
        fun rounded(fill: Int, radius: Int) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
        }
        fun params(top: Int = 0) = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(top) }
        fun text(value: String, size: Float, tint: Int = R.color.text_primary) = TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(color(tint))
        }

        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(28))
        }
        fun section(title: String) = sheet.addView(text(title, 11f, R.color.crimson).apply {
            letterSpacing = 0.14f
            typeface = Typeface.DEFAULT_BOLD
        }, params(20))

        sheet.addView(text("Settings", 20f).apply { typeface = Typeface.DEFAULT_BOLD })

        section("PING MODE")
        var interval = prefs.getLong(PingService.KEY_INTERVAL_MS, 200L)
        val modes = listOf("Saver" to 500L, "Balanced" to 200L, "Turbo" to 100L)
        val row = LinearLayout(activity)
        val chips = modes.map { (name, value) ->
            text("$name\n$value ms", 13f).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(12))
                row.addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginStart = dp(4); marginEnd = dp(4) })
            }
        }
        fun paint() = chips.forEachIndexed { index, chip ->
            val selected = modes[index].second == interval
            chip.background = rounded(color(if (selected) R.color.crimson else R.color.surface_alt), 14)
        }
        chips.forEachIndexed { index, chip ->
            chip.setOnClickListener { interval = modes[index].second; paint() }
        }
        paint()
        sheet.addView(row, params(10))

        section("ALERTS")
        val alert = EditText(activity).apply {
            hint = "High ping alert in ms (0 = off)"
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 14f
            setText(prefs.getInt(PingService.KEY_ALERT_MS, 0).toString())
            setTextColor(color(R.color.text_primary))
            setHintTextColor(color(R.color.text_secondary))
            background = rounded(color(R.color.surface_alt), 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        sheet.addView(alert, params(10))

        section("BATTERY")
        fun toggle(title: String, key: String) = Switch(activity).apply {
            text = title
            textSize = 14f
            setTextColor(color(R.color.text_primary))
            isChecked = prefs.getBoolean(key, false)
            sheet.addView(this, params(12))
        }
        val battery = toggle("Stop at 15% battery", PingService.KEY_STOP_LOW_BATTERY)
        val screen = toggle("Stop when screen turns off", PingService.KEY_STOP_SCREEN_OFF)

        section("LAST SESSION")
        sheet.addView(text(prefs.getString(PingService.KEY_REPORT, null) ?: "No data yet", 13f,
            R.color.text_secondary), params(8))

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val save = text("SAVE", 14f).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(color(R.color.crimson), 16)
            setPadding(0, dp(14), 0, dp(14))
            setOnClickListener {
                prefs.edit()
                    .putLong(PingService.KEY_INTERVAL_MS, interval)
                    .putInt(PingService.KEY_ALERT_MS, alert.text.toString().toIntOrNull() ?: 0)
                    .putBoolean(PingService.KEY_STOP_LOW_BATTERY, battery.isChecked)
                    .putBoolean(PingService.KEY_STOP_SCREEN_OFF, screen.isChecked)
                    .apply()
                dialog.dismiss()
            }
        }
        sheet.addView(save, params(20))
        sheet.addView(text("Changes apply the next time you start the monitor.", 11f,
            R.color.text_secondary).apply { gravity = Gravity.CENTER }, params(10))

        dialog.setContentView(ScrollView(activity).apply {
            val radius = dp(28).toFloat()
            background = GradientDrawable().apply {
                setColor(color(R.color.surface))
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            }
            addView(sheet)
        })
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
    }
}
