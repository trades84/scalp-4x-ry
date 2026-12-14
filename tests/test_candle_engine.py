import unittest
from dataclasses import FrozenInstanceError
from datetime import datetime, timezone

from engine.candle import (
    Candle, CandleError, CandleGapError, DuplicateCandleError,
    M1CandleEngine, OutOfOrderCandleError, StaleCandleError,
)

UTC = timezone.utc


def candle(minute, **kwargs):
    values = dict(symbol="EURUSD", open_time=datetime(2026, 1, 1, 10, minute, tzinfo=UTC),
                  open=1.1000, high=1.1010, low=1.0990, close=1.1005, is_closed=True)
    values.update(kwargs)
    return Candle(**values)


class CandleValidationTests(unittest.TestCase):
    def test_rejects_naive_timestamp(self):
        with self.assertRaises(CandleError):
            Candle("EURUSD", datetime(2026, 1, 1, 10, 0), 1.1, 1.2, 1.0, 1.15)

    def test_rejects_invalid_ohlc(self):
        with self.assertRaises(CandleError):
            candle(0, high=1.09)

    def test_rejects_boolean_ohlc_even_through_internal_constructor(self):
        for field in ("open", "high", "low", "close"):
            with self.subTest(field=field), self.assertRaises(CandleError):
                candle(0, **{field: True})

    def test_rejects_boolean_volume(self):
        with self.assertRaises(CandleError):
            candle(0, volume=True)

    def test_rejects_non_finite_ohlc(self):
        for value in (float("nan"), float("inf"), float("-inf")):
            with self.subTest(value=value), self.assertRaises(CandleError):
                candle(0, close=value)

    def test_rejects_incomplete_candle(self):
        with self.assertRaises(CandleError):
            candle(0, is_closed=False)

    def test_normalizes_symbol_and_utc(self):
        item = candle(0, symbol=" eurusd ")
        self.assertEqual(item.symbol, "EURUSD")
        self.assertEqual(item.open_time.tzinfo, UTC)

    def test_candle_is_immutable(self):
        item = candle(0)
        with self.assertRaises(FrozenInstanceError):
            item.close = 1.2


class M1EngineTests(unittest.TestCase):
    def setUp(self):
        self.engine = M1CandleEngine(max_age_seconds=90)

    def test_accepts_consecutive_candles(self):
        self.engine.ingest(candle(0))
        self.assertEqual(self.engine.ingest(candle(1)).open_time.minute, 1)

    def test_rejects_duplicate(self):
        item = candle(0)
        self.engine.ingest(item)
        with self.assertRaises(DuplicateCandleError):
            self.engine.ingest(item)

    def test_rejects_out_of_order(self):
        self.engine.ingest(candle(1))
        with self.assertRaises(OutOfOrderCandleError):
            self.engine.ingest(candle(0))

    def test_rejects_missing_interval(self):
        self.engine.ingest(candle(0))
        with self.assertRaises(CandleGapError):
            self.engine.ingest(candle(2))

    def test_snapshot_age_and_identity(self):
        item = candle(0)
        self.engine.ingest(item)
        snap = self.engine.snapshot("eurusd", datetime(2026, 1, 1, 10, 1, 30, tzinfo=UTC))
        self.assertEqual(snap.candle_id, item.candle_id)
        self.assertEqual(snap.age_seconds, 30)

    def test_rejects_stale_snapshot(self):
        self.engine.ingest(candle(0))
        with self.assertRaises(StaleCandleError):
            self.engine.snapshot("EURUSD", datetime(2026, 1, 1, 10, 3, tzinfo=UTC))

    def test_rejects_snapshot_before_close(self):
        self.engine.ingest(candle(0))
        with self.assertRaises(CandleError):
            self.engine.snapshot("EURUSD", datetime(2026, 1, 1, 10, 0, 59, tzinfo=UTC))

    def test_gap_does_not_advance_latest_candle(self):
        first = candle(0)
        self.engine.ingest(first)
        with self.assertRaises(CandleGapError):
            self.engine.ingest(candle(2))
        self.assertEqual(self.engine.latest_candle("EURUSD"), first)


if __name__ == "__main__":
    unittest.main()
