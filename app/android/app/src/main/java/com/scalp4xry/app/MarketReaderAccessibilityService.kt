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
    private lateinit var windowManager: WindowManager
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
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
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
        if (bubble != null) return
        val view = TextView(this).apply {
            text = "4X"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = rounded(0xFF147D68.toInt(), 100f)
            elevation = dp(8).toFloat()
            contentDescription = "Buka panel SCALP 4X RY"
            isClickable = true
            isFocusable = true
            setOnClickListener {
                // Tap the floating bubble to open or minimize the panel.
                if (expanded) hidePanel() else showPanel()
            }
        }
        val size = dp(58)
        val params = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            // Default placement matches the reference screenshot: upper-left,
            // just below the status bar. The bubble remains freely draggable.
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(48)
        }
        attachDrag(view, params)
        windowManager.addView(view, params)
        bubble = view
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
        if (panel != null) {
            expanded = true
            panel?.visibility = View.VISIBLE
            getSharedPreferences("visual_reader", MODE_PRIVATE).edit()
                .putBoolean("panel_visible", true)
                .putString("capture_status", "Panel terbuka • pembacaan visual dijeda")
                .apply()
            refreshPanel()
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(0xF0182033.toInt(), 18f)
            elevation = dp(12).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val panelTitle = label("SCALP 4X RY     ⠿", 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(56)
            isClickable = true
            isFocusable = true
            contentDescription = "Pegangan geser panel SCALP 4X RY"
        }
        header.addView(panelTitle, LinearLayout.LayoutParams(0, dp(56), 1f))
        // Attach the drag listener to the wide title handle itself, not its
        // parent row; child buttons must remain independently tappable.
        attachPanelDrag(panelTitle)
        header.addView(label(if (fullScreen) "↙" else "⛶", 20f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(52)
            isClickable = true
            isFocusable = true
            contentDescription = "Ubah ukuran panel"
            tag = "panel_size"
            setOnClickListener { togglePanelSize() }
        }, LinearLayout.LayoutParams(dp(48), dp(52)))
        header.addView(label("−", 24f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(64)
            minHeight = dp(52)
            isClickable = true
            isFocusable = true
            contentDescription = "Minimalkan panel ke gelembung"
            setOnClickListener { hidePanel() }
        }, LinearLayout.LayoutParams(dp(64), dp(52)))
        box.addView(header)
        box.addView(label("PEMBACA MARKET • READ ONLY", 10f, 0xFF9AAAC3.toInt(), true))
        box.addView(label("BUY  —     SELL  —     WAIT", 15f, 0xFFFFC078.toInt(), true).apply {
            tag = "decision"
            setPadding(0, dp(10), 0, dp(8))
        })
        box.addView(label("KONTEKS CHART", 10f, 0xFF9AAAC3.toInt(), true))
        box.addView(label(latestText, 12f, Color.WHITE, true).apply { tag = "market_text" })
        box.addView(label("OHLC M1: menunggu data candle lengkap", 11f, 0xFFFFC078.toInt(), true).apply { tag = "ohlc" })
        box.addView(label("PEMBACA VISUAL", 10f, 0xFF9AAAC3.toInt(), true))
        box.addView(label("Belum aktif • izinkan pembacaan visual dari Dashboard", 10f, Color.WHITE, false).apply { tag = "visual_status" })
        box.addView(label("OHLC visual: menunggu hasil ekstraksi", 10f, 0xFFFFC078.toInt(), false).apply { tag = "visual_candidate" })
        box.addView(label("Harga pada sumbu chart bukan data OHLC. Waktu M1 dan status candle tertutup juga wajib tervalidasi sebelum sinyal.", 10f, 0xFFFFC078.toInt(), false).apply {
            tag = "status"
            setPadding(0, dp(10), 0, 0)
        })
        val positionPrefs = getSharedPreferences("floating_layout", MODE_PRIVATE)
        val defaultX = (resources.displayMetrics.widthPixels - dp(312)).coerceAtLeast(dp(8))
        val params = WindowManager.LayoutParams(
            dp(300), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Restore the user's last panel position after minimize, service restart,
            // and APK update. Clamp to the current display bounds.
            x = positionPrefs.getInt("panel_x", defaultX).coerceIn(0, defaultX)
            y = positionPrefs.getInt("panel_y", dp(290)).coerceIn(0,
                (resources.displayMetrics.heightPixels - dp(180)).coerceAtLeast(0))
        }
        panelParams = params
        windowManager.addView(box, params)
        panel = box
        expanded = true
        fullScreen = false
        getSharedPreferences("visual_reader", MODE_PRIVATE).edit()
            .putBoolean("panel_visible", true)
            .putString("capture_status", "Panel terbuka • pembacaan visual dijeda")
            .apply()
        refreshPanel()
        // MediaProjection includes accessibility overlays in its captured frame.
        // Keep the panel available briefly for inspection, then minimize it so
        // the chart is unobstructed and visual sampling can resume automatically.
        uiHandler.postDelayed({
            val visualPrefs = getSharedPreferences("visual_reader", MODE_PRIVATE)
            val captureActive = visualPrefs.getString("bubble_state", "IDLE") == "READING"
            if (captureActive && expanded && panel === box) hidePanel()
        }, 4_000L)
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
        val box = panel ?: return
        box.findViewWithTag<TextView>("market_text")?.text = latestText
        box.findViewWithTag<TextView>("decision")?.text = latestDecisionText
        box.findViewWithTag<TextView>("ohlc")?.apply {
            text = latestOhlc?.display() ?: "OHLC: belum tervalidasi"
            setTextColor(if (latestOhlc != null) 0xFF63D6B0.toInt() else 0xFFFFC078.toInt())
        }
        val visualPrefs = getSharedPreferences("visual_reader", MODE_PRIVATE)
        val panelVisible = visualPrefs.getBoolean("panel_visible", false)
        box.findViewWithTag<TextView>("visual_status")?.text = when {
            panelVisible -> "Panel terbuka • capture dijeda sementara"
            visualPrefs.getString("bubble_state", "IDLE") == "READING" ->
                "Pembacaan visual aktif • chart tidak tertutup panel"
            else -> visualPrefs.getString("capture_status", "Pembacaan visual belum diaktifkan")
                ?: "Pembacaan visual belum diaktifkan"
        }
        val lastFrameMs = visualPrefs.getLong("last_frame_ms", 0L)
        val frameAgeSeconds = if (lastFrameMs > 0L) ((System.currentTimeMillis() - lastFrameMs).coerceAtLeast(0L) / 1000L) else -1L
        val frameAgeLabel = when {
            frameAgeSeconds < 0L -> " • Belum ada frame baru"
            frameAgeSeconds > 3L -> " • Snapshot kedaluwarsa: umur ${frameAgeSeconds} dtk"
            else -> " • Snapshot terbaru: umur ${frameAgeSeconds} dtk"
        }
        val axisCalibrationStatus = visualPrefs.getString("axis_calibration_status", "MENUNGGU • belum ada hasil kalibrasi dari frame visual")
            ?: "MENUNGGU • belum ada hasil kalibrasi dari frame visual"
        val rawCandidate = visualPrefs.getString("visual_ohlc_candidate", "OHLC visual: menunggu hasil ekstraksi")
            ?: "OHLC visual: menunggu hasil ekstraksi"
        val snapshotPrefix = if (panelVisible) "SNAPSHOT TERAKHIR • PEMBACAAN DIJEDA: " else ""
        box.findViewWithTag<TextView>("visual_candidate")?.apply {
            text = snapshotPrefix + rawCandidate +
                " • Candle OHLC: " + visualPrefs.getInt("visual_ohlc_count", 0) + " • Frame: " + visualPrefs.getInt("analyzed_frames", 0) + frameAgeLabel +
                "\nTAHAP 2 • KALIBRASI SUMBU HARGA: " + axisCalibrationStatus
            setTextColor(if (axisCalibrationStatus.startsWith("LOLOS UJI INTERNAL")) 0xFF63D6B0.toInt() else 0xFFFFC078.toInt())
        }
        val visualDetail = if (panelVisible) {
            "Panel sedang terbuka sehingga capture dijeda sementara. Angka di atas adalah snapshot terakhir sebelum panel dibuka. Setelah panel diminimalkan, capture dilanjutkan dan frame baru akan menggantikan snapshot ini."
        } else {
            visualPrefs.getString("ohlc_status", "Menunggu hasil analisis visual") ?: "Menunggu hasil analisis visual"
        }
        val diagnostics = "Label harga: " + visualPrefs.getInt("axis_price_labels", 0) +
            " • Kandidat candle: " + visualPrefs.getInt("detected_candle_candidates", 0) +
            " • Kolom warna: " + visualPrefs.getInt("candle_color_columns", 0)
        box.findViewWithTag<TextView>("status")?.text =
            "$visualDetail\n$diagnostics\n$ohlcStatus. Sinyal tetap WAIT sampai validasi lengkap; eksekusi broker nonaktif."
    }

    private fun savePanelPosition(x: Int, y: Int) {
        getSharedPreferences("floating_layout", MODE_PRIVATE).edit()
            .putInt("panel_x", x)
            .putInt("panel_y", y)
            .apply()
    }

    private fun hidePanel() {
        val current = panel
        panelParams?.let { savePanelPosition(it.x, it.y) }
        panel = null
        panelParams = null
        expanded = false
        fullScreen = false
        getSharedPreferences("visual_reader", MODE_PRIVATE).edit()
            .putBoolean("panel_visible", false)
            // Discard the previous frame so the next panel view can only show
            // data captured after the overlay has been removed from the chart.
            .putLong("last_frame_ms", 0L)
            .putInt("analyzed_frames", 0)
            .putInt("axis_price_labels", 0)
            .putInt("detected_candle_candidates", 0)
            .putInt("candle_color_columns", 0)
            .putString("visual_ohlc_candidate", "Menunggu frame baru setelah panel diminimalkan")
            .putString("ohlc_status", "Menunggu frame baru dari grafik yang tidak tertutup panel.")
            .putString("capture_status", "Melanjutkan pembacaan visual • menunggu frame baru")
            .apply()
        current?.let { view -> runCatching { windowManager.removeView(view) } }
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
