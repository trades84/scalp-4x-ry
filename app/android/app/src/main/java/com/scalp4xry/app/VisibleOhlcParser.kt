package com.scalp4xry.app

import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Strict parser for explicitly labelled values exposed by the visible market UI.
 * It refuses unlabeled numbers and never infers a candle timestamp, symbol,
 * timeframe, or closed state.
 */
internal data class VisibleM1Ohlc(
    val symbol: String,
    val openTime: OffsetDateTime,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double? = null
) {
    fun display(): String =
        "$symbol • M1 • O $open • H $high • L $low • C $close"
}

internal object VisibleOhlcParser {
    private val fieldPattern = Regex(
        "^\\s*(symbol|pair|instrument|timeframe|interval|open_time|candle time|timestamp|open|high|low|close|volume|is_closed|candle status|status)\\s*[:=]\\s*(.*?)\\s*$",
        RegexOption.IGNORE_CASE
    )
    private val numberPattern = Regex("^[+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)$")
    private val symbolPattern = Regex("^[A-Z0-9][A-Z0-9._/-]{1,31}$")

    fun parse(visibleValues: List<String>): Result<VisibleM1Ohlc> = runCatching {
        val fields = mutableMapOf<String, String>()
        visibleValues.forEach { raw ->
            val match = fieldPattern.matchEntire(raw.trim()) ?: return@forEach
            val key = canonicalKey(match.groupValues[1])
            val value = match.groupValues[2].trim()
            if (value.isEmpty()) return@forEach
            val previous = fields[key]
            require(previous == null || previous.equals(value, ignoreCase = true)) {
                "Nilai label $key bertentangan"
            }
            fields[key] = value
        }

        fun required(key: String): String =
            requireNotNull(fields[key]) { "Label $key belum terbaca" }

        // Check candle values first so diagnostics identify the actual missing
        // chart data instead of misleadingly reporting a missing instrument label.
        fun price(key: String): Double {
            val raw = required(key)
            require(numberPattern.matches(raw)) { "Format harga $key tidak valid" }
            val value = raw.toDouble()
            require(value.isFinite() && value > 0.0) { "Harga $key harus positif dan finite" }
            return value
        }

        val open = price("open")
        val high = price("high")
        val low = price("low")
        val close = price("close")
        val volume = fields["volume"]?.let { raw ->
            require(numberPattern.matches(raw)) { "Format volume tidak valid" }
            raw.toDouble().also { require(it.isFinite() && it >= 0.0) { "Volume tidak valid" } }
        }

        val openTime = try {
            OffsetDateTime.parse(required("open_time"))
        } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("Waktu candle harus ISO-8601 beserta zona waktu")
        }
        require(openTime.second == 0 && openTime.nano == 0) {
            "Waktu buka candle tidak tepat pada batas menit"
        }

        val closedFlag = fields["is_closed"]?.lowercase()
        val candleStatus = fields["status"]?.lowercase()
        require(closedFlag == null || closedFlag == "true" || closedFlag == "false") {
            "Status is_closed tidak valid"
        }
        require(candleStatus == null || candleStatus == "closed" || candleStatus == "open") {
            "Status candle tidak dikenal"
        }
        require(!(closedFlag == "true" && candleStatus == "open") &&
            !(closedFlag == "false" && candleStatus == "closed")) {
            "Status penutupan candle saling bertentangan"
        }
        val closed = closedFlag == "true" || candleStatus == "closed"
        require(closed) { "Candle belum dinyatakan tertutup" }
        require(required("timeframe").uppercase() == "M1") { "Timeframe bukan M1" }

        val symbol = required("symbol").uppercase()
        require(symbolPattern.matches(symbol)) { "Format simbol tidak valid" }
        require(high >= maxOf(open, low, close)) { "Nilai High tidak konsisten dengan OHLC" }
        require(low <= minOf(open, high, close)) { "Nilai Low tidak konsisten dengan OHLC" }

        VisibleM1Ohlc(symbol, openTime, open, high, low, close, volume)
    }

    private fun canonicalKey(raw: String): String = when (raw.lowercase().replace(" ", "_")) {
        "symbol", "pair", "instrument" -> "symbol"
        "timeframe", "interval" -> "timeframe"
        "open_time", "candle_time", "timestamp" -> "open_time"
        "open" -> "open"
        "high" -> "high"
        "low" -> "low"
        "close" -> "close"
        "volume" -> "volume"
        "is_closed" -> "is_closed"
        "candle_status", "status" -> "status"
        else -> raw.lowercase()
    }
}
