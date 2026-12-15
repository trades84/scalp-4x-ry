package com.scalp4xry.app

import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime

class SignalAndParserGateTest {
    private fun factors(direction: Double, count: Int = 3) = (0 until count).map {
        FactorEvaluation(StrategyFactor.entries[it], direction, 50.0 + 50.0 * direction,
            50.0 - 50.0 * direction, true, "fixture")
    }

    @Test fun buyRequiresScoreMarginAndThreeAlignedFactors() {
        val engine = SignalDecisionEngine()
        assertEquals(StrategySignal.BUY, engine.decide(85.0, 15.0, factors(1.0)).signal)
        assertEquals(StrategySignal.WAIT, engine.decide(85.0, 15.0, factors(1.0, 2)).signal)
        assertEquals(StrategySignal.WAIT, engine.decide(69.9, 10.0, factors(1.0)).signal)
        assertEquals(StrategySignal.WAIT, engine.decide(80.0, 66.0, factors(1.0)).signal)
    }

    @Test fun sellRequiresThreeAlignedFactors() {
        assertEquals(StrategySignal.SELL,
            SignalDecisionEngine().decide(15.0, 85.0, factors(-1.0)).signal)
    }

    @Test fun invalidScoresAlwaysWait() {
        assertEquals(StrategySignal.WAIT,
            SignalDecisionEngine().decide(Double.NaN, 80.0, factors(-1.0)).signal)
    }

    @Test fun parserRequiresAllExplicitMarketFieldsAndClosedM1() {
        val valid = listOf(
            "symbol: EURUSD",
            "timeframe: M1",
            "open_time: 2026-12-15T09:00:00+07:00",
            "open: 1.1000",
            "high: 1.1010",
            "low: 1.0990",
            "close: 1.1005",
            "is_closed: true"
        )
        val parsed = VisibleOhlcParser.parse(valid).getOrThrow()
        assertEquals("EURUSD", parsed.symbol)
        assertEquals(OffsetDateTime.parse("2026-12-15T09:00:00+07:00"), parsed.openTime)
        assertTrue(parsed.close in parsed.low..parsed.high)
    }

    @Test fun parserRejectsMissingTimestampOpenStateAndBadOhlc() {
        val base = listOf(
            "symbol: EURUSD", "timeframe: M1",
            "open_time: 2026-12-15T09:00:00+07:00",
            "open: 1.1000", "high: 1.1010", "low: 1.0990",
            "close: 1.1005", "is_closed: true"
        )
        assertTrue(VisibleOhlcParser.parse(base.filterNot { it.startsWith("open_time:") }).isFailure)
        assertTrue(VisibleOhlcParser.parse(base.map {
            if (it == "is_closed: true") "is_closed: false" else it
        }).isFailure)
        assertTrue(VisibleOhlcParser.parse(base.map {
            if (it == "high: 1.1010") "high: 1.0995" else it
        }).isFailure)
    }

    @Test fun eachFactorCanBeEvaluatedIndependentlyWithoutChangingCatalog() {
        val candles = (0 until 40).map { i ->
            val close = 1.1000 + i * 0.0001 + (i % 3) * 0.00002
            StrategyCandle("EURUSD", 1_766_000_040_000L + i * 60_000L,
                close - 0.00003, close + 0.00008, close - 0.00008, close,
                1000.0 + i * 5, true)
        }
        assertEquals(10, StrategyFactor.entries.size)
        StrategyFactor.entries.forEach { factor ->
            val evaluation = TenFactorAnalysisEngine().evaluate(
                candles, setOf(factor), mapOf(factor to 100.0),
                candles.last().openTimeEpochMs + 60_000L
            )
            assertEquals(setOf(factor), evaluation.factors.map { it.factor }.toSet())
        }
    }
}
