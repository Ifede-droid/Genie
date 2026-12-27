package com.ifede.genie

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.ifede.genie.accessibility.GenieAccessibilityService
import com.ifede.genie.overlay.OverlayService

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
        }
        val heading = TextView(this).apply {
            text = "Genie"
            textSize = 32f
            setTextColor(0xFF7657D6.toInt())
        }
        root.addView(heading)
        val intro = TextView(this).apply {
            text = "A user-controlled assistant for observing screens and performing carefully checked actions."
            textSize = 15f
            setPadding(0, dp(8), 0, dp(20))
        }
        root.addView(intro)
        status = TextView(this).apply {
            textSize = 14f
            setPadding(0, 0, 0, dp(18))
        }
        root.addView(status)
        root.addView(makeButton("1. Grant floating-window permission") { requestOverlayPermission() })
        root.addView(makeButton("2. Enable screen observation") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(makeButton("3. Start floating character") { startGenieOverlay() })
        root.addView(makeButton("Stop Genie") {
            stopService(Intent(this, OverlayService::class.java))
            GenieAccessibilityService.stopFromOverlay()
            Toast.makeText(this, "Genie stopped.", Toast.LENGTH_SHORT).show()
            refreshStatus()
        })
        root.addView(makeButton("Observe current screen") { showObservation() })
        val note = TextView(this).apply {
            text = "Privacy: screen data stays on this device in this build. No AI provider is connected. Sensitive content is not sent anywhere."
            textSize = 12f
            setPadding(0, dp(22), 0, 0)
        }
        root.addView(note)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } else {
            Toast.makeText(this, "Floating-window permission is already granted.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startGenieOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Grant floating-window permission first.", Toast.LENGTH_LONG).show()
            requestOverlayPermission()
            return
        }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
        }
        val intent = Intent(this, OverlayService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        GenieAccessibilityService.current()?.resumeAutomation()
        Toast.makeText(this, "Genie floating character started.", Toast.LENGTH_SHORT).show()
    }

    private fun showObservation() {
        val service = GenieAccessibilityService.current()
        if (service == null) {
            Toast.makeText(this, "Enable Genie screen observation in Accessibility settings first.", Toast.LENGTH_LONG).show()
            return
        }
        val snapshot = service.observeScreen()
        val summary = snapshot.elements.take(12).joinToString("\n") {
            "[${it.id}] ${it.role}: ${it.label}"
        }.ifBlank { "No readable interface elements were found." }
        android.app.AlertDialog.Builder(this)
            .setTitle("Current screen • ${snapshot.packageName ?: "unknown app"}")
            .setMessage(summary + if (snapshot.elements.size > 12) "\n…and ${snapshot.elements.size - 12} more" else "")
            .setPositiveButton("Close", null)
            .show()
    }

    private fun refreshStatus() {
        val overlay = Settings.canDrawOverlays(this)
        val accessibility = isAccessibilityEnabled(this)
        status.text = "Floating permission: ${if (overlay) "Granted" else "Not granted"}\n" +
            "Screen observation: ${if (accessibility) "Enabled" else "Not enabled"}"
    }

    private fun isAccessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, GenieAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
