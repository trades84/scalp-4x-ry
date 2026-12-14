"""Deterministic BUY / SELL / WAIT decision gates.

This module emits analysis decisions only. It never places broker orders.
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from typing import Iterable

from factors.base import FactorResult
from scoring.engine import WeightedScore, WeightedScoringEngine


class Signal(str, Enum):
    BUY = "BUY"
    SELL = "SELL"
    WAIT = "WAIT"


@dataclass(frozen=True, slots=True)
class DecisionConfig:
    minimum_score: float = 70.0
    minimum_score_margin: float = 15.0
    minimum_aligned_factors: int = 3
    require_closed_candle: bool = True
    invalid_data_action: str = "WAIT"

    def __post_init__(self) -> None:
        if not 0.0 <= self.minimum_score <= 100.0:
            raise ValueError("minimum_score must be within 0..100")
        if not 0.0 <= self.minimum_score_margin <= 100.0:
            raise ValueError("minimum_score_margin must be within 0..100")
        if isinstance(self.minimum_aligned_factors, bool) or not 1 <= self.minimum_aligned_factors <= 4:
            raise ValueError("minimum_aligned_factors must be an integer from 1 to 4")
        if self.invalid_data_action != "WAIT":
            raise ValueError("invalid_data_action is fixed to WAIT")


@dataclass(frozen=True, slots=True)
class DecisionResult:
    candle_id: str | None
    decision: Signal
    buy_score: float
    sell_score: float
    score_margin: float
    aligned_factors: int
    aligned_factor_names: tuple[str, ...]
    reason: str


class SignalDecisionEngine:
    """Apply configured score, margin, agreement, and candle-validity gates."""

    def __init__(
        self,
        scoring: WeightedScoringEngine | None = None,
        config: DecisionConfig | None = None,
    ) -> None:
        self.scoring = scoring or WeightedScoringEngine()
        self.config = config or DecisionConfig()

    @staticmethod
    def _wait(candle_id: str | None, reason: str,
              buy: float = 0.0, sell: float = 0.0,
              aligned: tuple[str, ...] = ()) -> DecisionResult:
        return DecisionResult(candle_id, Signal.WAIT, buy, sell,
                              round(abs(buy - sell), 6), len(aligned),
                              aligned, reason)

    def evaluate(
        self,
        results: Iterable[FactorResult],
        *,
        candle_is_closed: bool = True,
        data_valid: bool = True,
    ) -> DecisionResult:
        items = tuple(results)
        candle_id = items[0].candle_id if items else None
        if not data_valid:
            return self._wait(candle_id, "invalid or stale data; decision forced to WAIT")
        if self.config.require_closed_candle and candle_is_closed is not True:
            return self._wait(candle_id, "current M1 candle is not confirmed closed; decision forced to WAIT")
        try:
            weighted: WeightedScore = self.scoring.evaluate(items)
        except (TypeError, ValueError) as exc:
            return self._wait(candle_id, f"factor input validation failed; decision forced to WAIT ({exc})")

        by_name = {item.factor: item for item in items}
        if weighted.buy_score > weighted.sell_score:
            side = Signal.BUY
            aligned = tuple(name for name, item in by_name.items() if item.direction > 0)
            score = weighted.buy_score
        elif weighted.sell_score > weighted.buy_score:
            side = Signal.SELL
            aligned = tuple(name for name, item in by_name.items() if item.direction < 0)
            score = weighted.sell_score
        else:
            return self._wait(weighted.candle_id, "BUY and SELL weighted scores are tied",
                              weighted.buy_score, weighted.sell_score)

        margin = abs(weighted.buy_score - weighted.sell_score)
        if score < self.config.minimum_score:
            return self._wait(weighted.candle_id,
                              f"{side.value} score {score:.2f} below minimum {self.config.minimum_score:.2f}",
                              weighted.buy_score, weighted.sell_score, aligned)
        if margin < self.config.minimum_score_margin:
            return self._wait(weighted.candle_id,
                              f"score margin {margin:.2f} below minimum {self.config.minimum_score_margin:.2f}",
                              weighted.buy_score, weighted.sell_score, aligned)
        if len(aligned) < self.config.minimum_aligned_factors:
            return self._wait(weighted.candle_id,
                              f"only {len(aligned)} factors aligned; minimum is {self.config.minimum_aligned_factors}",
                              weighted.buy_score, weighted.sell_score, aligned)

        return DecisionResult(
            weighted.candle_id, side, weighted.buy_score, weighted.sell_score,
            round(margin, 6), len(aligned), aligned,
            f"{side.value} passed score, margin, aligned-factor, and closed-candle gates",
        )
