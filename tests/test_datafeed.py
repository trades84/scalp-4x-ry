import unittest
from datetime import datetime, timezone

from datafeed.adapter import CandlePayloadError, normalize_payload
from datafeed.synchronizer import CandleSynchronizer
from engine.candle import DuplicateCandleError, CandleGapError

UTC = timezone.utc


def payload(minute=0, **updates):
    result = {
        "symbol": "EURUSD",
        "timeframe": "M1",
        "open_time": f"2026-01-01T10:{minute:02d}:00Z",
        "open": "1.1000", "high": "1.1010", "low": "1.0990", "close": "1.1005",
        "volume": "12.5", "is_closed": True,
    }
    result.update(updates)
    return result


class PayloadNormalizationTests(unittest.TestCase):
    def test_normalizes_canonical_payload(self):
        candle = normalize_payload(payload())
        self.assertEqual(candle.symbol, "EURUSD")
        self.assertEqual(candle.open_time, datetime(2026, 1, 1, 10, 0, tzinfo=UTC))
        self.assertEqual(candle.volume, 12.5)

    def test_rejects_missing_field(self):
        data = payload()
        del data["close"]
        with self.assertRaises(CandlePayloadError):
            normalize_payload(data)

    def test_rejects_non_m1(self):
        with self.assertRaises(CandlePayloadError):
            normalize_payload(payload(timeframe="M5"))

    def test_rejects_open_candle(self):
        with self.assertRaises(CandlePayloadError):
            normalize_payload(payload(is_closed=False))

    def test_rejects_naive_timestamp(self):
        with self.assertRaises(CandlePayloadError):
            normalize_payload(payload(open_time="2026-01-01T10:00:00"))

    def test_rejects_invalid_number(self):
        with self.assertRaises(CandlePayloadError):
            normalize_payload(payload(close="not-a-price"))

    def test_rejects_non_mapping(self):
        with self.assertRaises(CandlePayloadError):
            normalize_payload([1, 2, 3])


class SynchronizerTests(unittest.TestCase):
    def setUp(self):
        self.sync = CandleSynchronizer(max_age_seconds=90)

    def test_ingest_then_snapshot(self):
        accepted = self.sync.ingest_payload(payload())
        snap = self.sync.snapshot("EURUSD", datetime(2026, 1, 1, 10, 1, 15, tzinfo=UTC))
        self.assertEqual(snap.candle_id, accepted.candle_id)
        self.assertEqual(snap.age_seconds, 15)

    def test_duplicate_is_rejected(self):
        self.sync.ingest_payload(payload())
        with self.assertRaises(DuplicateCandleError):
            self.sync.ingest_payload(payload())

    def test_gap_is_rejected_without_advancing_state(self):
        first = self.sync.ingest_payload(payload(0))
        with self.assertRaises(CandleGapError):
            self.sync.ingest_payload(payload(2))
        self.assertEqual(self.sync.latest_candle("EURUSD"), first)


    def test_history_snapshot_returns_contiguous_shared_window(self):
        for minute in range(13):
            self.sync.ingest_payload(payload(minute))
        history = self.sync.history_snapshot(
            "EURUSD", limit=13,
            now=datetime(2026, 1, 1, 10, 13, 15, tzinfo=UTC),
        )
        self.assertEqual(len(history.candles), 13)
        self.assertEqual(history.candles[-1].candle_id, history.candle_id)
        self.assertEqual(history.candles[0].open_time.minute, 0)
        self.assertEqual(history.candles[-1].open_time.minute, 12)

    def test_symbols_are_synchronized_independently(self):
        self.sync.ingest_payload(payload())
        second = payload(symbol="GBPUSD")
        self.sync.ingest_payload(second)
        self.assertEqual(self.sync.latest_candle("GBPUSD").symbol, "GBPUSD")


if __name__ == "__main__":
    unittest.main()
