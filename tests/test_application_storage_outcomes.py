import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

from application import AnalysisService
from engine.candle import Candle, CandleHistorySnapshot, CandleSnapshot
from outcomes import MarketOutcome, OutcomeEvaluator
from signals import Signal
from storage import SQLiteSignalStore

UTC = timezone.utc


def make_history(count=13):
    start = datetime(2026, 1, 1, 10, 0, tzinfo=UTC)
    candles = []
    for i in range(count):
        close = 1.1000 + i * 0.0001
        open_price = close - 0.00005
        candles.append(Candle("EURUSD", start + timedelta(minutes=i),
                              open_price, close + 0.00005, open_price - 0.00005,
                              close, is_closed=True))
    last = candles[-1]
    snap = CandleSnapshot(last, last.close_time + timedelta(seconds=5), 5.0)
    return CandleHistorySnapshot(tuple(candles), snap)


class AnalysisStorageTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.store = SQLiteSignalStore(Path(self.temp.name) / "signals.sqlite3")
        self.service = AnalysisService(
            self.store, clock=lambda: datetime(2026, 1, 1, 11, 0, tzinfo=UTC)
        )

    def tearDown(self):
        self.store.close()
        self.temp.cleanup()

    def test_analysis_records_four_factors_same_candle(self):
        result = self.service.analyze(make_history())
        self.assertTrue(result.stored)
        self.assertEqual(len(result.record.factor_results), 4)
        self.assertEqual({r.candle_id for r in result.record.factor_results},
                         {result.record.candle_id})
        row = self.store.get_signal(result.record.candle_id)
        self.assertEqual(row["timeframe"], "M1")
        self.assertEqual(row["decision"], result.record.decision.decision.value)

    def test_duplicate_candle_is_not_inserted_or_overwritten(self):
        first = self.service.analyze(make_history())
        second = self.service.analyze(make_history())
        self.assertTrue(first.stored)
        self.assertFalse(second.stored)
        self.assertEqual(len(self.store.list_signals()), 1)

    def test_history_can_be_filtered_and_limited(self):
        self.service.analyze(make_history())
        self.assertEqual(len(self.store.list_signals(symbol="EURUSD", limit=10)), 1)
        with self.assertRaises(ValueError):
            self.store.list_signals(limit=0)


class OutcomeTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.store = SQLiteSignalStore(Path(self.temp.name) / "signals.sqlite3")
        self.service = AnalysisService(
            self.store, clock=lambda: datetime(2026, 1, 1, 11, 0, tzinfo=UTC)
        )
        self.record = self.service.analyze(make_history()).record

    def tearDown(self):
        self.store.close()
        self.temp.cleanup()

    def future(self, count, final_close):
        last = make_history().candles[-1]
        candles = []
        for i in range(1, count + 1):
            open_price = last.close if i == 1 else candles[-1].close
            close = final_close if i == count else open_price + 0.00001
            candles.append(Candle(
                "EURUSD", last.open_time + timedelta(minutes=i),
                open_price, max(open_price, close) + 0.00002,
                min(open_price, close) - 0.00002, close,
            ))
        return tuple(candles)

    def test_buy_signal_outcome_uses_forward_close(self):
        # Replace the record decision only for a deterministic direction fixture.
        from dataclasses import replace
        from signals.decision import DecisionResult
        buy_record = replace(self.record, decision=DecisionResult(
            self.record.candle_id, Signal.BUY, 90, 10, 80, 4,
            ("trend_direction", "price_action", "momentum", "candlestick_confirmation"), "fixture"
        ))
        future = self.future(3, self.record.entry_reference_price + 0.0003)
        result = OutcomeEvaluator().evaluate(
            buy_record, future, horizon_candles=3,
            now=future[-1].close_time + timedelta(seconds=1),
        )
        self.assertEqual(result.outcome, MarketOutcome.WIN)
        self.assertGreater(result.move_bps, 0)

    def test_sell_signal_reverses_move_direction(self):
        from dataclasses import replace
        from signals.decision import DecisionResult
        sell_record = replace(self.record, decision=DecisionResult(
            self.record.candle_id, Signal.SELL, 10, 90, 80, 4,
            ("trend_direction", "price_action", "momentum", "candlestick_confirmation"), "fixture"
        ))
        future = self.future(2, self.record.entry_reference_price - 0.0002)
        result = OutcomeEvaluator().evaluate(
            sell_record, future, horizon_candles=2,
            now=future[-1].close_time + timedelta(seconds=1),
        )
        self.assertEqual(result.outcome, MarketOutcome.WIN)

    def test_wait_signal_is_not_a_trade_win_or_loss(self):
        from dataclasses import replace
        from signals.decision import DecisionResult
        wait_record = replace(self.record, decision=DecisionResult(
            self.record.candle_id, Signal.WAIT, 55, 45, 10, 2,
            ("trend_direction", "momentum"), "WAIT fixture"
        ))
        with self.assertRaises(ValueError):
            OutcomeEvaluator().evaluate(
                wait_record, self.future(2, self.record.entry_reference_price),
                horizon_candles=2, now=datetime(2026, 1, 1, 12, tzinfo=UTC)
            )

    def test_outcome_rejects_incomplete_future_horizon(self):
        with self.assertRaises(ValueError):
            OutcomeEvaluator().evaluate(
                self.record, self.future(2, self.record.entry_reference_price),
                horizon_candles=3, now=datetime(2026, 1, 1, 12, tzinfo=UTC)
            )

    def test_outcome_cannot_use_future_candle_before_close(self):
        future = self.future(2, self.record.entry_reference_price + 0.0001)
        with self.assertRaises(ValueError):
            OutcomeEvaluator().evaluate(
                self.record, future, horizon_candles=2,
                now=future[-1].open_time + timedelta(seconds=30)
            )


    def test_dashboard_query_exposes_signal_counts_and_safe_status(self):
        from app.dashboard import DashboardQuery
        self.service.analyze(make_history())
        view = DashboardQuery(self.store).snapshot(symbol="EURUSD")
        self.assertEqual(sum(view["signal_counts"].values()), 1)
        self.assertFalse(view["live_market_data_connected"])
        self.assertFalse(view["broker_execution_enabled"])
        self.assertEqual(view["timeframe"], "M1")


if __name__ == "__main__":
    unittest.main()
