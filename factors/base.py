"""Shared immutable input and result contracts for factor evaluators."""
from __future__ import annotations

from dataclasses import dataclass
import math

from engine.candle import CandleHistorySnapshot, M1


@dataclass(frozen=True, slots=True)
class FactorContext:
    history: CandleHistorySnapshot

    def __post_init__(self) -> None:
        if not isinstance(self.history, CandleHistorySnapshot):
            raise TypeError("factor context requires a CandleHistorySnapshot")
        if len(self.history.candles) < 2:
            raise ValueError("at least two closed candles are required")
        for left, right in zip(self.history.candles, self.history.candles[1:]):
            if right.open_time - left.open_time != M1:
                raise ValueError("factor input history must be contiguous M1 candles")

    @property
    def candles(self):
        return self.history.candles

    @property
    def candle_id(self) -> str:
        return self.history.candle_id


@dataclass(frozen=True, slots=True)
class FactorResult:
    factor: str
    candle_id: str
    direction: float
    buy_score: float
    sell_score: float
    reason: str

    def __post_init__(self) -> None:
        if not self.factor or not self.candle_id or not self.reason:
            raise ValueError("factor, candle_id, and reason are required")
        if not all(math.isfinite(v) for v in (self.direction, self.buy_score, self.sell_score)):
            raise ValueError("factor scores must be finite")
        if not -1.0 <= self.direction <= 1.0:
            raise ValueError("direction must be between -1 and 1")
        if not 0.0 <= self.buy_score <= 100.0 or not 0.0 <= self.sell_score <= 100.0:
            raise ValueError("BUY and SELL scores must be between 0 and 100")
        if abs((self.buy_score + self.sell_score) - 100.0) > 1e-8:
            raise ValueError("BUY and SELL scores must sum to 100")


def make_result(name: str, context: FactorContext, direction: float, reason: str) -> FactorResult:
    direction = max(-1.0, min(1.0, float(direction)))
    buy = round(50.0 + 50.0 * direction, 4)
    sell = round(50.0 - 50.0 * direction, 4)
    return FactorResult(name, context.candle_id, direction, buy, sell, reason)


def clamp(value: float, low: float = -1.0, high: float = 1.0) -> float:
    return max(low, min(high, value))
