package com.scalp4xry.app

import android.graphics.Bitmap
import com.google.mlkit.vision.text.Text
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Extracts candle pixels and maps them to prices only after price-axis validation. */
internal object ChartOhlcExtractor {
    data class Candle(val xCenter: Int, val open: Double, val high: Double, val low: Double, val close: Double, val bullish: Boolean)
    data class Result(val axisMarks: Int, val detectedCandles: Int, val latest: Candle?, val status: String, val candles: List<Candle> = emptyList())
    private data class Mark(val y: Double, val price: Double, val left: Int)
    private data class PixelColumn(val x: Int, val ys: IntArray, val green: Int, val red: Int) {
        val direction: Int get() = if (green > red) 1 else -1
        val minY: Int get() = ys.firstOrNull() ?: 0
        val maxY: Int get() = ys.lastOrNull() ?: 0
    }
    private data class CandlePixels(val xCenter: Int, val highY: Int, val lowY: Int, val bodyTopY: Int, val bodyBottomY: Int, val bullish: Boolean)
    private data class Calibration(val y1: Double, val p1: Double, val slope: Double) {
        fun priceAt(y: Double): Double = p1 + (y - y1) * slope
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

        val pixelCandles = detectCandlePixels(bitmap, roiLeft, roiRight, plotTop, plotBottom)
        if (pixelCandles.size < 8) {
            return Result(marks.size, pixelCandles.size, null,
                "Hanya ${pixelCandles.size} bentuk candle terdeteksi pada area grafik; OHLC ditahan. Minimalkan panel agar grafik tidak tertutup.")
        }
        if (marks.size < 3) {
            return Result(marks.size, pixelCandles.size, null,
                "Bentuk candle terdeteksi, tetapi minimal tiga label harga sumbu kanan diperlukan untuk konversi ke harga.")
        }

        val calibration = calibrate(marks) ?: return Result(
            marks.size, pixelCandles.size, null,
            "Kalibrasi ditolak: minimal tiga label harga harus membentuk skala linear yang konsisten."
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
            val tolerance = max(abs(high - low) * 0.015, abs(calibration.slope) * 2.0)
            if (high + tolerance < max(open, close) || low - tolerance > min(open, close)) return@mapNotNull null
            if (high < low) return@mapNotNull null
            Candle(px.xCenter, open, high, low, close, px.bullish)
        }.sortedBy { it.xCenter }

        if (candles.size < 8) {
            return Result(marks.size, candles.size, null,
                "Validasi geometri menolak hasil: hanya ${candles.size}/${pixelCandles.size} candle konsisten dengan wick, body, dan area kalibrasi. OHLC ditahan.")
        }

        // Reject implausible horizontal spacing: a merged candle or a large
        // chart gap makes candle-to-minute sequencing unsafe.
        val gaps = candles.zipWithNext { a, b -> b.xCenter - a.xCenter }
        val medianGap = gaps.sorted().let { it[it.size / 2].toDouble() }
        if (medianGap < 2.0 || gaps.any { it < medianGap * 0.45 || it > medianGap * 2.8 }) {
            return Result(marks.size, candles.size, null,
                "Urutan candle visual tidak beraturan; kemungkinan ada candle tergabung/terlewat. OHLC ditahan.")
        }

        return Result(
            marks.size, candles.size, candles.last(),
            "Ekstraksi OHLC visual berhasil untuk ${candles.size} candle; geometri badan/sumbu dan skala harga lolos pemeriksaan internal. Identitas waktu M1 tetap harus dipastikan terpisah.",
            candles
        )
    }

    /**
     * Group narrow colored chart columns by direction and vertical overlap.
     * A dynamic height bound avoids rejecting tall candles on zoomed charts.
     */
    private fun detectCandlePixels(bitmap: Bitmap, left: Int, right: Int, top: Int, bottom: Int): List<CandlePixels> {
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

    private fun calibrate(marks: List<Mark>): Calibration? {
        if (marks.size < 3) return null
        var best: Calibration? = null
        var bestInliers = 0
        var bestError = Double.POSITIVE_INFINITY
        for (i in 0 until marks.lastIndex) {
            for (j in i + 1 until marks.size) {
                val a = marks[i]
                val b = marks[j]
                val dy = b.y - a.y
                if (dy < 24.0 || a.price <= b.price) continue
                val slope = (b.price - a.price) / dy
                if (!slope.isFinite() || slope >= 0.0) continue
                val tolerance = max(abs(a.price - b.price) * 0.025, abs(slope) * 12.0)
                var inliers = 0
                var error = 0.0
                for (mark in marks) {
                    val residual = abs((a.price + (mark.y - a.y) * slope) - mark.price)
                    if (residual <= tolerance) { inliers++; error += residual / max(abs(slope), 1e-12) }
                }
                if (inliers > bestInliers || (inliers == bestInliers && error < bestError)) {
                    bestInliers = inliers
                    bestError = error
                    best = Calibration(a.y, a.price, slope)
                }
            }
        }
        val initial = best?.takeIf { bestInliers >= 3 && bestInliers >= (marks.size * 2 + 2) / 3 }
            ?: return null

        // Refit the axis using all consensus labels instead of trusting one OCR pair.
        val inlierTolerance = max(abs(initial.slope) * 12.0, marks.maxOf { it.price } * 0.00002)
        val inliers = marks.filter {
            abs(initial.priceAt(it.y) - it.price) <= inlierTolerance
        }
        if (inliers.size < 3 || inliers.size < (marks.size * 2 + 2) / 3) return null
        val meanY = inliers.map { it.y }.average()
        val meanPrice = inliers.map { it.price }.average()
        val varianceY = inliers.sumOf { (it.y - meanY) * (it.y - meanY) }
        if (varianceY <= 0.0) return null
        val covariance = inliers.sumOf { (it.y - meanY) * (it.price - meanPrice) }
        val fittedSlope = covariance / varianceY
        if (!fittedSlope.isFinite() || fittedSlope >= 0.0) return null
        val fitted = Calibration(meanY, meanPrice, fittedSlope)
        val maxResidual = inliers.maxOf { abs(fitted.priceAt(it.y) - it.price) }
        if (maxResidual > max(abs(fittedSlope) * 8.0, marks.maxOf { it.price } * 0.00001)) return null
        return fitted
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
