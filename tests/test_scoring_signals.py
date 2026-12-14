import unittest

from factors.base import FactorResult
from scoring.engine import DEFAULT_WEIGHTS, WeightedScoringEngine
from signals import DecisionConfig, Signal, SignalDecisionEngine
from scoring import WeightedScoringEngine as PublicWeightedScoringEngine


def result(name, direction):
    return FactorResult(
        factor=name,
        candle_id="EURUSD:2026-01-01T10:00:00Z",
        direction=direction,
        buy_score=50 + 50 * direction,
        sell_score=50 - 50 * direction,
        reason="test fixture",
    )


class WeightedScoringTests(unittest.TestCase):
    def test_public_package_exports_are_available(self):
        self.assertIs(PublicWeightedScoringEngine, WeightedScoringEngine)
        self.assertIsNotNone(DecisionConfig)
        self.assertIsNotNone(SignalDecisionEngine)

    def setUp(self):
        self.engine = WeightedScoringEngine()
        self.results = [
            result("trend_direction", 1.0),
            result("price_action", 1.0),
            result("momentum", 1.0),
            result("candlestick_confirmation", 1.0),
        ]

    def test_default_weights_are_preserved(self):
        self.assertEqual(DEFAULT_WEIGHTS, {
            "trend_direction": 30.0,
            "price_action": 25.0,
            "momentum": 25.0,
            "candlestick_confirmation": 20.0,
        })

    def test_weighted_scores_for_unanimous_buy(self):
        score = self.engine.evaluate(self.results)
        self.assertEqual(score.buy_score, 100.0)
        self.assertEqual(score.sell_score, 0.0)
        self.assertEqual(score.contributions["price_action"]["weight"], 25.0)

    def test_weighted_scores_for_unanimous_sell(self):
        score = self.engine.evaluate([result(item.factor, -1.0) for item in self.results])
        self.assertEqual(score.buy_score, 0.0)
        self.assertEqual(score.sell_score, 100.0)

    def test_rejects_weights_that_change_approved_spec(self):
        with self.assertRaises(ValueError):
            WeightedScoringEngine({
                "trend_direction": 25, "price_action": 30,
                "momentum": 25, "candlestick_confirmation": 20,
            })

    def test_rejects_missing_duplicate_and_mixed_candle_results(self):
        with self.assertRaises(ValueError):
            self.engine.evaluate(self.results[:-1])
        with self.assertRaises(ValueError):
            self.engine.evaluate(self.results + [self.results[0]])
        mixed = self.results[:-1] + [FactorResult(
            "candlestick_confirmation", "EURUSD:2026-01-01T10:01:00Z",
            1, 100, 0, "mixed candle",
        )]
        with self.assertRaises(ValueError):
            self.engine.evaluate(mixed)


class SignalDecisionTests(unittest.TestCase):
    def setUp(self):
        self.engine = SignalDecisionEngine()

    def test_unanimous_buy_passes_all_gates(self):
        results = [result(name, 1.0) for name in DEFAULT_WEIGHTS]
        decision = self.engine.evaluate(results)
        self.assertEqual(decision.decision, Signal.BUY)
        self.assertEqual(decision.aligned_factors, 4)

    def test_unanimous_sell_passes_all_gates(self):
        results = [result(name, -1.0) for name in DEFAULT_WEIGHTS]
        decision = self.engine.evaluate(results)
        self.assertEqual(decision.decision, Signal.SELL)

    def test_invalid_data_forces_wait(self):
        results = [result(name, 1.0) for name in DEFAULT_WEIGHTS]
        self.assertEqual(self.engine.evaluate(results, data_valid=False).decision, Signal.WAIT)

    def test_open_candle_forces_wait(self):
        results = [result(name, 1.0) for name in DEFAULT_WEIGHTS]
        self.assertEqual(self.engine.evaluate(results, candle_is_closed=False).decision, Signal.WAIT)

    def test_insufficient_aligned_factors_forces_wait(self):
        directions = [1.0, 1.0, -0.1, -0.1]
        results = [result(name, direction)
                   for name, direction in zip(DEFAULT_WEIGHTS, directions)]
        decision = self.engine.evaluate(results)
        self.assertEqual(decision.decision, Signal.WAIT)
        self.assertIn("aligned", decision.reason)

    def test_score_below_threshold_forces_wait(self):
        results = [result("trend_direction", 0.2),
                   result("price_action", 0.2),
                   result("momentum", 0.2),
                   result("candlestick_confirmation", 0.2)]
        decision = self.engine.evaluate(results)
        self.assertEqual(decision.decision, Signal.WAIT)
        self.assertIn("below minimum", decision.reason)

    def test_custom_gate_values_are_validated(self):
        with self.assertRaises(ValueError):
            DecisionConfig(minimum_aligned_factors=5)


if __name__ == "__main__":
    unittest.main()
