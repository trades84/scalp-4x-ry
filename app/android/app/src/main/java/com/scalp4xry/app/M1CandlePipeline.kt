package com.scalp4xry.app

/**
 * Strict hand-off boundary for any future/connected M1 OHLC source.
 *
 * This class deliberately does not derive prices from chart pixels and does
 * not make trading decisions. It accepts only explicitly timestamped,
 * explicitly closed candles and exposes an immutable snapshot to evaluators.
 */
internal data class M1CandleSnapshot(
    val symbol: String,
    val timeframe: String,
    val openTimeEpochMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val receivedAtEpochMs: Long,
    val isClosed: Boolean
) {
    val candleId: String get() = "${symbol.uppercase()}:$openTimeEpochMs"
}

internal sealed interface M1CandleResult {
    data class Accepted(val snapshot: M1CandleSnapshot) : M1CandleResult
    data class Rejected(val reason: String) : M1CandleResult
}

/**
 * Validates candle identity, M1 alignment, OHLC geometry, freshness and order.
 * Same candle IDs can never be evaluated twice by this instance.
 */
internal class M1CandleGate(
    private val maxDeliveryDelayMs: Long = 5_000L
) {
    private var lastAcceptedOpenTimeMs: Long? = null
    private var lastAcceptedId: String? = null

    @Synchronized
    fun accept(candidate: M1CandleSnapshot, nowEpochMs: Long): M1CandleResult {
        fun reject(message: String) = M1CandleResult.Rejected(message)

        if (candidate.symbol.isBlank()) return reject("Simbol kosong")
        if (!candidate.timeframe.equals("M1", ignoreCase = true)) return reject("Timeframe bukan M1")
        if (!candidate.isClosed) return reject("Candle belum tertutup")
        if (candidate.openTimeEpochMs <= 0L || candidate.openTimeEpochMs % 60_000L != 0L) {
            return reject("Timestamp candle tidak tepat pada batas M1")
        }
        if (candidate.receivedAtEpochMs <= 0L || nowEpochMs < candidate.receivedAtEpochMs) {
            return reject("Waktu penerimaan data tidak valid")
        }
        if (nowEpochMs - candidate.receivedAtEpochMs > maxDeliveryDelayMs) {
            return reject("Data OHLC kedaluwarsa")
        }
        if (candidate.receivedAtEpochMs < candidate.openTimeEpochMs + 60_000L) {
            return reject("Candle dinyatakan tertutup sebelum akhir interval M1")
        }

        val prices = listOf(candidate.open, candidate.high, candidate.low, candidate.close)
        if (prices.any { !it.isFinite() || it <= 0.0 }) return reject("Harga OHLC tidak valid")
        if (candidate.high < maxOf(candidate.open, candidate.close, candidate.low)) {
            return reject("High tidak mencakup seluruh harga candle")
        }
        if (candidate.low > minOf(candidate.open, candidate.close, candidate.high)) {
            return reject("Low tidak mencakup seluruh harga candle")
        }

        val normalizedSymbol = candidate.symbol.trim().uppercase()
        val normalized = candidate.copy(symbol = normalizedSymbol, timeframe = "M1")
        if (lastAcceptedId == normalized.candleId) return reject("Candle duplikat")
        val previous = lastAcceptedOpenTimeMs
        if (previous != null && normalized.openTimeEpochMs <= previous) {
            return reject("Candle datang tidak berurutan")
        }
        if (previous != null && normalized.openTimeEpochMs != previous + 60_000L) {
            return reject("Ada celah pada urutan candle M1")
        }

        lastAcceptedId = normalized.candleId
        lastAcceptedOpenTimeMs = normalized.openTimeEpochMs
        return M1CandleResult.Accepted(normalized)
    }

    @Synchronized
    fun reset() {
        lastAcceptedOpenTimeMs = null
        lastAcceptedId = null
    }
}

/**
 * Preparation clock only: the live candle is included in candidate analysis
 * once it reaches 45 seconds. It is never promoted to a final closed candle.
 */
internal object M1PreparationClock {
    enum class Phase { MONITORING, PREPARATION, CANDLE_BOUNDARY }

    fun phase(candleOpenTimeEpochMs: Long, nowEpochMs: Long): Phase {
        if (candleOpenTimeEpochMs <= 0L || nowEpochMs < candleOpenTimeEpochMs) {
            return Phase.MONITORING
        }
        val ageMs = nowEpochMs - candleOpenTimeEpochMs
        return when {
            ageMs >= 60_000L -> Phase.CANDLE_BOUNDARY
            ageMs >= 45_000L -> Phase.PREPARATION
            else -> Phase.MONITORING
        }
    }

    fun ageSeconds(candleOpenTimeEpochMs: Long, nowEpochMs: Long): Long =
        if (candleOpenTimeEpochMs <= 0L || nowEpochMs < candleOpenTimeEpochMs) 0L
        else (nowEpochMs - candleOpenTimeEpochMs) / 1_000L
}
