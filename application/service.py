"""Run the locked four-factor pipeline once per immutable M1 snapshot."""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Callable

from engine.candle import CandleHistorySnapshot
from factors import (
    CandlestickConfirmationFactor, FactorContext, FactorResult,
    MomentumFactor, PriceActionFactor, TrendDirectionFactor,
)
from scoring import WeightedScore, WeightedScoringEngine
from signals import DecisionResult, SignalDecisionEngine


@dataclass(frozen=True, slots=True)
class SignalRecord:
    symbol: str
    timeframe: str
    candle_id: str
    candle_open_time: str
    entry_reference_price: float
    evaluated_at: str
    factor_results: tuple[FactorResult, ...]
    weighted_score: WeightedScore
    decision: DecisionResult


@dataclass(frozen=True, slots=True)
class AnalysisResult:
    record: SignalRecord
    stored: bool


class AnalysisService:
    """Coordinates existing evaluators; it does not alter factors or gates."""

    def __init__(self, store, *, clock: Callable[[], datetime] | None = None) -> None:
        self.store = store
        self.clock = clock or (lambda: datetime.now(timezone.utc))
        self.factors = (
            TrendDirectionFactor(),
            PriceActionFactor(),
            MomentumFactor(),
            CandlestickConfirmationFactor(),
        )
        self.scoring = WeightedScoringEngine()
        self.decisions = SignalDecisionEngine(scoring=self.scoring)

    def analyze(self, history: CandleHistorySnapshot) -> AnalysisResult:
        if not isinstance(history, CandleHistorySnapshot):
            raise TypeError("analyze requires one immutable CandleHistorySnapshot")
        context = FactorContext(history)
        results = tuple(factor.evaluate(context) for factor in self.factors)
        if {item.candle_id for item in results} != {history.candle_id}:
            raise ValueError("factor outputs do not share the snapshot candle_id")
        weighted = self.scoring.evaluate(results)
        decision = self.decisions.evaluate(results, candle_is_closed=True, data_valid=True)
        now = self.clock()
        if now.tzinfo is None or now.utcoffset() is None:
            raise ValueError("clock must return a timezone-aware datetime")
        candle = history.snapshot.candle
        record = SignalRecord(
            symbol=candle.symbol,
            timeframe="M1",
            candle_id=history.candle_id,
            candle_open_time=candle.open_time.isoformat().replace("+00:00", "Z"),
            entry_reference_price=float(candle.close),
            evaluated_at=now.astimezone(timezone.utc).isoformat().replace("+00:00", "Z"),
            factor_results=results,
            weighted_score=weighted,
            decision=decision,
        )
        stored = self.store.save_signal(record)
        return AnalysisResult(record=record, stored=stored)
