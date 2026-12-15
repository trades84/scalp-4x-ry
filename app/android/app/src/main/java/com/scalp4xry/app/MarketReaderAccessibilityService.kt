package com.scalp4xry.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Local-only, read-only market screen observer.
 * Scoped to the configured market app. Never clicks, types, submits orders,
 * captures screenshots, or transmits screen content.
 */
class MarketReaderAccessibilityService : AccessibilityService() {
    private var bubble: TextView? = null
    private var panel: LinearLayout? = null
    private var expanded = false
    private var fullScreen = false
    private var lastBubbleState = "IDLE"
    private var panelParams: WindowManager.LayoutParams? = null
    private var latestText = "Menunggu informasi instrumen dan timeframe."
    private var latestValues: List<String> = emptyList()
    private var latestOhlc: VisibleM1Ohlc? = null
    private var latestAsset = "Belum terbaca"
    private var latestTimeframe = "Belum terbaca"
    private var ohlcStatus = "OHLC M1 belum tervalidasi."
    private val automaticWeights = AutomaticWeightEngine()
    private val marketReader = MarketReaderEngine(automaticWeights)
    private var latestDecisionText = "WAIT • menunggu candle M1 tertutup dan data market tervalidasi."
    private var lastReaderContextKey: String? = null
    private val targetPackage = "com.stockity.trading"
    private val uiHandler = Handler(Looper.getMainLooper())
    private val bubbleStatusPoll = object : Runnable {
        override fun run() {
            updateBubbleStatus()
            // Keep frame age and pause/resume status live even when the market
            // app emits no accessibility text-change event.
            if (expanded) refreshPanel()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            packageNames = arrayOf(targetPackage)
            flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            notificationTimeout = 250
        }
        automaticWeights.restore(getSharedPreferences("scalp_factor_strategy", MODE_PRIVATE))
        // UI panels are hosted by the app's Compose layer, never Accessibility overlays.
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != targetPackage) return
        val root = rootInActiveWindow ?: return
        val values = mutableListOf<String>()
        collectVisibleText(root, values, 0)
        if (values.isNotEmpty()) {
            latestValues = values.distinct()
            latestAsset = latestValues.firstOrNull {
                it.contains("Crypto", ignoreCase = true) ||
                    Regex("(?i)^[A-Z]{3}/[A-Z]{3}$").matches(it.trim()) ||
                    Regex("(?i)^[A-Z]{6}$").matches(it.trim())
            }?.trim() ?: "Nama aset belum terbaca"
            latestTimeframe = latestValues.firstOrNull {
                it.trim().matches(Regex("(?i)(1m|m1|5m|m5|15m|m15|30m|m30|1h|h1)"))
            }?.trim()?.uppercase() ?: "Timeframe belum terbaca"

            // Keep the panel focused on chart context. Account balance, deposit,
            // expiry, notifications and order controls are intentionally omitted.
            latestText = "Aset: $latestAsset • Timeframe: $latestTimeframe"
            val contextKey = "$latestAsset|$latestTimeframe"
            if (lastReaderContextKey != contextKey) {
                marketReader.reset(contextKey)
                lastReaderContextKey = contextKey
                latestDecisionText = "WAIT • konteks market/timeframe berubah; sinkronisasi M1 dimulai ulang."
            }
            getSharedPreferences("visual_reader", MODE_PRIVATE).edit()
                .putString("market_asset", latestAsset)
                .putString("market_timeframe", latestTimeframe)
                .putString("market_context_key", contextKey)
                .apply()
            val parsed = VisibleOhlcParser.parse(latestValues + listOf("symbol: $latestAsset", "timeframe: $latestTimeframe"))
            latestOhlc = parsed.getOrNull()
            val marketPrefs = getSharedPreferences("scalp_factor_strategy", MODE_PRIVATE)
            val selectedLabels = marketPrefs.getStringSet("selected_factors", null)
                ?: setOf("Price Action", "Support & Resistance (SNR)", "Trend", "Momentum")
            val selected = selectedLabels.mapNotNull { label -> StrategyFactor.entries.firstOrNull { it.label == label } }.toSet()
            if (latestOhlc != null) {
                val update = marketReader.ingest(latestOhlc!!, selected, System.currentTimeMillis(), marketPrefs)
                ohlcStatus = update.status
                latestDecisionText = update.result?.let {
                    "${it.decision.name} • BUY ${"%.1f".format(it.buyScore)}% / SELL ${"%.1f".format(it.sellScore)}% • ${it.reason}"
                } ?: "WAIT • ${update.status}"
            } else {
                ohlcStatus = "OHLC tidak lengkap/label waktu/status candle tidak tersedia; data visual kandidat tidak boleh menjadi sinyal."
                latestDecisionText = "WAIT • data OHLC berlabel dan waktu candle tertutup belum tervalidasi."
            }
            refreshPanel()
        }
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 12 || out.size >= 50) return
        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (text.length in 1..80) out.add(text)
            if (desc.length in 1..80 && desc != text) out.add(desc)
        }
        for (i in 0 until node.childCount) {
            collectVisibleText(node.getChild(i), out, depth + 1)
            if (out.size >= 50) break
        }
    }

    private fun updateBubbleStatus() {
        val view = bubble ?: return
        val prefs = getSharedPreferences("visual_reader", MODE_PRIVATE)
        val state = prefs.getString("bubble_state", "IDLE") ?: "IDLE"
        // On transition into screen capture, minimize the overlay once so it
        // does not cover the chart being sampled. User may reopen it afterward.
        if (state == "READING" && lastBubbleState != "READING" && expanded) hidePanel()
        lastBubbleState = state
        val color = when (state) {
            "READING" -> 0xFF2878D0.toInt()
            "CALIBRATION_DONE" -> 0xFFFFA726.toInt()
            "VALIDATED" -> 0xFF159B70.toInt()
            "ERROR" -> 0xFFD94343.toInt()
            else -> 0xFF147D68.toInt()
        }
        view.background = rounded(color, 100f)
        // Bubble is a launcher/status marker only; it never shows a countdown.
        view.text = "4X"
        view.textSize = 15f
        view.contentDescription = when (state) {
            "READING" -> "4X • Pembacaan visual berlangsung"
            "CALIBRATION_DONE" -> "4X • Kandidat visual menunggu validasi"
            "VALIDATED" -> "4X • OHLC tervalidasi"
            "ERROR" -> "4X • Pembacaan visual bermasalah"
            else -> "Buka panel SCALP 4X RY"
        }
    }

    private fun showBubble() {
        // Floating UI is hosted by MainActivity Compose; Accessibility never creates windows.
    }

    private fun attachDrag(view: View, params: WindowManager.LayoutParams) {
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var moved = false
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.coerceAtLeast(dp(4))
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    downX = event.rawX
                    downY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dxFloat = event.rawX - downX
                    val dyFloat = event.rawY - downY
                    if (!moved && (abs(dxFloat) > touchSlop || abs(dyFloat) > touchSlop)) moved = true
                    if (moved) {
                        val metrics = resources.displayMetrics
                        val maxX = (metrics.widthPixels - v.width).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - v.height).coerceAtLeast(0)
                        val horizontalDelta = dxFloat.toInt()
                        params.x = if ((params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.LEFT ||
                            (params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.START) {
                            (startX + horizontalDelta).coerceIn(0, maxX)
                        } else {
                            (startX - horizontalDelta).coerceIn(0, maxX)
                        }
                        params.y = (startY + dyFloat.toInt()).coerceIn(0, maxY)
                        runCatching { windowManager.updateViewLayout(v, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) v.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    true
                }
                else -> true
            }
        }
    }

    private fun showPanel() {
        // No-op by design: panel ownership belongs to the in-app Compose layer.
    }

    private fun attachPanelDrag(handle: View) {
        var downRawX = 0f
        var downRawY = 0f
        var initialX = 0
        var initialY = 0
        var dragging = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        handle.setOnTouchListener { view, event ->
            val params = panelParams
            if (params == null || fullScreen) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX; downRawY = event.rawY
                    initialX = params.x; initialY = params.y; dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        val panelView = panel ?: return@setOnTouchListener true
                        val metrics = resources.displayMetrics
                        val measuredWidth = panelView.width.takeIf { it > 0 } ?: params.width
                        val measuredHeight = panelView.height.takeIf { it > 0 } ?: dp(260)
                        val maxX = (metrics.widthPixels - measuredWidth).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - measuredHeight).coerceAtLeast(0)
                        // TOP|START gravity: drag deltas map directly to screen coordinates.
                        params.x = (initialX + dx.toInt()).coerceIn(0, maxX)
                        params.y = (initialY + dy.toInt()).coerceIn(0, maxY)
                        runCatching { windowManager.updateViewLayout(panelView, params) }
                        savePanelPosition(params.x, params.y)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!dragging) view.performClick(); true }
                MotionEvent.ACTION_CANCEL -> { dragging = false; true }
                else -> true
            }
        }
    }

    private fun togglePanelSize() {
        val box = panel ?: return
        val params = panelParams ?: return
        fullScreen = !fullScreen
        if (fullScreen) {
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.height = WindowManager.LayoutParams.MATCH_PARENT
            params.gravity = Gravity.TOP or Gravity.START
            params.x = 0
            params.y = 0
            box.background = rounded(0xFF0B1020.toInt(), 0f)
            box.setPadding(dp(20), dp(20), dp(20), dp(20))
        } else {
            params.width = dp(300)
            params.height = WindowManager.LayoutParams.WRAP_CONTENT
            params.gravity = Gravity.TOP or Gravity.START
            params.x = (resources.displayMetrics.widthPixels - dp(312)).coerceAtLeast(dp(8))
            params.y = dp(290)
            box.background = rounded(0xF0182033.toInt(), 18f)
            box.setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        box.findViewWithTag<TextView>("panel_size")?.text = if (fullScreen) "↙" else "⛶"
        windowManager.updateViewLayout(box, params)
    }

    private fun refreshPanel() {
        // No-op by design: Compose reads the shared local reader state.
    }

    private fun savePanelPosition(x: Int, y: Int) {
        getSharedPreferences("floating_layout", MODE_PRIVATE).edit()
            .putInt("panel_x", x)
            .putInt("panel_y", y)
            .apply()
    }

    private fun hidePanel() {
        // No-op by design: Compose controls panel visibility and capture pause state.
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, dp(3))
        }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius.toInt()).toFloat()
        setStroke(dp(1), 0x334F6688)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onInterrupt() { hidePanel() }

    override fun onDestroy() {
        uiHandler.removeCallbacks(bubbleStatusPoll)
        hidePanel()
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
        super.onDestroy()
    }
}
