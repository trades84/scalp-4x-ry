"""Deterministic factor evaluators for closed M1 candle histories.

Baseline factors are transparent research heuristics, not validated trading edges.
Price Action + SNR uses only confirmed pivots and closed candles available in the
provided immutable snapshot; no future candle is read.
"""
from __future__ import annotations

from dataclasses import dataclass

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


@dataclass(frozen=True, slots=True)
class PriceZone:
    """A clustered S/R level formed only from confirmed historical pivots."""
    center: float
    lower: float
    upper: float
    touches: int
    last_touch_index: int


class PriceActionFactor:
    # Existing factor identity and 25% portfolio weight remain unchanged.
    name = "price_action"
    label = "Price Action + SNR"
    breakout_lookback = 5
    swing_left = 2
    swing_right = 2
    atr_period = 14
    zone_atr_fraction = 0.25
    minimum_zone_touches = 2
    minimum_touch_separation = 3
    history_limit = 60

    @staticmethod
    def _true_range(candle, previous_close: float) -> float:
        return max(candle.high - candle.low,
                   abs(candle.high - previous_close),
                   abs(candle.low - previous_close))

    def _atr(self, candles) -> float:
        ranges = []
        start = max(1, len(candles) - self.atr_period)
        for index in range(start, len(candles)):
            ranges.append(self._true_range(candles[index], candles[index - 1].close))
        return sum(ranges) / len(ranges) if ranges else candles[-1].high - candles[-1].low

    def _confirmed_pivots(self, candles):
        """Return (index, price, kind); right-side bars must already be closed."""
        pivots = []
        first = self.swing_left
        stop = len(candles) - self.swing_right
        for index in range(first, stop):
            item = candles[index]
            left = candles[index - self.swing_left:index]
            right = candles[index + 1:index + self.swing_right + 1]
            if len(right) != self.swing_right:
                continue
            if all(item.high > other.high for other in (*left, *right)):
                pivots.append((index, item.high, "high"))
            if all(item.low < other.low for other in (*left, *right)):
                pivots.append((index, item.low, "low"))
        return pivots

    def _zones(self, candles):
        atr = self._atr(candles)
        tolerance = max(atr * self.zone_atr_fraction, candles[-1].close * 1e-7)
        pivots = sorted(self._confirmed_pivots(candles), key=lambda item: item[1])
        clusters = []
        for pivot in pivots:
            if not clusters or pivot[1] - sum(p[1] for p in clusters[-1]) / len(clusters[-1]) > tolerance:
                clusters.append([pivot])
            else:
                clusters[-1].append(pivot)

        zones = []
        for cluster in clusters:
            accepted = []
            last_index = -self.minimum_touch_separation
            for pivot in sorted(cluster, key=lambda item: item[0]):
                if pivot[0] - last_index >= self.minimum_touch_separation:
                    accepted.append(pivot)
                    last_index = pivot[0]
            if len(accepted) < self.minimum_zone_touches:
                continue
            center = sum(item[1] for item in accepted) / len(accepted)
            zones.append(PriceZone(center, center - tolerance, center + tolerance,
                                   len(accepted), accepted[-1][0]))
        return zones, atr

    def _snr_direction(self, candles, zones, atr):
        current = candles[-1]
        previous = candles[-2]
        # Confirmed S/R levels with repeated independent pivot tests only.
        eligible = [zone for zone in zones if zone.touches >= self.minimum_zone_touches]
        if not eligible:
            return 0.0, "no confirmed repeated S/R zone"

        # Breakout / breakdown on a candle close, never on an intrabar wick alone.
        for zone in eligible:
            if previous.close <= zone.upper and current.close > zone.upper:
                return 0.90, f"confirmed resistance breakout at {zone.center:.8f} ({zone.touches} pivot tests)"
            if previous.close >= zone.lower and current.close < zone.lower:
                return -0.90, f"confirmed support breakdown at {zone.center:.8f} ({zone.touches} pivot tests)"

        # Retest requires evidence of an earlier close-crossing of the level.
        # A first approach from the near side is a rejection, not a retest.
        for zone in eligible:
            prior_bull_break = any(
                candles[index - 1].close <= zone.upper and candles[index].close > zone.upper
                for index in range(1, len(candles) - 1)
            )
            prior_bear_break = any(
                candles[index - 1].close >= zone.lower and candles[index].close < zone.lower
                for index in range(1, len(candles) - 1)
            )
            if prior_bull_break and previous.close > zone.upper and current.low <= zone.upper and current.close > zone.upper:
                return 0.80, f"bullish breakout retest at {zone.center:.8f}"
            if prior_bear_break and previous.close < zone.lower and current.high >= zone.lower and current.close < zone.lower:
                return -0.80, f"bearish breakdown retest at {zone.center:.8f}"

        # Rejection is meaningful only at a repeatedly tested level.
        nearest_support = [z for z in eligible if z.center <= current.close]
        if nearest_support:
            zone = max(nearest_support, key=lambda z: z.center)
            if current.low <= zone.upper and current.close > zone.upper:
                strength = clamp((current.close - zone.upper) / max(atr, 1e-12), 0.25, 0.75)
                return strength, f"support rejection at {zone.center:.8f} ({zone.touches} pivot tests)"
        nearest_resistance = [z for z in eligible if z.center >= current.close]
        if nearest_resistance:
            zone = min(nearest_resistance, key=lambda z: z.center)
            if current.high >= zone.lower and current.close < zone.lower:
                strength = clamp((zone.lower - current.close) / max(atr, 1e-12), 0.25, 0.75)
                return -strength, f"resistance rejection at {zone.center:.8f} ({zone.touches} pivot tests)"
        return 0.0, "no confirmed S/R reaction"

    def evaluate(self, context: FactorContext) -> FactorResult:
        candles = context.candles
        # Preserve the project's established 13-candle shared evaluation window.
        # ATR uses the available trailing sample when fewer than 15 candles exist.
        required = max(13, self.breakout_lookback + 1,
                       self.swing_left + self.swing_right + 2)
        if len(candles) < required:
            raise ValueError(f"price_action_plus_snr requires at least {required} closed M1 candles")
        current = candles[-1]
        previous = candles[-(self.breakout_lookback + 1):-1]
        prior_high = max(c.high for c in previous)
        prior_low = min(c.low for c in previous)
        if current.close > prior_high:
            price_action, pa_reason = 1.0, f"close broke above prior {self.breakout_lookback}-candle high"
        elif current.close < prior_low:
            price_action, pa_reason = -1.0, f"close broke below prior {self.breakout_lookback}-candle low"
        else:
            span = current.high - current.low
            location = 0.0 if span == 0 else ((current.close - current.low) / span) * 2.0 - 1.0
            body = 0.0 if span == 0 else (current.close - current.open) / span
            price_action = clamp(0.65 * location + 0.35 * body)
            pa_reason = f"no short breakout; close-location={location:.3f}; body={body:.3f}"

        # SNR levels are built from the history before the current candle, so the
        # evaluated candle cannot create the level it is being tested against.
        zones, atr = self._zones(candles[:-1])
        snr_direction, snr_reason = self._snr_direction(candles, zones, atr)
        if snr_direction:
            direction = clamp(0.55 * price_action + 0.45 * snr_direction)
        else:
            direction = price_action
        return make_result(self.name, context, direction,
                           f"PA: {pa_reason}; SNR: {snr_reason}; zones={len(zones)}")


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
