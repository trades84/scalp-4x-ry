"""Initial deterministic factor formulas for closed M1 candle histories.

These are transparent baseline heuristics for test/demo evaluation, not validated
trading edges. Their parameters are constants here and must not be tuned silently.
"""
from __future__ import annotations

from .base import FactorContext, FactorResult, clamp, make_result


class TrendDirectionFactor:
    name = "trend_direction"
    fast_period = 5
    slow_period = 13
    normalization = 0.0005  # 5 basis points of average price

    def evaluate(self, context: FactorContext) -> FactorResult:
        candles = context.candles
        if len(candles) < self.slow_period:
            raise ValueError(f"trend_direction requires {self.slow_period} candles")
        closes = [c.close for c in candles]
        fast = sum(closes[-self.fast_period:]) / self.fast_period
        slow = sum(closes[-self.slow_period:]) / self.slow_period
        direction = clamp((fast - slow) / (slow * self.normalization))
        return make_result(self.name, context, direction,
                           f"SMA{self.fast_period}={fast:.8f}; SMA{self.slow_period}={slow:.8f}")


class PriceActionFactor:
    name = "price_action"
    breakout_lookback = 5

    def evaluate(self, context: FactorContext) -> FactorResult:
        candles = context.candles
        if len(candles) < self.breakout_lookback + 1:
            raise ValueError(f"price_action requires {self.breakout_lookback + 1} candles")
        current = candles[-1]
        previous = candles[-(self.breakout_lookback + 1):-1]
        prior_high = max(c.high for c in previous)
        prior_low = min(c.low for c in previous)
        if current.close > prior_high:
            direction, reason = 1.0, f"close broke above prior {self.breakout_lookback}-candle high"
        elif current.close < prior_low:
            direction, reason = -1.0, f"close broke below prior {self.breakout_lookback}-candle low"
        else:
            span = current.high - current.low
            location = 0.0 if span == 0 else ((current.close - current.low) / span) * 2.0 - 1.0
            body = 0.0 if span == 0 else (current.close - current.open) / span
            direction = clamp(0.65 * location + 0.35 * body)
            reason = f"no breakout; close-location={location:.3f}; body={body:.3f}"
        return make_result(self.name, context, direction, reason)


class MomentumFactor:
    name = "momentum"
    roc_period = 3
    normalization = 0.0015  # 15 basis points of reference price

    def evaluate(self, context: FactorContext) -> FactorResult:
        candles = context.candles
        if len(candles) < self.roc_period + 1:
            raise ValueError(f"momentum requires {self.roc_period + 1} candles")
        reference = candles[-(self.roc_period + 1)].close
        roc = (candles[-1].close - reference) / reference
        direction = clamp(roc / self.normalization)
        return make_result(self.name, context, direction, f"ROC{self.roc_period}={roc * 100:.4f}%")


class CandlestickConfirmationFactor:
    name = "candlestick_confirmation"

    def evaluate(self, context: FactorContext) -> FactorResult:
        candle = context.candles[-1]
        span = candle.high - candle.low
        if span <= 0:
            direction = 0.0
            reason = "zero-range candle; no directional confirmation"
        else:
            body = (candle.close - candle.open) / span
            close_location = ((candle.close - candle.low) / span) * 2.0 - 1.0
            upper_wick = (candle.high - max(candle.open, candle.close)) / span
            lower_wick = (min(candle.open, candle.close) - candle.low) / span
            wick_bias = lower_wick - upper_wick
            direction = clamp(0.55 * body + 0.30 * close_location + 0.15 * wick_bias)
            reason = (f"body={body:.3f}; close-location={close_location:.3f}; "
                      f"wick-bias={wick_bias:.3f}")
        return make_result(self.name, context, direction, reason)
