"""Evaluate a signal against a later closed M1 candle, never during signal creation."""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone
from enum import Enum
import math

from engine.candle import Candle, M1
from signals import Signal


class MarketOutcome(str, Enum):
    WIN = "WIN"
    LOSS = "LOSS"
    NEUTRAL = "NEUTRAL"
    NOT_APPLICABLE = "NOT_APPLICABLE"


@dataclass(frozen=True, slots=True)
class OutcomeResult:
    candle_id: str
    horizon_candles: int
    entry_reference_price: float
    exit_reference_price: float
    move_bps: float
    outcome: MarketOutcome
    evaluated_at: datetime


class OutcomeEvaluator:
    """Measure directional price movement; this is not a broker trade settlement."""

    def evaluate(self, signal_record, future_candles: tuple[Candle, ...],
                 *, horizon_candles: int = 5,
                 now: datetime | None = None) -> OutcomeResult:
        if isinstance(horizon_candles, bool) or not isinstance(horizon_candles, int) or horizon_candles < 1:
            raise ValueError("horizon_candles must be a positive integer")
        if signal_record.decision.decision == Signal.WAIT:
            raise ValueError("WAIT signals are not classified as trade wins or losses")
        if len(future_candles) != horizon_candles:
            raise ValueError("exactly horizon_candles future closed candles are required")
        entry_time = datetime.fromisoformat(signal_record.candle_open_time.replace("Z", "+00:00"))
        expected_symbol = signal_record.symbol
        previous_open = entry_time
        for candle in future_candles:
            if not isinstance(candle, Candle) or candle.symbol != expected_symbol:
                raise ValueError("future candles must be validated candles for the same symbol")
            if candle.open_time - previous_open != M1:
                raise ValueError("future candles must be contiguous and strictly after signal candle")
            previous_open = candle.open_time
        exit_price = float(future_candles[-1].close)
        entry_price = float(signal_record.entry_reference_price)
        move_bps = (exit_price - entry_price) / entry_price * 10000.0
        if signal_record.decision.decision == Signal.SELL:
            move_bps = -move_bps
        if not math.isfinite(move_bps):
            raise ValueError("outcome movement must be finite")
        outcome = (MarketOutcome.WIN if move_bps > 0 else
                   MarketOutcome.LOSS if move_bps < 0 else MarketOutcome.NEUTRAL)
        evaluated = now or datetime.now(timezone.utc)
        if evaluated.tzinfo is None or evaluated.utcoffset() is None:
            raise ValueError("now must be timezone-aware")
        if evaluated.astimezone(timezone.utc) < future_candles[-1].close_time:
            raise ValueError("outcome cannot be evaluated before the horizon candle has closed")
        return OutcomeResult(
            signal_record.candle_id, horizon_candles, entry_price, exit_price,
            round(move_bps, 6), outcome, evaluated.astimezone(timezone.utc),
        )
