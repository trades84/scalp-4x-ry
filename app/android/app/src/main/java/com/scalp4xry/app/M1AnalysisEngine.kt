package com.scalp4xry.app

import java.time.Instant
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Pure Kotlin port of the existing four-factor Python analysis pipeline.
 * Strategy constants are intentionally fixed; this class has no broker side effects.
 */
internal data class AnalysisCandle(
    val symbol: String,
    val openTimeEpochMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val isClosed: Boolean
) {
    val candleId: String get() = "${symbol.uppercase()}:$openTimeEpochMs"
}

internal data class FactorScore(
    val key: String,
    val direction: Double,
    val buyScore: Double,
    val sellScore: Double,
    val reason: String
)

internal enum class M1Signal { BUY, SELL, WAIT }

internal data class M1AnalysisResult(
    val symbol: String,
    val candleId: String,
    val candleOpenTimeEpochMs: Long,
    val entryReferencePrice: Double,
    val buyScore: Double,
    val sellScore: Double,
    val decision: M1Signal,
    val scoreMargin: Double,
    val alignedFactors: List<String>,
    val factors: List<FactorScore>,
    val reason: String,
    val evaluatedAtEpochMs: Long
)

internal class M1AnalysisEngine {
    companion object {
        const val MINIMUM_SCORE = 70.0
        const val MINIMUM_MARGIN = 15.0
        const val MINIMUM_ALIGNED_FACTORS = 3
        private const val M1_MS = 60_000L
        private val WEIGHTS = linkedMapOf(
            "trend_direction" to 30.0,
            "price_action" to 25.0,
            "momentum" to 25.0,
            "candlestick_confirmation" to 20.0
        )
    }

    fun analyze(history: List<AnalysisCandle>, nowEpochMs: Long): M1AnalysisResult {
        fun wait(reason: String, candle: AnalysisCandle? = history.lastOrNull()) =
            M1AnalysisResult(
                candle?.symbol.orEmpty(), candle?.candleId.orEmpty(),
                candle?.openTimeEpochMs ?: 0L, candle?.close ?: 0.0,
                0.0, 0.0, M1Signal.WAIT, 0.0, emptyList(), emptyList(),
                reason, nowEpochMs
            )

        if (history.size < 13) return wait("Riwayat membutuhkan minimal 13 candle M1 tertutup")
        val candles = history.toList()
        val last = candles.last()
        if (candles.any { !it.isClosed }) return wait("Candle belum tertutup")
        if (candles.any { it.symbol != last.symbol }) return wait("Riwayat mencampur simbol")
        if (candles.any { it.openTimeEpochMs % M1_MS != 0L }) return wait("Timestamp bukan batas M1")
        if (candles.zipWithNext().any { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs != M1_MS }) {
            return wait("Riwayat candle M1 tidak berurutan atau memiliki celah")
        }
        if (nowEpochMs < last.openTimeEpochMs + M1_MS ||
            nowEpochMs - (last.openTimeEpochMs + M1_MS) > 90_000L) {
            return wait("Candle terakhir belum tutup atau data kedaluwarsa")
        }
        if (candles.any { listOf(it.open, it.high, it.low, it.close).any { p -> !p.isFinite() || p <= 0.0 } ||
                it.high < max(it.open, max(it.close, it.low)) ||
                it.low > min(it.open, min(it.close, it.high)) }) {
            return wait("OHLC tidak valid")
        }

        val factors = listOf(
            trend(candles),
            priceAction(candles),
            momentum(candles),
            candlestick(candles)
        )
        if (factors.map { it.key }.toSet() != WEIGHTS.keys) return wait("Hasil faktor tidak lengkap")
        val buy = factors.sumOf { it.buyScore * WEIGHTS.getValue(it.key) / 100.0 }.coerceIn(0.0, 100.0)
        val sell = 100.0 - buy
        val buySide = buy > sell
        val sideScore = if (buySide) buy else sell
        val aligned = factors.filter { if (buySide) it.direction > 0 else it.direction < 0 }.map { it.key }
        val margin = abs(buy - sell)
        val decision = when {
            buy == sell -> M1Signal.WAIT
            sideScore < MINIMUM_SCORE -> M1Signal.WAIT
            margin < MINIMUM_MARGIN -> M1Signal.WAIT
            aligned.size < MINIMUM_ALIGNED_FACTORS -> M1Signal.WAIT
            else -> if (buySide) M1Signal.BUY else M1Signal.SELL
        }
        val reason = when (decision) {
            M1Signal.BUY, M1Signal.SELL -> "${decision.name} lulus ambang skor, margin, keselarasan faktor, dan candle tertutup"
            else -> when {
                buy == sell -> "Skor BUY dan SELL sama"
                sideScore < MINIMUM_SCORE -> "Skor arah ${"%.2f".format(sideScore)} di bawah minimum 70"
                margin < MINIMUM_MARGIN -> "Margin ${"%.2f".format(margin)} di bawah minimum 15"
                else -> "Hanya ${aligned.size} faktor searah; minimum 3"
            }
        }
        return M1AnalysisResult(
            last.symbol, last.candleId, last.openTimeEpochMs, last.close,
            buy, sell, decision, margin, aligned, factors, reason, nowEpochMs
        )
    }

    private fun result(key: String, raw: Double, reason: String): FactorScore {
        val d = raw.coerceIn(-1.0, 1.0)
        return FactorScore(key, d, 50.0 + 50.0 * d, 50.0 - 50.0 * d, reason)
    }

    private fun trend(c: List<AnalysisCandle>): FactorScore {
        val closes = c.map { it.close }
        val fast = closes.takeLast(5).average()
        val slow = closes.takeLast(13).average()
        val direction = ((fast - slow) / (slow * 0.0005)).coerceIn(-1.0, 1.0)
        return result("trend_direction", direction, "SMA5=$fast; SMA13=$slow")
    }

    private data class Zone(val center: Double, val lower: Double, val upper: Double, val touches: Int)
    private fun atr(c: List<AnalysisCandle>): Double {
        val start = max(1, c.size - 14)
        val ranges = (start until c.size).map { i ->
            val x = c[i]; val prev = c[i - 1].close
            max(x.high - x.low, max(abs(x.high - prev), abs(x.low - prev)))
        }
        return if (ranges.isEmpty()) c.last().high - c.last().low else ranges.average()
    }

    private fun zones(c: List<AnalysisCandle>): Pair<List<Zone>, Double> {
        val volatility = atr(c)
        val tolerance = max(volatility * 0.25, c.last().close * 1e-7)
        val pivots = mutableListOf<Triple<Int, Double, String>>()
        for (i in 2 until c.size - 2) {
            val item = c[i]
            if ((i - 2 until i).all { item.high > c[it].high } &&
                (i + 1..i + 2).all { item.high > c[it].high }) pivots += Triple(i, item.high, "high")
            if ((i - 2 until i).all { item.low < c[it].low } &&
                (i + 1..i + 2).all { item.low < c[it].low }) pivots += Triple(i, item.low, "low")
        }
        val clusters = mutableListOf<MutableList<Triple<Int, Double, String>>>()
        pivots.sortedBy { it.second }.forEach { p ->
            val current = clusters.lastOrNull()
            if (current == null || p.second - current.map { it.second }.average() > tolerance) {
                clusters += mutableListOf(p)
            } else current += p
        }
        val found = clusters.mapNotNull { cluster ->
            val accepted = mutableListOf<Triple<Int, Double, String>>()
            var lastIndex = -3
            cluster.sortedBy { it.first }.forEach { p ->
                if (p.first - lastIndex >= 3) { accepted += p; lastIndex = p.first }
            }
            if (accepted.size < 2) null else {
                val center = accepted.map { it.second }.average()
                Zone(center, center - tolerance, center + tolerance, accepted.size)
            }
        }
        return found to volatility
    }

    private fun priceAction(c: List<AnalysisCandle>): FactorScore {
        val current = c.last()
        val prior = c.subList(c.size - 6, c.size - 1)
        val priorHigh = prior.maxOf { it.high }
        val priorLow = prior.minOf { it.low }
        val pa: Double
        val paReason: String
        if (current.close > priorHigh) {
            pa = 1.0; paReason = "close broke above prior 5-candle high"
        } else if (current.close < priorLow) {
            pa = -1.0; paReason = "close broke below prior 5-candle low"
        } else {
            val span = current.high - current.low
            val location = if (span == 0.0) 0.0 else ((current.close - current.low) / span) * 2.0 - 1.0
            val body = if (span == 0.0) 0.0 else (current.close - current.open) / span
            pa = (0.65 * location + 0.35 * body).coerceIn(-1.0, 1.0)
            paReason = "no short breakout; close-location=$location; body=$body"
        }
        val (levels, volatility) = zones(c.dropLast(1))
        val previous = c[c.size - 2]
        var snr = 0.0
        var snrReason = "no confirmed S/R reaction"
        for (z in levels) {
            if (previous.close <= z.upper && current.close > z.upper) {
                snr = 0.90; snrReason = "confirmed resistance breakout at ${z.center} (${z.touches} pivot tests)"; break
            }
            if (previous.close >= z.lower && current.close < z.lower) {
                snr = -0.90; snrReason = "confirmed support breakdown at ${z.center} (${z.touches} pivot tests)"; break
            }
        }
        if (snr == 0.0) {
            for (z in levels) {
                val bullBreak = (1 until c.size - 1).any { c[it - 1].close <= z.upper && c[it].close > z.upper }
                val bearBreak = (1 until c.size - 1).any { c[it - 1].close >= z.lower && c[it].close < z.lower }
                if (bullBreak && previous.close > z.upper && current.low <= z.upper && current.close > z.upper) {
                    snr = 0.80; snrReason = "bullish breakout retest at ${z.center}"; break
                }
                if (bearBreak && previous.close < z.lower && current.high >= z.lower && current.close < z.lower) {
                    snr = -0.80; snrReason = "bearish breakdown retest at ${z.center}"; break
                }
            }
        }
        if (snr == 0.0) {
            val support = levels.filter { it.center <= current.close }.maxByOrNull { it.center }
            if (support != null && current.low <= support.upper && current.close > support.upper) {
                snr = ((current.close - support.upper) / max(volatility, 1e-12)).coerceIn(0.25, 0.75)
                snrReason = "support rejection at ${support.center} (${support.touches} pivot tests)"
            }
            val resistance = levels.filter { it.center >= current.close }.minByOrNull { it.center }
            if (snr == 0.0 && resistance != null && current.high >= resistance.lower && current.close < resistance.lower) {
                snr = -((resistance.lower - current.close) / max(volatility, 1e-12)).coerceIn(0.25, 0.75)
                snrReason = "resistance rejection at ${resistance.center} (${resistance.touches} pivot tests)"
            }
        }
        val direction = if (snr != 0.0) (0.55 * pa + 0.45 * snr).coerceIn(-1.0, 1.0) else pa
        return result("price_action", direction, "PA: $paReason; SNR: $snrReason; zones=${levels.size}")
    }

    private fun momentum(c: List<AnalysisCandle>): FactorScore {
        val reference = c[c.size - 4].close
        val roc = (c.last().close - reference) / reference
        return result("momentum", (roc / 0.0015).coerceIn(-1.0, 1.0), "ROC3=${roc * 100}%")
    }

    private fun candlestick(c: List<AnalysisCandle>): FactorScore {
        val x = c.last()
        val span = x.high - x.low
        if (span <= 0.0) return result("candlestick_confirmation", 0.0, "zero-range candle; no directional confirmation")
        val body = (x.close - x.open) / span
        val closeLocation = ((x.close - x.low) / span) * 2.0 - 1.0
        val upperWick = (x.high - max(x.open, x.close)) / span
        val lowerWick = (min(x.open, x.close) - x.low) / span
        val wickBias = lowerWick - upperWick
        return result("candlestick_confirmation", (0.55 * body + 0.30 * closeLocation + 0.15 * wickBias).coerceIn(-1.0, 1.0),
            "body=$body; close-location=$closeLocation; wick-bias=$wickBias")
    }
}
