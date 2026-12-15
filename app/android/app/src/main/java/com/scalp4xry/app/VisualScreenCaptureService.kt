package com.scalp4xry.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Color
import java.io.File
import java.io.FileOutputStream
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.view.WindowManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Executors

/** User-consented, on-device screen OCR and visual diagnostics. No frames are saved or uploaded. */
class VisualScreenCaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        private const val CHANNEL = "scalp_visual_capture"
        private const val PREFS = "visual_reader"
    }
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val busy = AtomicBoolean(false)
    private val analysisExecutor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "scalp-visual-analysis") }
    private var lastFrameStartedAt = 0L
    private var analyzedFrames = 0
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP_CAPTURE") { stopSelf(); return START_NOT_STICKY }
        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (code == 0 || data == null) { stopSelf(); return START_NOT_STICKY }
        createChannel()
        val notification = notification()
        if (Build.VERSION.SDK_INT >= 29) startForeground(7413, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(7413, notification)
        begin(code, data)
        return START_NOT_STICKY
    }

    private fun begin(code: Int, data: Intent) {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(code, data)
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        thread = HandlerThread("scalp-local-vision").also { it.start() }
        handler = Handler(thread!!.looper)
        reader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2)
        reader!!.setOnImageAvailableListener({ source ->
            val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
            val receivedAt = System.currentTimeMillis()
            val receivedCount = prefs().getInt("received_frame_count", 0) + 1
            prefs().edit()
                .putInt("received_frame_count", receivedCount)
                .putLong("frame_received_ms", receivedAt)
                .putInt("received_frame_count", prefs().getInt("received_frame_count", 0) + 1)
                .putString("frame_size", "${image.width}x${image.height}")
                .putString("processing_status", "FRAME DITERIMA IMAGE READER")
                .putString("last_failure_reason", "")
                .apply()
            android.util.Log.i("SCALP_VISUAL", "FRAME_RECEIVED count=" + receivedCount + " at=" + receivedAt + " size=" + image.width + "x" + image.height)
            if (!prefs().getBoolean("stockity_browser_visible", false)) {
                prefs().edit()
                    .putString("processing_status", "FRAME DITERIMA • SUMBER BUKAN BROWSER STOCKITY")
                    .putString("last_failure_reason", "Tab Browser Stockity internal tidak sedang tampil. Frame Dashboard SCALP 4X RY tidak dianalisis.")
                    .apply()
                android.util.Log.w("SCALP_VISUAL", "FRAME_SKIPPED reason=stockity_browser_not_visible")
                image.close()
                return@setOnImageAvailableListener
            }
            if (prefs().getBoolean("panel_visible", false)) {
                prefs().edit()
                    .putString("capture_status", "Panel terbuka • pembacaan visual dijeda")
                    .putString("ohlc_status", "Panel menutupi grafik. Minimalkan panel untuk melanjutkan pembacaan OHLC visual.")
                    .apply()
                image.close()
                return@setOnImageAvailableListener
            }
            val now = System.currentTimeMillis()
            if (now - lastFrameStartedAt < 1_000L || !busy.compareAndSet(false, true)) {
                image.close()
                return@setOnImageAvailableListener
            }
            lastFrameStartedAt = now
            handler?.post {
                try { analyze(image) } finally { image.close(); busy.set(false) }
            }
        }, handler)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, handler)
        display = projection?.createVirtualDisplay(
            "SCALP-4X-RY-local", metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler
        )
        analyzedFrames = prefs().getInt("analyzed_frames", 0)
        val panelVisible = prefs().getBoolean("panel_visible", false)
        prefs().edit()
            .putInt("analyzed_frames", 0)
            .putString("capture_status", if (panelVisible)
                "Panel terbuka • pembacaan visual dijeda"
            else "Izin aktif • menunggu frame pertama dari MediaProjection")
            .putString("bubble_state", "READING")
            .putString("ohlc_status", if (panelVisible)
                "Tutup/minimalkan panel agar grafik tidak tertutup dan pembacaan visual dilanjutkan."
            else "Mendeteksi kandidat candle dari grafik. Nilai visual belum menjadi OHLC tervalidasi.")
            .apply()
    }

    private fun analyze(image: Image) {
        val fullBitmap = try { toBitmap(image) } catch (error: Throwable) {
            val reason = "Konversi frame ke Bitmap gagal: " + error.javaClass.simpleName + ": " + error.message
            prefs().edit().putString("processing_status", "GAGAL").putString("last_failure_reason", reason).apply()
            android.util.Log.e("SCALP_VISUAL", reason)
            return
        }
        if (fullBitmap == null) {
            val reason = "ImageReader memberi frame tetapi Bitmap hasil konversi null."
            prefs().edit().putString("processing_status", "GAGAL").putString("last_failure_reason", reason).apply()
            return
        }
        prefs().edit().putString("processing_status", "BITMAP BERHASIL DIBUAT").putString("frame_bitmap_size", "${fullBitmap.width}x${fullBitmap.height}").apply()
        val scale = minOf(1f, 900f / fullBitmap.width.toFloat())
        val bitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(fullBitmap, (fullBitmap.width * scale).toInt(),
                (fullBitmap.height * scale).toInt(), true).also { fullBitmap.recycle() }
        } else fullBitmap
        val top = (bitmap.height * 0.20f).toInt()
        val bottom = (bitmap.height * 0.70f).toInt()
        val right = (bitmap.width * 0.78f).toInt()
        val colorColumns = countColoredColumns(bitmap, top, bottom, right)
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener(analysisExecutor) { result ->
                val lines = result.textBlocks.flatMap { it.lines }
                // Always extract and persist a diagnostic image before market identity checks.
                // Previously the early returns below could prevent any image from reaching Dashboard.
                val earlyVisual = ChartOhlcExtractor.extract(bitmap, lines)
                analyzedFrames += 1
                val earlyCandidateDetails = earlyVisual.diagnosticBoxes.joinToString("\n") { box ->
                    "#${box.sequence} ${if (box.bullish) "BULLISH" else "BEARISH"} box=[${box.left},${box.top},${box.right},${box.bottom}] body=[${box.bodyTop},${box.bodyBottom}] wickTop=${box.top} wickBottom=${box.bottom}"
                }.ifBlank { "Belum ada kandidat candle yang lolos deteksi pixel." }
                val frameLog = (prefs().getString("visual_frame_log", "") ?: "")
                    .lines().filter { it.isNotBlank() }
                    .plus("${System.currentTimeMillis()} analyzed=${analyzedFrames} candidates=${earlyVisual.detectedCandles} roi=chart-only-provisional")
                    .takeLast(5).joinToString("\n")
                prefs().edit()
                    .putInt("analyzed_frames", analyzedFrames)
                    .putInt("detected_candle_candidates", earlyVisual.detectedCandles)
                    .putString("visual_candidate_details", earlyCandidateDetails)
                    .putString("visual_frame_log", frameLog)
                    .putString("processing_status", "OCR SELESAI • FRAME DIANALISIS")
                    .apply()
                android.util.Log.i("SCALP_VISUAL", "FRAME_ANALYZED index=" + analyzedFrames +
                    " candidates=" + earlyVisual.detectedCandles + " marketContextPending=true")
                val earlyImage = renderDiagnosticFrame(bitmap, earlyVisual)
                val earlySaved = earlyImage != null && earlyImage.exists() && earlyImage.length() > 0L
                prefs().edit()
                    .putInt("detected_candle_candidates", earlyVisual.detectedCandles)
                    .putString("visual_diagnostic_image", earlyImage?.absolutePath ?: "")
                    .putString("diagnostic_saved_path", earlyImage?.absolutePath ?: "")
                    .putBoolean("diagnostic_saved_ok", earlySaved)
                    .putLong("diagnostic_saved_ms", if (earlySaved) System.currentTimeMillis() else 0L)
                    .putString("processing_status", if (earlySaved) "FRAME DITERIMA • DIAGNOSTIK TERSIMPAN" else "FRAME DITERIMA • GAGAL MENYIMPAN DIAGNOSTIK")
                    .putString("last_failure_reason", if (earlySaved) "" else "Gambar diagnostik gagal dibuat atau ditulis ke penyimpanan.")
                    .apply()
                val relevant = lines.map { it.text }.filter {
                    it.contains("Crypto", true) ||
                    Regex("(?i)\\b(1m|m1)\\b").containsMatchIn(it) ||
                    Regex("[0-9][,.][0-9]{4,}").containsMatchIn(it)
                }.take(12)
                val marketPrefs = prefs()
                val marketAsset = marketPrefs.getString("market_asset", "Belum terbaca") ?: "Belum terbaca"
                val marketTimeframe = marketPrefs.getString("market_timeframe", "Belum terbaca") ?: "Belum terbaca"
                val marketKey = marketPrefs.getString("market_context_key", "") ?: ""
                val previousMarketKey = marketPrefs.getString("last_visual_market_context", "") ?: ""
                if (marketKey.isBlank() || marketAsset == "Nama aset belum terbaca" ||
                    marketTimeframe == "Timeframe belum terbaca") {
                    marketPrefs.edit()
                        .putString("visual_ohlc_candidate", "Kandidat ditahan: identitas market/timeframe belum terbaca")
                        .putString("ohlc_status", "Menunggu identitas aset dan timeframe yang terbaca jelas.")
                        .putString("axis_calibration_status", "DITAHAN • identitas market/timeframe belum terbaca.")
                        .apply()
                    return@addOnSuccessListener
                }
                if (marketKey != previousMarketKey) {
                    marketPrefs.edit()
                        .putString("last_visual_market_context", marketKey)
                        .putString("visual_ohlc_candidate", "Market berubah ke $marketAsset • $marketTimeframe; kalibrasi ulang")
                        .putLong("last_frame_ms", 0L)
                        .putInt("analyzed_frames", 0)
                        .putInt("axis_price_labels", 0)
                        .putString("axis_calibration_status", "MENUNGGU • market berubah; menanti frame baru untuk kalibrasi.")
                        .putInt("detected_candle_candidates", 0)
                        .putInt("candle_color_columns", 0)
                        .putString("ohlc_status", "Identitas market berubah. Data market sebelumnya dibuang; kalibrasi harga dimulai ulang.")
                        .apply()
                    return@addOnSuccessListener
                }
                val visual = ChartOhlcExtractor.extract(bitmap, result.textBlocks.flatMap { it.lines })
                val candidate = visual.latest
                val diagnosticFile = renderDiagnosticFrame(bitmap, visual)
                val candidateText = candidate?.let {
                    "OHLC visual terbaru: O ${it.open} • H ${it.high} • L ${it.low} • C ${it.close}"
                } ?: "OHLC DITAHAN • ${visual.status} Kandidat pixel: ${visual.detectedCandles}; OHLC lolos: ${visual.candles.size}."
                val candleSeries = visual.candles.takeLast(12).joinToString("\n") { candle ->
                    "#${candle.sequence} x=${candle.xCenter} box=[${candle.boxLeft},${candle.boxTop},${candle.boxRight},${candle.boxBottom}] bodyY=[${candle.bodyTop},${candle.bodyBottom}] color=${if (candle.bullish) "BULLISH" else "BEARISH"} O=${candle.open} H=${candle.high} L=${candle.low} C=${candle.close}"
                }
                val finalCandidateDetails = visual.diagnosticBoxes.joinToString("\n") { box ->
                    "#${box.sequence} bbox=[${box.left},${box.top},${box.right},${box.bottom}] " +
                        "color=${if (box.bullish) "BULLISH" else "BEARISH"} " +
                        "bodyY=[${box.bodyTop},${box.bodyBottom}] " +
                        "wickTop=[${box.left},${box.top}..${box.right},${box.bodyTop}] " +
                        "wickBottom=[${box.left},${box.bodyBottom}..${box.right},${box.bottom}]"
                }
                val status = "Pembacaan visual aktif • 1 frame/detik"
                val detail = "${visual.status} Frame: $analyzedFrames. Kandidat visual bersifat sementara; belum dipakai untuk sinyal sampai skala harga, pemisahan body/wick, identitas M1, dan batas candle tertutup lolos validasi visual."
                prefs().edit()
                    .putString("capture_status", status)
                    .putString("bubble_state", "READING")
                    .putString("ocr_chart_text", relevant.joinToString(" | "))
                    .putInt("candle_color_columns", colorColumns)
                    .putInt("axis_price_labels", visual.axisMarks)
                    .putString("axis_calibration_status", visual.axisCalibrationStatus)
                    .putInt("detected_candle_candidates", visual.detectedCandles)
                    .putString("visual_ohlc_candidate", candidateText)
                    .putString("visual_diagnostic_image", diagnosticFile?.absolutePath ?: "")
                    .putString("visual_ohlc_series", candleSeries)
                    .putString("visual_candidate_details", finalCandidateDetails)
                    .putInt("visual_ohlc_count", visual.candles.size)
                    .putLong("last_frame_ms", System.currentTimeMillis())
                    .putInt("analyzed_frames", analyzedFrames)
                    .putString("ohlc_status", detail)
                    .apply()
            }
            .addOnFailureListener(analysisExecutor) { error ->
                val reason = "OCR gagal: " + error.javaClass.simpleName + ": " + error.message
                prefs().edit()
                    .putString("processing_status", "OCR GAGAL")
                    .putString("last_failure_reason", reason)
                    .putString("capture_status", "Frame diterima tetapi OCR gagal")
                    .apply()
                android.util.Log.e("SCALP_VISUAL", reason)
            }
            .addOnCompleteListener(analysisExecutor) { bitmap.recycle() }
    }

 
    /** Saves a local, user-inspectable frame with chart ROI, candle boxes, indices, and body/wick markers. */
    private fun renderDiagnosticFrame(source: Bitmap, result: ChartOhlcExtractor.Result): File? = runCatching {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; color = Color.CYAN }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE; textSize = 16f; isFakeBoldText = true }
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        val roi = RectF(output.width * 0.008f, output.height * 0.17f, output.width * 0.80f, output.height * 0.76f)
        canvas.drawRect(roi, stroke)
        result.diagnosticBoxes.forEach { box ->
            val bullish = box.bullish
            val color = if (bullish) Color.rgb(40, 220, 110) else Color.rgb(255, 90, 75)
            stroke.color = color
            body.color = Color.YELLOW
            canvas.drawRect(RectF(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat()), stroke)
            canvas.drawLine(box.left.toFloat(), box.bodyTop.toFloat(), box.right.toFloat(), box.bodyTop.toFloat(), body)
            canvas.drawLine(box.left.toFloat(), box.bodyBottom.toFloat(), box.right.toFloat(), box.bodyBottom.toFloat(), body)
            canvas.drawText("#${box.sequence} ${if (bullish) "BULL" else "BEAR"}", box.left.toFloat(), (box.top - 5).coerceAtLeast(18).toFloat(), label.apply { this.color = color })
        }
        val file = File(filesDir, "visual-candle-diagnostic.jpg")
        FileOutputStream(file).use { output.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        output.recycle()
        file
    }.getOrNull()

    private fun countColoredColumns(bitmap: Bitmap, top: Int, bottom: Int, right: Int): Int {
        var count = 0
        for (x in 0 until right step 2) {
            var hits = 0
            for (y in top until bottom step 3) {
                val c = bitmap.getPixel(x, y)
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                if ((g >= 85 && g > r * 1.08 && g > b * 1.03) ||
                    (r >= 110 && r > g * 1.10 && r > b * 1.04)) hits++
            }
            if (hits >= 2) count++
        }
        return count
    }

    private fun toBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val pixelStride = plane.pixelStride
        val paddedWidth = image.width + (plane.rowStride - pixelStride * image.width) / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        val buffer: ByteBuffer = plane.buffer
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val crop = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return crop
    }

    private fun prefs() = getSharedPreferences(PREFS, MODE_PRIVATE)

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "SCALP 4X RY Visual Reader", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(): Notification {
        val stop = Intent(this, VisualScreenCaptureService::class.java).setAction("STOP_CAPTURE")
        val pending = PendingIntent.getService(this, 7414, stop, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("SCALP 4X RY • Pembaca Visual")
            .setContentText("Analisis layar lokal aktif. Tekan Hentikan untuk berhenti.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .addAction(Notification.Action.Builder(null, "Hentikan", pending).build())
            .setOngoing(true).build()
    }

    override fun onDestroy() {
        display?.release(); display = null
        reader?.close(); reader = null
        projection?.stop(); projection = null
        thread?.quitSafely(); thread = null
        runCatching { recognizer.close() }
        analysisExecutor.shutdownNow()
        prefs().edit()
            .putString("capture_status", "Pembacaan visual dihentikan")
            .putString("bubble_state", "STOPPED")
            .apply()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
