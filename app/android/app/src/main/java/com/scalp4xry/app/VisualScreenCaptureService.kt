package com.scalp4xry.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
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
    private var calibrationStartedAt = 0L
    private var analyzedFrames = 0
    private val calibrationDurationMs = 180_000L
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
        calibrationStartedAt = System.currentTimeMillis()
        analyzedFrames = 0
        prefs().edit()
            .putLong("calibration_started_at", calibrationStartedAt)
            .putInt("analyzed_frames", 0)
            .putString("capture_status", "Membaca grafik • kalibrasi 00:00 / 03:00")
            .putString("bubble_state", "READING")
            .putString("ohlc_status", "Mengumpulkan frame visual selama 3 menit.")
            .apply()
    }

    private fun analyze(image: Image) {
        val fullBitmap = toBitmap(image) ?: return
        val scale = minOf(1f, 720f / fullBitmap.width.toFloat())
        val bitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(fullBitmap, (fullBitmap.width * scale).toInt(),
                (fullBitmap.height * scale).toInt(), true).also { fullBitmap.recycle() }
        } else fullBitmap
        val top = (bitmap.height * 0.17f).toInt()
        val bottom = (bitmap.height * 0.76f).toInt()
        val right = (bitmap.width * 0.84f).toInt()
        val colorColumns = countColoredColumns(bitmap, top, bottom, right)
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener(analysisExecutor) { result ->
                val lines = result.textBlocks.flatMap { it.lines.map { line -> line.text } }
                val relevant = lines.filter {
                    it.contains("Crypto", true) ||
                    Regex("(?i)\\b(1m|m1)\\b").containsMatchIn(it) ||
                    Regex("[0-9][,.][0-9]{4,}").containsMatchIn(it)
                }.take(12)
                val visual = ChartOhlcExtractor.extract(bitmap, result.textBlocks.flatMap { it.lines })
                val candidate = visual.latest
                val candidateText = candidate?.let {
                    "O ${it.open} • H ${it.high} • L ${it.low} • C ${it.close}"
                } ?: "Belum ada kandidat OHLC"
                analyzedFrames += 1
                val elapsed = (System.currentTimeMillis() - calibrationStartedAt).coerceAtLeast(0L)
                val remaining = (calibrationDurationMs - elapsed).coerceAtLeast(0L)
                val elapsedSeconds = (elapsed / 1000L).coerceAtMost(180L)
                val mm = elapsedSeconds / 60L
                val ss = elapsedSeconds % 60L
                val calibrationDone = remaining == 0L
                val countdown = if (calibrationDone) "3 menit terkumpul" else
                    "kalibrasi %02d:%02d / 03:00".format(mm, ss)
                val status = if (calibrationDone)
                    "Sampel 3 menit terkumpul • verifikasi OHLC masih berjalan"
                else "Membaca grafik • $countdown"
                val detail = if (calibrationDone)
                    "${visual.status} Sampel: $analyzedFrames frame. Belum boleh menjadi sinyal sebelum waktu candle M1 dan status penutupan diverifikasi."
                else "${visual.status} Sampel: $analyzedFrames frame."
                prefs().edit()
                    .putString("capture_status", status)
                    .putString("bubble_state", if (calibrationDone) "CALIBRATION_DONE" else "READING")
                    .putString("ocr_chart_text", relevant.joinToString(" | "))
                    .putInt("candle_color_columns", colorColumns)
                    .putInt("axis_price_labels", visual.axisMarks)
                    .putInt("detected_candle_candidates", visual.detectedCandles)
                    .putString("visual_ohlc_candidate", candidateText)
                    .putLong("last_frame_ms", System.currentTimeMillis())
                    .putInt("analyzed_frames", analyzedFrames)
                    .putString("ohlc_status", detail)
                    .apply()
            }
            .addOnFailureListener(analysisExecutor) {
                prefs().edit().putString("capture_status", "OCR gagal").apply()
            }
            .addOnCompleteListener(analysisExecutor) { bitmap.recycle() }
    }

    private fun countColoredColumns(bitmap: Bitmap, top: Int, bottom: Int, right: Int): Int {
        var count = 0
        for (x in 0 until right step 2) {
            var hits = 0
            for (y in top until bottom step 3) {
                val c = bitmap.getPixel(x, y)
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                if ((g > 105 && g > r * 1.28 && g > b * 1.12) ||
                    (r > 145 && r > g * 1.28 && r > b * 1.15)) hits++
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
