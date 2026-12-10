package com.capturecore.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Status: is screen capture on, turn it on / off, how to keep BOOX from closing this app. */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var toggle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(20f)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun add(v: View, top: Float = 12f) = col.addView(v, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(top) })

        add(label("Capture Core", 28f, true), 0f)
        val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
        add(label("$v · shares one screen capture between Snap Note and Float AI", 14f), 2f)
        status = label("", 18f, true)
        add(status, 20f)
        toggle = button("") {
            if (CaptureService.isOn()) stopCapture()
            else startActivity(Intent(this, ConsentActivity::class.java))
        }
        add(toggle)

        add(label("How it works", 18f, true), 24f)
        add(label(
            "• Android lets only one app capture the screen at a time. When Snap Note and Float AI each " +
                "had their own, starting one stopped the other, so “Start now?” came again and again.\n" +
                "• Now both get their screenshots from here. You answer “Start now?” once; it stays on while " +
                "Capture Core runs (shown by its notification).\n" +
                "• Nothing is recorded or saved here: only the newest screen frame is kept in memory, and a " +
                "copy goes to Snap Note or Float AI when you take a screenshot there.\n" +
                "• If Android or BOOX stops it, the next screenshot asks “Start now?” once more.",
            15f,
        ))

        add(label("Keep it running on BOOX", 18f, true), 24f)
        add(label(
            "1. App Management (long-press the Capture Core icon → App info, or BOOX Settings → Apps): " +
                "turn OFF “Freeze” / “Auto-freeze” for Capture Core, Snap Note and Float AI.\n" +
                "2. Allow it to run in the background (button below; on BOOX also “Allow background running” / " +
                "“Auto-start” if listed).\n" +
                "3. In recent apps, pull Capture Core down (or tap its lock) to lock it, so clearing recents keeps it.",
            15f,
        ))
        add(button("Allow background running") { askBattery() })
        add(button("App info (freeze, background)") {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.WHITE)
            addView(col)
        })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        CaptureService.onChange = { refresh() }
        refresh()
    }

    override fun onPause() {
        CaptureService.onChange = null
        super.onPause()
    }

    private fun refresh() {
        val on = CaptureService.isOn()
        status.text = if (on) "✓ Screen capture is ON" else "Screen capture is off: the next screenshot asks “Start now?” once"
        toggle.text = if (on) "Turn off" else "Turn on now"
        toggle.background = box(!on)
        toggle.setTextColor(if (!on) Color.WHITE else Color.BLACK)
    }

    private fun askBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Already allowed", Toast.LENGTH_SHORT).show()
            return
        }
        @Suppress("BatteryLife")
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        if (!open(i)) open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    private fun open(i: Intent): Boolean = try {
        startActivity(i)
        true
    } catch (_: Exception) {
        Toast.makeText(this, "Couldn't open that screen", Toast.LENGTH_SHORT).show()
        false
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun box(filled: Boolean) = GradientDrawable().apply {
        setColor(if (filled) Color.BLACK else Color.WHITE)
        setStroke(dp(2f), Color.BLACK)
        cornerRadius = dp(8f).toFloat()
    }

    private fun label(text: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(Color.BLACK)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.BLACK)
        background = box(false)
        minHeight = dp(50f)
        setPadding(dp(14f), dp(6f), dp(14f), dp(6f))
        setOnClickListener { onClick() }
    }
}
