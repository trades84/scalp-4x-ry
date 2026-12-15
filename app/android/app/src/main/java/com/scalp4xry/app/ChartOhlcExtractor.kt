package com.scalp4xry.app

import android.graphics.Bitmap
import com.google.mlkit.vision.text.Text
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Extracts candle pixels and maps them to prices only after price-axis validation. */
internal object ChartOhlcExtractor {
    data class Candle(val xCenter: Int, val open: Double, val high: Double, val low: Double, val close: Double, val bullish: Boolean, val sequence: Int = 0, val boxLeft: Int = 0, val boxTop: Int = 0, val boxRight: Int = 0, val boxBottom: Int = 0, val bodyTop: Int = 0, val bodyBottom: Int = 0)
    data class CandleBox(val sequence: Int, val left: Int, val top: Int, val right: Int, val bottom: Int, val bodyTop: Int, val bodyBottom: Int, val bullish: Boolean)
    data class Result(val axisMarks: Int, val detectedCandles: Int, val latest: Candle?, val status: String, val candles: List<Candle> = emptyList(), val axisCalibrationStatus: String = "MENUNGGU • menanti frame dan label harga sumbu kanan.", val diagnosticBoxes: List<CandleBox> = emptyList())
    private data class Mark(val y: Double, val price: Double, val left: Int)
    private data class PixelColumn(val x: Int, val ys: IntArray, val green: Int, val red: Int) {
        val direction: Int get() = if (green > red) 1 else -1
        val minY: Int get() = ys.firstOrNull() ?: 0
        val maxY: Int get() = ys.lastOrNull() ?: 0
    }
    internal data class CandlePixels(val xCenter: Int, val leftX: Int, val rightX: Int, val highY: Int, val lowY: Int, val bodyTopY: Int, val bodyBottomY: Int, val bullish: Boolean)
    internal data class AxisLabel(val yPx: Double, val price: Double)
    internal data class AxisCalibration(val originY: Double, val originPrice: Double, val pricePerPixel: Double, val inlierCount: Int, val totalLabels: Int, val maxResidualPx: Double, val meanResidualPx: Double, val verticalSpanPx: Double) {
        fun priceAt(yPx: Double): Double = originPrice + (yPx - originY) * pricePerPixel
    }

    fun extract(bitmap: Bitmap, lines: List<Text.Line>): Result {
        if (bitmap.width < 120 || bitmap.height < 240) return Result(0, 0, null, "Resolusi tangkapan layar terlalu kecil.")
        val plotTop = (bitmap.height * 0.17f).toInt().coerceAtLeast(0)
        val plotBottom = (bitmap.height * 0.75f).toInt().coerceAtMost(bitmap.height - 1)
        val axisBandLeft = (bitmap.width * 0.78f).toInt()

        // Only numeric OCR lines in the right-side price-axis strip can calibrate price.
        val marks = lines.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            if (box.centerX() < axisBandLeft || box.centerY() !in plotTop..plotBottom) return@mapNotNull null
            val price = parsePrice(line.text) ?: return@mapNotNull null
            Mark(box.centerY().toDouble(), price, box.left)
        }.distinctBy { (it.y / 3.0).toInt() to it.price }.sortedBy { it.y }

        // Fixed chart geometry prevents unrelated OCR text from shrinking/cropping the plot.
        val axisLeft = marks.minOfOrNull { it.left } ?: axisBandLeft
        val roiLeft = (bitmap.width * 0.008f).toInt().coerceAtLeast(0)
        val roiRight = min((bitmap.width * 0.80f).toInt(), (axisLeft - 4).coerceAtLeast(roiLeft + 80))
            .coerceAtMost(bitmap.width - 1)

        val calibration = if (marks.size >= 3) calibrateAxis(marks.map { AxisLabel(it.y, it.price) }) else null
        val axisCalibrationStatus = when {
            marks.size < 5 -> "MENUNGGU VALIDASI FRAME • perlu minimal 5 label harga; terdeteksi ${marks.size}."
            calibration == null -> "DITOLAK • label harga tidak membentuk skala linear yang konsisten."
            calibration.inlierCount < 5 || calibration.inlierCount.toDouble() / calibration.totalLabels < 0.80 ->
                "DITOLAK • hanya ${calibration.inlierCount}/${calibration.totalLabels} label konsisten."
            calibration.maxResidualPx > 3.0 || calibration.meanResidualPx > 1.5 ->
                "DITOLAK • residual melebihi batas."
            else -> "VALIDASI FRAME LULUS • ${calibration.inlierCount}/${calibration.totalLabels} label cocok; residual maks ${calibration.maxResidualPx} px, rata-rata ${calibration.meanResidualPx} px; rentang ${calibration.verticalSpanPx} px. Akurasi harga absolut belum dibandingkan dengan crosshair."
        }
        val pixelCandles = detectCandlePixels(bitmap, roiLeft, roiRight, plotTop, plotBottom)
        val diagnosticBoxes = pixelCandles.sortedBy { it.xCenter }.mapIndexed { index, px -> CandleBox(index + 1, px.leftX, px.highY, px.rightX, px.lowY, px.bodyTopY, px.bodyBottomY, px.bullish) }
        if (pixelCandles.size < 8) {
            return Result(marks.size, pixelCandles.size, null,
                "Hanya ${pixelCandles.size} bentuk candle terdeteksi pada area grafik; OHLC ditahan. Minimalkan panel agar grafik tidak tertutup.", axisCalibrationStatus = axisCalibrationStatus, diagnosticBoxes = diagnosticBoxes)
        }
        if (marks.size < 5 || calibration == null || calibration.inlierCount < 5 || calibration.inlierCount.toDouble() / calibration.totalLabels < 0.80 || calibration.maxResidualPx > 3.0 || calibration.meanResidualPx > 1.5) return Result(
            marks.size, pixelCandles.size, null,
            if (marks.size < 3) "Bentuk candle terdeteksi, tetapi minimal tiga label harga sumbu kanan diperlukan untuk konversi ke harga."
            else "Kalibrasi ditolak: label harga tidak membentuk skala linear yang konsisten.",
            axisCalibrationStatus = axisCalibrationStatus, diagnosticBoxes = diagnosticBoxes
        )

        // A valid linear fit is not enough if it relies on extrapolating far
        // beyond the labelled price-axis region. Reject such frames.
        val axisMinY = marks.minOf { it.y }
        val axisMaxY = marks.maxOf { it.y }
        val axisSpan = (axisMaxY - axisMinY).coerceAtLeast(1.0)
        val allowedTop = axisMinY - axisSpan * 0.12
        val allowedBottom = axisMaxY + axisSpan * 0.12
        val candles = pixelCandles.mapNotNull { px ->
            if (px.highY < allowedTop || px.lowY > allowedBottom) return@mapNotNull null
            if (px.bodyTopY > px.bodyBottomY || px.bodyTopY < px.highY - 2 ||
                px.bodyBottomY > px.lowY + 2) return@mapNotNull null
            val high = calibration.priceAt(px.highY.toDouble())
            val low = calibration.priceAt(px.lowY.toDouble())
            val bodyTop = calibration.priceAt(px.bodyTopY.toDouble())
            val bodyBottom = calibration.priceAt(px.bodyBottomY.toDouble())
            val open = if (px.bullish) bodyBottom else bodyTop
            val close = if (px.bullish) bodyTop else bodyBottom
            val values = listOf(open, high, low, close)
            if (!values.all { it.isFinite() && it > 0.0 }) return@mapNotNull null
            val tolerance = max(abs(high - low) * 0.015, abs(calibration.pricePerPixel) * 2.0)
            if (high + tolerance < max(open, close) || low - tolerance > min(open, close)) return@mapNotNull null
            if (high < low) return@mapNotNull null
            Candle(px.xCenter, open, high, low, close, px.bullish, boxLeft = px.leftX, boxTop = px.highY, boxRight = px.rightX, boxBottom = px.lowY, bodyTop = px.bodyTopY, bodyBottom = px.bodyBottomY)
        }.sortedBy { it.xCenter }.mapIndexed { index, candle -> candle.copy(sequence = index + 1) }

        if (candles.size < 8) {
            return Result(marks.size, candles.size, null,
                "Validasi geometri menolak hasil: hanya ${candles.size}/${pixelCandles.size} candle konsisten dengan wick, body, dan area kalibrasi. OHLC ditahan.", axisCalibrationStatus = axisCalibrationStatus, diagnosticBoxes = diagnosticBoxes)
        }

        // Reject implausible horizontal spacing: a merged candle or a large
        // chart gap makes candle-to-minute sequencing unsafe.
        val gaps = candles.zipWithNext { a, b -> b.xCenter - a.xCenter }
        val medianGap = gaps.sorted().let { it[it.size / 2].toDouble() }
        if (medianGap < 2.0 || gaps.any { it < medianGap * 0.45 || it > medianGap * 2.8 }) {
            return Result(marks.size, candles.size, null,
                "Urutan candle visual tidak beraturan; kemungkinan ada candle tergabung/terlewat. OHLC ditahan.", axisCalibrationStatus = axisCalibrationStatus, diagnosticBoxes = diagnosticBoxes)
        }

        return Result(
            marks.size, candles.size, candles.last(),
            "Ekstraksi OHLC visual berhasil untuk ${candles.size} candle; geometri badan/sumbu dan skala harga lolos pemeriksaan internal. Identitas waktu M1 tetap harus dipastikan terpisah.",
            candles,
            axisCalibrationStatus,
            diagnosticBoxes
        )
    }

    /**
     * Group narrow colored chart columns by direction and vertical overlap.
     * A dynamic height bound avoids rejecting tall candles on zoomed charts.
     */
    internal fun detectCandlePixels(bitmap: Bitmap, left: Int, right: Int, top: Int, bottom: Int): List<CandlePixels> {
        val width = right - left + 1
        val height = bottom - top + 1
        if (width < 40 || height < 40) return emptyList()

        val columns = ArrayList<PixelColumn>()
        for (x in 0 until width) {
            val ys = IntArray(height)
            var count = 0
            var green = 0
            var red = 0
            for (y in 0 until height) {
                val kind = candleColor(bitmap.getPixel(left + x, top + y))
                if (kind == 0) continue
                ys[count++] = y
                if (kind > 0) green++ else red++
            }
            if (count < 2 || max(green, red) < 2) continue
            if (min(green, red).toDouble() / max(green, red) > 0.45) continue
            columns.add(PixelColumn(x, ys.copyOf(count), green, red))
        }
        if (columns.isEmpty()) return emptyList()

        val result = mutableListOf<CandlePixels>()
        var run = mutableListOf<PixelColumn>()

        fun flush() {
            if (run.size < 2) { run.clear(); return }
            val minX = run.first().x
            val maxX = run.last().x
            val candleWidth = maxX - minX + 1
            val minY = run.minOf { it.minY }
            val maxY = run.maxOf { it.maxY }
            val candleHeight = maxY - minY + 1
            if (candleWidth !in 3..10 || candleHeight !in 5..height) { run.clear(); return }

            val rowCounts = IntArray(height)
            for (column in run) for (y in column.ys) rowCounts[y]++
            // A candle body is wider than its one-pixel wick. Use a strict majority
            // of the candle columns; narrow 1–2 px detections are rejected above
            // because body and wick cannot be separated reliably at that width.
            // Require a dense horizontal band for the candle body. A loose threshold
            // can mistake overlapping wick pixels or chart artifacts for the body.
            val bodyThreshold = max(2, kotlin.math.ceil(run.size * 0.60).toInt())
            val bodyRows = (minY..maxY).filter { rowCounts[it] >= bodyThreshold }
            if (bodyRows.isEmpty()) { run.clear(); return }

            // The wick/body silhouette must form one vertically connected shape.
            // Reject isolated colored pixels that would corrupt High or Low.
            val supportedRows = (minY..maxY).filter { rowCounts[it] > 0 }
            if (supportedRows.zipWithNext().any { (a, b) -> b - a > 2 }) {
                run.clear(); return
            }

            // Select the longest dense body interval; tolerate one missing row.
            var bestStart = -1
            var bestEnd = -1
            var currentStart = -1
            var previous = -2
            for (y in bodyRows) {
                if (currentStart < 0 || y - previous > 2) {
                    if (currentStart >= 0 && (bestStart < 0 || previous - currentStart > bestEnd - bestStart)) {
                        bestStart = currentStart
                        bestEnd = previous
                    }
                    currentStart = y
                }
                previous = y
            }
            if (currentStart >= 0 && (bestStart < 0 || previous - currentStart > bestEnd - bestStart)) {
                bestStart = currentStart
                bestEnd = previous
            }
            if (bestStart < 0 || bestEnd < bestStart || bestEnd - bestStart + 1 < 2 ||
                bestEnd - bestStart + 1 > candleHeight * 0.85) { run.clear(); return }

            val bullish = run.sumOf { it.green } > run.sumOf { it.red }
            if (run.sumOf { it.green } == run.sumOf { it.red }) { run.clear(); return }
            result.add(CandlePixels(
                xCenter = left + (minX + maxX) / 2,
                leftX = left + minX,
                rightX = left + maxX,
                highY = top + minY,
                lowY = top + maxY,
                bodyTopY = top + bestStart,
                bodyBottomY = top + bestEnd + 1,
                bullish = bullish
            ))
            run.clear()
        }

        for (column in columns) {
            if (run.isEmpty()) { run.add(column); continue }
            val previous = run.last()
            val gap = column.x - previous.x
            val overlapTop = max(previous.minY, column.minY)
            val overlapBottom = min(previous.maxY, column.maxY)
            val overlap = (overlapBottom - overlapTop + 1).coerceAtLeast(0)
            val shorterSpan = min(previous.maxY - previous.minY + 1, column.maxY - column.minY + 1).coerceAtLeast(1)
            val spansOverlap = overlap.toDouble() / shorterSpan >= 0.70
            val sameDirection = previous.direction == column.direction
            // Be conservative: do not bridge missing columns. Adjacent candles can
            // have overlapping vertical ranges, so gap=2 risks merging two bodies.
            if (sameDirection && gap == 1 && spansOverlap && column.x - run.first().x + 1 <= 10) {
                run.add(column)
            } else {
                flush()
                run.add(column)
            }
        }
        flush()
        return result
    }

    /**
     * Calibrate the right price axis using OCR consensus. Residuals are measured
     * in pixels so large nominal prices cannot hide a visibly incorrect fit.
     */
    internal fun calibrateAxis(rawLabels: List<AxisLabel>): AxisCalibration? {
        val labels = rawLabels.filter { it.yPx.isFinite() && it.price.isFinite() && it.price > 0.0 }
            .sortedBy { it.yPx }
        if (labels.size < 3) return null
        if (labels.zipWithNext().any { (a, b) -> b.yPx - a.yPx < 18.0 }) return null
        if (labels.last().yPx - labels.first().yPx < 48.0) return null

        var bestInliers = emptyList<AxisLabel>()
        var bestErrorPx = Double.POSITIVE_INFINITY
        for (i in 0 until labels.lastIndex) {
            for (j in i + 1 until labels.size) {
                val a = labels[i]
                val b = labels[j]
                val dy = b.yPx - a.yPx
                if (dy < 36.0) continue
                val slope = (b.price - a.price) / dy
                if (!slope.isFinite() || slope >= 0.0) continue
                val inliers = labels.filter {
                    abs((a.price + (it.yPx - a.yPx) * slope) - it.price) / abs(slope) <= 4.0
                }
                if (inliers.size < 3) continue
                val errorPx = inliers.sumOf {
                    abs((a.price + (it.yPx - a.yPx) * slope) - it.price) / abs(slope)
                }
                if (inliers.size > bestInliers.size || (inliers.size == bestInliers.size && errorPx < bestErrorPx)) {
                    bestInliers = inliers
                    bestErrorPx = errorPx
                }
            }
        }
        if (bestInliers.size < 3 || bestInliers.size * 3 < labels.size * 2) return null

        // Least-squares refit over consensus labels.
        val meanY = bestInliers.map { it.yPx }.average()
        val meanPrice = bestInliers.map { it.price }.average()
        val varianceY = bestInliers.sumOf { (it.yPx - meanY) * (it.yPx - meanY) }
        if (varianceY <= 0.0) return null
        val covariance = bestInliers.sumOf { (it.yPx - meanY) * (it.price - meanPrice) }
        val slope = covariance / varianceY
        if (!slope.isFinite() || slope >= 0.0) return null
        val provisional = AxisCalibration(meanY, meanPrice, slope, bestInliers.size, labels.size, 0.0, 0.0,
            bestInliers.maxOf { it.yPx } - bestInliers.minOf { it.yPx })
        val residualsPx = bestInliers.map { abs(provisional.priceAt(it.yPx) - it.price) / abs(slope) }
        val maxResidualPx = residualsPx.maxOrNull() ?: return null
        val meanResidualPx = residualsPx.average()
        if (maxResidualPx > 3.0 || meanResidualPx > 1.5) return null
        return provisional.copy(maxResidualPx = maxResidualPx, meanResidualPx = meanResidualPx)
    }

    private fun parsePrice(raw: String): Double? {
        val token = raw.trim().replace(" ", "")
        if (!Regex("^[+]?[0-9][0-9.,]*$").matches(token)) return null
        val separator = max(token.lastIndexOf('.'), token.lastIndexOf(','))
        if (separator < 0 || token.length - separator - 1 < 4) return null
        val normalized = when {
            token.contains(',') && token.contains('.') ->
                if (token.lastIndexOf(',') > token.lastIndexOf('.')) token.replace(".", "").replace(',', '.') else token.replace(",", "")
            token.contains(',') -> token.replace(',', '.')
            else -> token
        }
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    }

    // Relaxed for anti-aliased red/green edges on the observed chart theme.
    private fun candleColor(color: Int): Int {
        val r = (color shr 16) and 255
        val g = (color shr 8) and 255
        val b = color and 255
        val green = g >= 85 && g > r * 1.08 && g > b * 1.03
        val red = r >= 110 && r > g * 1.10 && r > b * 1.04
        return when {
            green && !red -> 1
            red && !green -> -1
            else -> 0
        }
    }
}
