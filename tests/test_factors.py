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


    def test_snr_pivot_is_not_confirmed_until_right_bars_close(self):
        start = datetime(2026, 1, 1, 10, 0, tzinfo=UTC)
        highs = [1.1010, 1.1012, 1.1011, 1.1030, 1.1012, 1.1010, 1.1011]
        lows = [h - 0.0005 for h in highs]
        candles = [Candle("EURUSD", start + timedelta(minutes=i),
                          h - 0.0002, h, lows[i], h - 0.0001)
                   for i, h in enumerate(highs)]
        factor = PriceActionFactor()
        self.assertNotIn(3, [p[0] for p in factor._confirmed_pivots(candles[:5])])
        self.assertIn(3, [p[0] for p in factor._confirmed_pivots(candles)])

    def test_snr_levels_are_built_without_the_evaluated_candle(self):
        context = FactorContext(make_history([1.1000 + i * 0.00001 for i in range(20)]))
        factor = PriceActionFactor()
        zones, _ = factor._zones(context.candles[:-1])
        self.assertTrue(all(zone.last_touch_index < len(context.candles) - 1 for zone in zones))

    def test_price_action_plus_snr_is_deterministic_and_keeps_factor_identity(self):
        context = FactorContext(make_history([1.1000 + i * 0.00001 for i in range(20)]))
        factor = PriceActionFactor()
        first = factor.evaluate(context)
        second = factor.evaluate(context)
        self.assertEqual(first, second)
        self.assertEqual(first.factor, "price_action")
        self.assertIn("SNR:", first.reason)

    def test_snr_does_not_invent_direction_without_repeated_zones(self):
        context = FactorContext(make_history([1.1000 + i * 0.00001 for i in range(20)]))
        factor = PriceActionFactor()
        zones, atr = factor._zones(context.candles[:-1])
        direction, reason = factor._snr_direction(context.candles, zones, atr)
        self.assertEqual(direction, 0.0)
        self.assertIn("no confirmed repeated S/R zone", reason)

    def test_price_action_plus_snr_requires_minimum_history(self):
        context = FactorContext(make_history([1.1 + i * 0.0001 for i in range(10)]))
        with self.assertRaises(ValueError):
            PriceActionFactor().evaluate(context)


    def test_snr_confirms_resistance_breakout_only_on_close(self):
        from factors.evaluators import PriceZone
        candles = make_history([1.1000] * 14 + [1.1005],
                               (1.1001, 1.1006, 1.1000, 1.1005)).candles
        zone = PriceZone(1.1000, 1.0998, 1.1002, 3, 8)
        direction, reason = PriceActionFactor()._snr_direction(candles, [zone], 0.0004)
        self.assertEqual(direction, 0.90)
        self.assertIn("breakout", reason)

    def test_snr_confirms_bearish_resistance_rejection(self):
        from factors.evaluators import PriceZone
        candles = make_history([1.0997] * 14 + [1.0996],
                               (1.0997, 1.1000, 1.0995, 1.0996)).candles
        zone = PriceZone(1.1000, 1.0998, 1.1002, 3, 8)
        direction, reason = PriceActionFactor()._snr_direction(candles, [zone], 0.0004)
        self.assertLess(direction, 0)
        self.assertIn("resistance rejection", reason)

    def test_snr_confirms_bullish_retest_after_breakout(self):
        from factors.evaluators import PriceZone
        candles = make_history([1.0997] * 12 + [1.1005, 1.1005, 1.1004],
                               (1.1005, 1.1006, 1.1001, 1.1004)).candles
        zone = PriceZone(1.1000, 1.0998, 1.1002, 3, 8)
        direction, reason = PriceActionFactor()._snr_direction(candles, [zone], 0.0004)
        self.assertEqual(direction, 0.80)
        self.assertIn("retest", reason)

    def test_snr_confirms_support_breakdown_on_close(self):
        from factors.evaluators import PriceZone
        candles = make_history([1.1005] * 14 + [1.0995],
                               (1.1004, 1.1005, 1.0994, 1.0995)).candles
        zone = PriceZone(1.1000, 1.0998, 1.1002, 3, 8)
        direction, reason = PriceActionFactor()._snr_direction(candles, [zone], 0.0004)
        self.assertEqual(direction, -0.90)
        self.assertIn("breakdown", reason)


if __name__ == "__main__":
    unittest.main()
