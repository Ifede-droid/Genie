package com.ifede.genie.overlay

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.ifede.genie.accessibility.GenieAccessibilityService
import com.ifede.genie.core.ObservedWindow
import com.ifede.genie.core.ScreenSnapshot
import kotlin.math.abs
import kotlin.math.roundToInt

class OverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var bubble: GenieCharacterView? = null
    private var panel: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var travelAnimator: ValueAnimator? = null
    private var lastManualMoveAt = 0L
    private var travelDirection = 1
    private val autoTravel = object : Runnable {
        override fun run() {
            if (bubble == null || panel != null || travelAnimator?.isRunning == true) {
                handler.postDelayed(this, 9000L)
                return
            }
            if (System.currentTimeMillis() - lastManualMoveAt < 10000L) {
                handler.postDelayed(this, 9000L)
                return
            }
            moveBubbleAutomatically()
            handler.postDelayed(this, 15000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        showBubble()
        handler.postDelayed(autoTravel, 12000L)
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
                .setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("Genie is ready")
                .setContentText("Floating controls are active.")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true).build()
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
            dp(72), dp(72), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(12); y = dp(180) }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    travelAnimator?.cancel()
                    view.setTraversal(false, 0)
                    lastManualMoveAt = System.currentTimeMillis()
                    startX = params.x; startY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(event.rawX - touchX) > dp(8) || abs(event.rawY - touchY) > dp(8)
                    if (!moved) view.performClick()
                    else lastManualMoveAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (startX + event.rawX - touchX).roundToInt()
                    params.y = (startY + event.rawY - touchY).roundToInt()
                    clampBubble(params)
                    runCatching { windowManager.updateViewLayout(view, params) }
                    val dx = event.rawX - touchX
                    view.setTraversal(true, if (dx < 0) -1 else 1)
                    true
                }
                else -> false
            }
        }
        windowManager.addView(view, params)
        bubble = view
        bubbleParams = params
    }

    private fun clampBubble(params: WindowManager.LayoutParams) {
        val metrics = resources.displayMetrics
        params.x = params.x.coerceIn(0, (metrics.widthPixels - dp(72)).coerceAtLeast(0))
        params.y = params.y.coerceIn(dp(24), (metrics.heightPixels - dp(96)).coerceAtLeast(dp(24)))
    }

    private fun moveBubbleAutomatically() {
        val view = bubble ?: return
        val params = bubbleParams ?: return
        val screenWidth = resources.displayMetrics.widthPixels
        val maxX = (screenWidth - dp(72)).coerceAtLeast(dp(8))
        val nextX = if (params.x > maxX / 2) dp(10) else maxX - dp(10)
        val startX = params.x
        val startY = params.y
        val nextY = (startY + if (startY < resources.displayMetrics.heightPixels / 2) dp(34) else -dp(34))
            .coerceIn(dp(24), (resources.displayMetrics.heightPixels - dp(110)).coerceAtLeast(dp(24)))
        val direction = if (nextX >= startX) 1 else -1
        travelDirection = direction
        view.setTraversal(true, direction)
        travelAnimator?.cancel()
        travelAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1350L
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                params.x = (startX + (nextX - startX) * fraction).roundToInt()
                params.y = (startY + (nextY - startY) * fraction).roundToInt()
                runCatching { windowManager.updateViewLayout(view, params) }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    view.setTraversal(false, 0)
                }
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    view.setTraversal(false, 0)
                }
            })
            start()
        }
    }

    private fun togglePanel() {
        if (panel != null) { removePanel(); return }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), dp(9), dp(11), dp(9))
            setBackgroundColor(Color.rgb(28, 25, 43))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "GENIE  •  READY"
            textSize = 15f
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, dp(32), 1f))
        header.addView(makeButton("×") { removePanel() })
        root.addView(header)
        val status = TextView(this).apply {
            text = "Screen reading and actions are controlled separately."
            textSize = 11f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(3), 0, dp(5))
        }
        root.addView(status)
        val pending = TextView(this).apply {
            text = GenieAccessibilityService.pendingSummary()
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(0, dp(2), 0, dp(5))
        }
        root.addView(pending)

        val results = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(7), dp(6), dp(7), dp(8))
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextIsSelectable(true)
            text = "Tap Observe current screen to collect readable controls."
        }
        val resultsScroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            addView(results)
        }
        root.addView(resultsScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(132)
        ))

        val copyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        copyRow.addView(makeButton("Copy all") {
            copyText(results.text.toString(), "Observation copied")
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        copyRow.addView(makeButton("Copy window") {
            val snap = lastDisplayedSnapshot
            val text = snap?.let { snapshot ->
                snapshot.elements.filter { it.sourceWindowId == snapshot.observedWindows.firstOrNull { w -> w.packageName == snapshot.packageName }?.windowId }
                    .joinToString("\n") { "[" + it.id + "] " + it.role + ": " + it.label }
            }.orEmpty()
            if (text.isBlank()) Toast.makeText(this, "No focused-app elements to copy.", Toast.LENGTH_SHORT).show()
            else copyText(text, "Focused app copied")
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        root.addView(copyRow)
        root.addView(makeButton("Observe current screen") {
            val service = GenieAccessibilityService.current()
            if (service == null) {
                Toast.makeText(this, "Enable Genie screen observation first.", Toast.LENGTH_LONG).show()
            } else {
                val snapshot = service.observeScreen()
                lastDisplayedSnapshot = snapshot
                results.text = formatSnapshot(snapshot)
                resultsScroll.post { resultsScroll.scrollTo(0, 0) }
                pending.text = GenieAccessibilityService.pendingSummary()
            }
        })
        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(makeButton("Approve") {
            val result = GenieAccessibilityService.approveFromOverlay()
            Toast.makeText(this@OverlayService, result.message, Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(36), 1f))
        actionRow.addView(makeButton("Stop") {
            GenieAccessibilityService.stopFromOverlay()
            Toast.makeText(this@OverlayService, "Genie automation stopped.", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(36), 1f))
        root.addView(actionRow)

        val params = WindowManager.LayoutParams(
            minOf(dp(292), (resources.displayMetrics.widthPixels - dp(20)).coerceAtLeast(dp(220))),
            minOf(dp(430), (resources.displayMetrics.heightPixels - dp(70)).coerceAtLeast(dp(250))),
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(10)
            y = minOf(dp(175), (resources.displayMetrics.heightPixels - height - dp(24)).coerceAtLeast(dp(8)))
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
        windowManager.addView(root, params)
        panel = root
        panelParams = params
    }

    private var lastDisplayedSnapshot: ScreenSnapshot? = null

    private fun formatSnapshot(snapshot: ScreenSnapshot): String = buildString {
        append("FOCUSED APP: ").append(snapshot.packageName ?: "Unknown")
        append("\nWINDOWS: ").append(snapshot.observedWindows.size)
        append("\nTOTAL ELEMENTS: ").append(snapshot.elements.size)
        snapshot.observedWindows.forEach { window ->
            append("\n\n").append(window.type).append("  •  ")
                .append(window.packageName ?: "unknown")
                .append("  (").append(window.elementCount).append(")")
            snapshot.elements.filter { it.sourceWindowId == window.windowId }.forEach { element ->
                append("\n[").append(element.id).append("] ")
                    .append(element.role).append(": ")
                    .append(element.label.ifBlank { "(unlabelled control)" })
            }
        }
        if (snapshot.elements.isEmpty()) append("\nNo readable elements found.")
        append("\n\nNote: each window is counted independently; per-window counts sum to the total.")
    }

    private fun copyText(value: String, message: String) {
        if (value.isBlank()) {
            Toast.makeText(this, "Nothing to copy yet.", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Genie observation", value))
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            minHeight = dp(38)
            setPadding(dp(5), 0, dp(5), 0)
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
        handler.removeCallbacksAndMessages(null)
        travelAnimator?.cancel()
        removePanel()
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object { const val ACTION_STOP = "com.ifede.genie.action.STOP_OVERLAY" }
}
