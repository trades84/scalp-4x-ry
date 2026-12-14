import unittest
from datetime import datetime, timedelta, timezone

from engine.candle import Candle, CandleHistorySnapshot, CandleSnapshot
from factors import (
    CandlestickConfirmationFactor, FactorContext, MomentumFactor,
    PriceActionFactor, TrendDirectionFactor,
)

UTC = timezone.utc


def make_history(closes, final_ohlc=None):
    candles = []
    start = datetime(2026, 1, 1, 10, 0, tzinfo=UTC)
    for i, close in enumerate(closes):
        open_price = closes[i - 1] if i else close - 0.0001
        high = max(open_price, close) + 0.0002
        low = min(open_price, close) - 0.0002
        if i == len(closes) - 1 and final_ohlc:
            open_price, high, low, close = final_ohlc
        candles.append(Candle("EURUSD", start + timedelta(minutes=i),
                              open_price, high, low, close, is_closed=True))
    last = candles[-1]
    snap = CandleSnapshot(last, last.close_time + timedelta(seconds=10), 10.0)
    return CandleHistorySnapshot(tuple(candles), snap)


class FactorTests(unittest.TestCase):
    def test_all_factors_share_same_candle_id(self):
        context = FactorContext(make_history([1.1000 + i * 0.0001 for i in range(13)]))
        factors = [TrendDirectionFactor(), PriceActionFactor(), MomentumFactor(), CandlestickConfirmationFactor()]
        results = [factor.evaluate(context) for factor in factors]
        self.assertEqual({r.candle_id for r in results}, {context.candle_id})
        self.assertEqual(len({r.factor for r in results}), 4)

    def test_result_scores_are_complementary_and_bounded(self):
        context = FactorContext(make_history([1.1000 + i * 0.0001 for i in range(13)]))
        for factor in [TrendDirectionFactor(), PriceActionFactor(), MomentumFactor(), CandlestickConfirmationFactor()]:
            result = factor.evaluate(context)
            self.assertGreaterEqual(result.buy_score, 0)
            self.assertLessEqual(result.buy_score, 100)
            self.assertAlmostEqual(result.buy_score + result.sell_score, 100)

    def test_trend_detects_rising_series(self):
        context = FactorContext(make_history([1.1000 + i * 0.0002 for i in range(13)]))
        self.assertGreater(TrendDirectionFactor().evaluate(context).direction, 0)

    def test_momentum_detects_falling_series(self):
        context = FactorContext(make_history([1.1030 - i * 0.0003 for i in range(13)]))
        self.assertLess(MomentumFactor().evaluate(context).direction, 0)

    def test_price_action_detects_upside_breakout(self):
        closes = [1.1000 + i * 0.00001 for i in range(12)] + [1.1040]
        context = FactorContext(make_history(closes, (1.1020, 1.1045, 1.1018, 1.1040)))
        self.assertEqual(PriceActionFactor().evaluate(context).direction, 1.0)

    def test_candle_confirmation_bullish_body(self):
        context = FactorContext(make_history([1.1] * 12 + [1.101], (1.1000, 1.1012, 1.0999, 1.1010)))
        self.assertGreater(CandlestickConfirmationFactor().evaluate(context).direction, 0)

    def test_trend_requires_full_lookback(self):
        context = FactorContext(make_history([1.1 + i * 0.0001 for i in range(5)]))
        with self.assertRaises(ValueError):
            TrendDirectionFactor().evaluate(context)

    def test_history_snapshot_rejects_mixed_or_non_contiguous_input(self):
        history = list(make_history([1.1, 1.1001, 1.1002]).candles)
        broken = Candle("EURUSD", history[-1].open_time + timedelta(minutes=2),
                        1.1002, 1.1004, 1.1001, 1.1003)
        snap = CandleSnapshot(broken, broken.close_time + timedelta(seconds=1), 1)
        with self.assertRaises(ValueError):
            CandleHistorySnapshot(tuple(history + [broken]), snap)


if __name__ == "__main__":
    unittest.main()
