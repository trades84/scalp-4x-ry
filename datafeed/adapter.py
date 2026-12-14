"""Provider-neutral M1 feed contract and strict payload normalization.

A real provider integration must implement CandleFeedAdapter and map its response
into this canonical payload. No network client or broker credentials belong here.
"""
from __future__ import annotations

from typing import Mapping, Optional, Protocol, runtime_checkable

from engine.candle import Candle, CandleError


class CandlePayloadError(ValueError):
    """A provider response does not satisfy the canonical M1 payload contract."""


@runtime_checkable
class CandleFeedAdapter(Protocol):
    """Interface for a future market-data provider adapter.

    Return the latest *closed* M1 candle as a canonical mapping. Implementations
    must not return a currently forming candle as closed.
    """

    def fetch_latest_closed_candle(self, symbol: str) -> Mapping[str, object]:
        ...


def _number(payload: Mapping[str, object], field: str) -> float:
    value = payload.get(field)
    if isinstance(value, bool) or value is None:
        raise CandlePayloadError(f"{field} must be numeric")
    try:
        result = float(value)
    except (TypeError, ValueError) as exc:
        raise CandlePayloadError(f"{field} must be numeric") from exc
    return result


def normalize_payload(payload: Mapping[str, object]) -> Candle:
    """Convert the canonical provider mapping into a validated immutable Candle.

    Required keys: symbol, open_time (ISO-8601 with timezone), open, high,
    low, close, is_closed=True. Optional: volume, timeframe='M1'.
    The timestamp is always the candle OPEN timestamp, never receive time.
    """
    if not isinstance(payload, Mapping):
        raise CandlePayloadError("provider payload must be a mapping")
    required = ("symbol", "open_time", "open", "high", "low", "close", "is_closed")
    missing = [key for key in required if key not in payload]
    if missing:
        raise CandlePayloadError(f"missing required fields: {', '.join(missing)}")
    timeframe = payload.get("timeframe", "M1")
    if timeframe != "M1":
        raise CandlePayloadError("only M1 payloads are accepted")
    if payload.get("is_closed") is not True:
        raise CandlePayloadError("provider must explicitly mark candle is_closed=True")
    symbol = payload.get("symbol")
    open_time = payload.get("open_time")
    if not isinstance(symbol, str) or not symbol.strip():
        raise CandlePayloadError("symbol must be a non-empty string")
    if not isinstance(open_time, str):
        raise CandlePayloadError("open_time must be an ISO-8601 string with timezone")
    volume: Optional[float] = None
    if payload.get("volume") is not None:
        volume = _number(payload, "volume")
    try:
        return Candle(
            symbol=symbol,
            open_time=open_time,
            open=_number(payload, "open"),
            high=_number(payload, "high"),
            low=_number(payload, "low"),
            close=_number(payload, "close"),
            volume=volume,
            is_closed=True,
        )
    except CandleError as exc:
        raise CandlePayloadError(str(exc)) from exc
