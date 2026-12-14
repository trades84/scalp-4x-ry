"""Weighted aggregation of the four approved factor outputs.

Weights are explicit and validated; scores are directional evidence, not
probabilities. The engine is deterministic and has no broker/order side effects.
"""
from __future__ import annotations

from dataclasses import dataclass
import math
from typing import Iterable, Mapping

from factors.base import FactorResult


DEFAULT_WEIGHTS: dict[str, float] = {
    "trend_direction": 30.0,
    "price_action": 25.0,
    "momentum": 25.0,
    "candlestick_confirmation": 20.0,
}


@dataclass(frozen=True, slots=True)
class WeightedScore:
    candle_id: str
    buy_score: float
    sell_score: float
    contributions: Mapping[str, Mapping[str, float]]

    def __post_init__(self) -> None:
        if not self.candle_id:
            raise ValueError("candle_id is required")
        if not all(math.isfinite(v) and 0.0 <= v <= 100.0
                   for v in (self.buy_score, self.sell_score)):
            raise ValueError("weighted scores must be finite and within 0..100")
        if abs(self.buy_score + self.sell_score - 100.0) > 1e-6:
            raise ValueError("weighted BUY and SELL scores must sum to 100")


class WeightedScoringEngine:
    """Aggregate one result per configured factor using fixed approved weights."""

    def __init__(self, weights: Mapping[str, float] | None = None) -> None:
        selected = dict(DEFAULT_WEIGHTS if weights is None else weights)
        if set(selected) != set(DEFAULT_WEIGHTS):
            raise ValueError("weights must contain exactly the four approved factor keys")
        if any(not isinstance(v, (int, float)) or isinstance(v, bool)
               or not math.isfinite(v) or v <= 0 for v in selected.values()):
            raise ValueError("each factor weight must be a finite positive number")
        if abs(sum(selected.values()) - 100.0) > 1e-9:
            raise ValueError("factor weights must sum to exactly 100")
        if selected != DEFAULT_WEIGHTS:
            raise ValueError("approved factor weights are locked and cannot be changed")
        self.weights = selected

    def evaluate(self, results: Iterable[FactorResult]) -> WeightedScore:
        items = tuple(results)
        by_name: dict[str, FactorResult] = {}
        for result in items:
            if not isinstance(result, FactorResult):
                raise TypeError("all scoring inputs must be FactorResult instances")
            if result.factor in by_name:
                raise ValueError(f"duplicate factor result: {result.factor}")
            by_name[result.factor] = result
        if set(by_name) != set(self.weights):
            missing = sorted(set(self.weights) - set(by_name))
            extra = sorted(set(by_name) - set(self.weights))
            raise ValueError(f"factor set mismatch; missing={missing}, extra={extra}")
        candle_ids = {result.candle_id for result in items}
        if len(candle_ids) != 1:
            raise ValueError("all factor results must share one candle_id")

        buy_total = 0.0
        sell_total = 0.0
        contributions: dict[str, dict[str, float]] = {}
        for name, weight in self.weights.items():
            result = by_name[name]
            buy = result.buy_score * weight / 100.0
            sell = result.sell_score * weight / 100.0
            buy_total += buy
            sell_total += sell
            contributions[name] = {
                "weight": weight,
                "buy": round(buy, 6),
                "sell": round(sell, 6),
            }
        buy_total = round(buy_total, 6)
        sell_total = round(sell_total, 6)
        # Complementary factor scores guarantee totals of 100 apart from rounding.
        sell_total = round(100.0 - buy_total, 6)
        return WeightedScore(next(iter(candle_ids)), buy_total, sell_total, contributions)
