package com.ifede.genie.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.ifede.genie.R
import com.ifede.genie.accessibility.GenieAccessibilityService

class OverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: GenieCharacterView? = null
    private var panel: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        showBubble()
    }

    private fun startAsForeground() {
        val channelId = "genie_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Genie controls", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("Genie is ready")
                .setContentText("Floating controls are active. Tap Stop at any time.")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Genie is ready")
                .setContentText("Floating controls are active.")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setOngoing(true)
                .build()
        }
        startForeground(41, notification)
    }

    @Suppress("DEPRECATION")
    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    private fun showBubble() {
        val view = GenieCharacterView(this).apply {
            elevation = 12f
            setOnClickListener { togglePanel() }
        }
        val params = WindowManager.LayoutParams(
            dp(54), dp(54), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18); y = dp(180)
        }
        var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = kotlin.math.abs(event.rawX - touchX) > dp(8) ||
                        kotlin.math.abs(event.rawY - touchY) > dp(8)
                    if (!moved) view.performClick()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX - touchX).toInt()
                    params.y = startY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }
        windowManager.addView(view, params)
        bubble = view
        bubbleParams = params
    }

    private fun togglePanel() {
        if (panel != null) {
            removePanel()
            return
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(Color.rgb(28, 25, 43))
        }
        val title = TextView(this).apply {
            text = "GENIE  •  READY"
            textSize = 15f
            setTextColor(Color.WHITE)
        }
        layout.addView(title)
        val hint = TextView(this).apply {
            text = "Screen reading and actions are controlled separately."
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(6), 0, dp(8))
        }
        layout.addView(hint)
        val pendingDetails = TextView(this).apply {
            text = GenieAccessibilityService.pendingSummary()
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(8))
        }
        layout.addView(pendingDetails)
        val results = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(12))
            setLineSpacing(dp(3).toFloat(), 1.0f)
            setTextIsSelectable(true)
        }
        val resultsScroll = ScrollView(this).apply {
            isFillViewport = false
            isNestedScrollingEnabled = true
            addView(results)
            visibility = View.GONE
        }
        layout.addView(makeButton("Observe current screen") {
            val service = GenieAccessibilityService.current()
            if (service == null) {
                Toast.makeText(this, "Enable Genie screen observation first.", Toast.LENGTH_LONG).show()
            } else {
                val snapshot = service.observeScreen()
                val windowLines = snapshot.observedWindows.map { window ->
                    val sourcePackage = window.substringAfter(": ", "").ifBlank { "unknown" }
                    val count = snapshot.elements.count { it.sourcePackage == sourcePackage }
                    "• $window — $count elements"
                }
                val elementGroups = snapshot.elements.groupBy { it.sourcePackage ?: "unknown" }
                val detailText = elementGroups.entries.joinToString("\n\n") { (source, elements) ->
                    buildString {
                        append(source)
                        append(" — ")
                        append(elements.size)
                        append(" elements")
                        elements.forEach { element ->
                            append("\n[")
                            append(element.id)
                            append("] ")
                            append(element.role)
                            append(": ")
                            append(element.label.ifBlank { "(unlabelled control)" })
                        }
                    }
                }
                results.text = buildString {
                    append("FOCUSED APP\n")
                    append(snapshot.packageName ?: "Unknown")
                    append("\n\nWINDOWS OBSERVED (")
                    append(snapshot.observedWindows.size)
                    append(")\n")
                    append(windowLines.ifEmpty { listOf("None reported") }.joinToString("\n"))
                    append("\n\nTOTAL ELEMENTS CAPTURED: ")
                    append(snapshot.elements.size)
                    append("\n\n")
                    append(detailText.ifBlank { "No readable elements found." })
                }
                resultsScroll.visibility = View.VISIBLE
                // A new observation cancels any pending approval.
                pendingDetails.text = GenieAccessibilityService.pendingSummary()
            }
        })
        layout.addView(
            resultsScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(230))
        )
        layout.addView(makeButton("Approve pending action") {
            val result = GenieAccessibilityService.approveFromOverlay()
            Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
        })
        layout.addView(makeButton("Stop automation") {
            GenieAccessibilityService.stopFromOverlay()
            Toast.makeText(this, "Genie automation stopped.", Toast.LENGTH_SHORT).show()
        })
        layout.addView(makeButton("Close") { removePanel() })
        // Keep the controls usable on short screens and in landscape.
        val panelScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(layout)
        }
        val availableHeight = (resources.displayMetrics.heightPixels - dp(48)).coerceAtLeast(dp(160))
        val params = WindowManager.LayoutParams(
            minOf(dp(300), (resources.displayMetrics.widthPixels - dp(24)).coerceAtLeast(dp(220))),
            minOf(dp(520), availableHeight), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = minOf(dp(245), (availableHeight - height - dp(8)).coerceAtLeast(dp(8)))
        }
        windowManager.addView(panelScroll, params)
        panel = panelScroll
        panelParams = params
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        }

    private fun removePanel() {
        panel?.let { runCatching { windowManager.removeView(it) } }
        panel = null
        panelParams = null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            GenieAccessibilityService.stopFromOverlay()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        removePanel()
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.ifede.genie.action.STOP_OVERLAY"
    }
}
