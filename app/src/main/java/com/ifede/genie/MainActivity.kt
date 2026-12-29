package com.ifede.genie

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import android.widget.Toast
import com.ifede.genie.accessibility.GenieAccessibilityService
import com.ifede.genie.ai.GeminiReasoningProvider
import com.ifede.genie.overlay.OverlayService
import com.ifede.genie.security.ApiKeyStore

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var testResult: TextView
    private lateinit var testButton: Button
    private val apiKeyStore by lazy { ApiKeyStore(this) }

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
            text = "A user-controlled assistant for observing screens and proposing carefully checked actions."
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

        val keyHeading = TextView(this).apply {
            text = "Gemini API key"
            textSize = 17f
            setTextColor(0xFF7657D6.toInt())
            setPadding(0, dp(20), 0, dp(5))
        }
        root.addView(keyHeading)
        apiKeyInput = EditText(this).apply {
            hint = "Google AI Studio API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
            textSize = 14f
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        root.addView(apiKeyInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(makeButton("Save encrypted API key") {
            val value = apiKeyInput.text?.toString().orEmpty().trim()
            if (value.isBlank()) {
                Toast.makeText(this, "Enter an API key first.", Toast.LENGTH_SHORT).show()
            } else {
                runCatching { apiKeyStore.save(value) }
                    .onSuccess {
                        apiKeyInput.text?.clear()
                        Toast.makeText(this, "Gemini API key saved securely.", Toast.LENGTH_SHORT).show()
                        refreshStatus()
                    }
                    .onFailure {
                        Toast.makeText(this, "Could not securely save the API key.", Toast.LENGTH_LONG).show()
                    }
            }
        })
        root.addView(makeButton("Delete saved API key") {
            apiKeyStore.delete()
            apiKeyInput.text?.clear()
            Toast.makeText(this, "Saved Gemini API key deleted.", Toast.LENGTH_SHORT).show()
            refreshStatus()
        })
        testButton = makeButton("Test Gemini API (text only)") { testGeminiConnection() }
        root.addView(testButton)
        testResult = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(6), 0, dp(10))
        }
        root.addView(testResult)

        root.addView(makeButton("3. Start floating character") { startGenieOverlay() })
        root.addView(makeButton("Stop Genie") {
            stopService(Intent(this, OverlayService::class.java))
            GenieAccessibilityService.stopFromOverlay()
            Toast.makeText(this, "Genie stopped.", Toast.LENGTH_SHORT).show()
            refreshStatus()
        })
        val note = TextView(this).apply {
            text = "Privacy: Genie sends the focused app's accessibility description and may attach a recent screen image during an active request. Image capture is withheld when sensitive accessibility fields or non-application windows are detected. App content can still contain private information, so avoid using Genie on screens with secrets or personal data. Your API key is encrypted with Android Keystore and is not logged."
            textSize = 12f
            setPadding(0, dp(22), 0, 0)
        }
        root.addView(note)
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(root) }
        setContentView(scroll)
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

    private fun testGeminiConnection() {
        val key = apiKeyStore.read()
        if (key.isNullOrBlank()) {
            testResult.text = "Save a Gemini API key before testing."
            return
        }
        testButton.isEnabled = false
        testResult.text = "Checking the model catalogue, then sending one small text-only request..."
        Thread {
            val result = runCatching { GeminiReasoningProvider.testConnection(key) }
            runOnUiThread {
                testButton.isEnabled = true
                testResult.text = result.fold(
                    onSuccess = { it },
                    onFailure = { error -> error.message ?: "Gemini API test failed." }
                )
            }
        }.start()
    }

    private fun startGenieOverlay() {
        if (!isAccessibilityEnabled(this)) {
            Toast.makeText(this, "Enable Genie screen observation before starting voice automation.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Grant floating-window permission first.", Toast.LENGTH_LONG).show()
            requestOverlayPermission()
            return
        }
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_VOICE_PERMISSIONS)
            return
        }
        launchOverlayService()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_VOICE_PERMISSIONS) return
        val microphoneGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!microphoneGranted) {
            Toast.makeText(this, "Microphone permission is required before Genie can start voice mode.", Toast.LENGTH_LONG).show()
            return
        }
        // Notification permission is optional for starting the foreground service.
        launchOverlayService()
    }

    private fun launchOverlayService() {
        val intent = Intent(this, OverlayService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        GenieAccessibilityService.current()?.resumeAutomation()
        Toast.makeText(this, "Genie floating character started.", Toast.LENGTH_SHORT).show()
    }

    private fun refreshStatus() {
        val overlay = Settings.canDrawOverlays(this)
        val accessibility = isAccessibilityEnabled(this)
        status.text = "Floating permission: ${if (overlay) "Granted" else "Not granted"}\n" +
            "Screen observation: ${if (accessibility) "Enabled" else "Not enabled"}\n" +
            "Gemini API key: ${if (apiKeyStore.hasKey()) "Saved securely" else "Not saved"}"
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

    companion object {
        private const val REQUEST_VOICE_PERMISSIONS = 43
    }
}
