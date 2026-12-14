"""Validated, immutable M1 candle ingestion and snapshot creation."""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
import math
from typing import Dict, Optional

UTC = timezone.utc
M1 = timedelta(minutes=1)


class CandleError(ValueError):
    """Base class for invalid or unusable candle data."""


class DuplicateCandleError(CandleError):
    """The same candle identity was received more than once."""


class OutOfOrderCandleError(CandleError):
    """A candle older than the latest accepted candle was received."""


class CandleGapError(CandleError):
    """The feed skipped one or more M1 intervals."""


class StaleCandleError(CandleError):
    """A candle is too old to be used for a current evaluation."""


def _utc(value: datetime | str, field: str) -> datetime:
    if isinstance(value, str):
        raw = value.strip()
        if raw.endswith("Z"):
            raw = raw[:-1] + "+00:00"
        try:
            value = datetime.fromisoformat(raw)
        except ValueError as exc:
            raise CandleError(f"{field} must be an ISO-8601 timestamp") from exc
    if not isinstance(value, datetime) or value.tzinfo is None or value.utcoffset() is None:
        raise CandleError(f"{field} must include a timezone; naive timestamps are rejected")
    return value.astimezone(UTC)


@dataclass(frozen=True, slots=True)
class Candle:
    symbol: str
    open_time: datetime
    open: float
    high: float
    low: float
    close: float
    volume: Optional[float] = None
    is_closed: bool = True

    def __post_init__(self) -> None:
        symbol = self.symbol.strip().upper() if isinstance(self.symbol, str) else ""
        if not symbol:
            raise CandleError("symbol is required")
        object.__setattr__(self, "symbol", symbol)
        object.__setattr__(self, "open_time", _utc(self.open_time, "open_time"))
        if self.open_time.second != 0 or self.open_time.microsecond != 0:
            raise CandleError("M1 open_time must be aligned to an exact minute")
        values = (self.open, self.high, self.low, self.close)
        # bool is a subclass of int in Python, but must never represent market prices.
        if not all(
            isinstance(value, (int, float))
            and not isinstance(value, bool)
            and math.isfinite(value)
            for value in values
        ):
            raise CandleError("OHLC values must be finite numbers (boolean values are invalid)")
        if min(values) <= 0:
            raise CandleError("OHLC values must be greater than zero")
        if self.high < max(self.open, self.close, self.low):
            raise CandleError("high must be >= open, close, and low")
        if self.low > min(self.open, self.close, self.high):
            raise CandleError("low must be <= open, close, and high")
        if self.volume is not None:
            if (
                not isinstance(self.volume, (int, float))
                or isinstance(self.volume, bool)
                or not math.isfinite(self.volume)
                or self.volume < 0
            ):
                raise CandleError("volume must be a finite non-negative number")
        if self.is_closed is not True:
            raise CandleError("only explicitly closed candles may enter the evaluation engine")

    @property
    def close_time(self) -> datetime:
        return self.open_time + M1

    @property
    def candle_id(self) -> str:
        return f"{self.symbol}:{self.open_time.isoformat().replace('+00:00', 'Z')}"


@dataclass(frozen=True, slots=True)
class CandleSnapshot:
    """Immutable evaluation input for the latest closed candle."""
    candle: Candle
    captured_at: datetime
    age_seconds: float

    @property
    def candle_id(self) -> str:
        return self.candle.candle_id


@dataclass(frozen=True, slots=True)
class CandleHistorySnapshot:
    """Immutable contiguous candle history ending at the current snapshot."""
    candles: tuple[Candle, ...]
    snapshot: CandleSnapshot

    def __post_init__(self) -> None:
        if not self.candles or self.candles[-1].candle_id != self.snapshot.candle_id:
            raise CandleError("history must end with its current candle snapshot")
        symbol = self.snapshot.candle.symbol
        for item in self.candles:
            if item.symbol != symbol:
                raise CandleError("history cannot mix symbols")
            if not item.is_closed:
                raise CandleError("history can contain only closed candles")
        for left, right in zip(self.candles, self.candles[1:]):
            if right.open_time - left.open_time != M1:
                raise CandleGapError("history must be contiguous M1 candles")

    @property
    def candle_id(self) -> str:
        return self.snapshot.candle_id


class M1CandleEngine:
    def __init__(self, max_age_seconds: float = 90.0) -> None:
        if (
            isinstance(max_age_seconds, bool)
            or not isinstance(max_age_seconds, (int, float))
            or not math.isfinite(max_age_seconds)
            or max_age_seconds < 0
        ):
            raise ValueError("max_age_seconds must be a finite non-negative number")
        self.max_age_seconds = float(max_age_seconds)
        self._latest: Dict[str, Candle] = {}
        self._history: Dict[str, list[Candle]] = {}
        self._accepted_ids: set[str] = set()

    def ingest(self, candle: Candle) -> Candle:
        if not isinstance(candle, Candle):
            raise TypeError("ingest expects a validated Candle")
        if candle.candle_id in self._accepted_ids:
            raise DuplicateCandleError(f"duplicate candle: {candle.candle_id}")
        previous = self._latest.get(candle.symbol)
        if previous is not None:
            if candle.open_time < previous.open_time:
                raise OutOfOrderCandleError(f"out-of-order candle: {candle.candle_id}")
            if candle.open_time == previous.open_time:
                raise DuplicateCandleError(f"duplicate candle identity: {candle.candle_id}")
            if candle.open_time - previous.open_time != M1:
                raise CandleGapError(
                    f"M1 gap for {candle.symbol}: expected {(previous.open_time + M1).isoformat()}, "
                    f"received {candle.open_time.isoformat()}"
                )
        self._latest[candle.symbol] = candle
        self._history.setdefault(candle.symbol, []).append(candle)
        self._accepted_ids.add(candle.candle_id)
        return candle

    def snapshot(self, symbol: str, now: datetime | str | None = None) -> CandleSnapshot:
        key = symbol.strip().upper()
        if not key or key not in self._latest:
            raise CandleError(f"no accepted candle for symbol: {key or symbol!r}")
        captured = _utc(now or datetime.now(UTC), "now")
        candle = self._latest[key]
        age = (captured - candle.close_time).total_seconds()
        if age < 0:
            raise CandleError("latest candle has not reached its close time")
        if age > self.max_age_seconds:
            raise StaleCandleError(
                f"stale candle {candle.candle_id}: age={age:.3f}s, limit={self.max_age_seconds:.3f}s"
            )
        return CandleSnapshot(candle=candle, captured_at=captured, age_seconds=age)

    def history_snapshot(
        self, symbol: str, limit: int, now: datetime | str | None = None
    ) -> CandleHistorySnapshot:
        if isinstance(limit, bool) or not isinstance(limit, int) or limit < 1:
            raise ValueError("limit must be a positive integer")
        current = self.snapshot(symbol, now=now)
        history = self._history[current.candle.symbol]
        return CandleHistorySnapshot(candles=tuple(history[-limit:]), snapshot=current)

    def latest_candle(self, symbol: str) -> Optional[Candle]:
        return self._latest.get(symbol.strip().upper())
