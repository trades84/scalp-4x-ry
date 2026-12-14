"""Single-entry synchronization path from normalized feed data to M1 snapshots."""
from __future__ import annotations

from datetime import datetime
from typing import Mapping

from engine.candle import Candle, CandleHistorySnapshot, CandleSnapshot, M1CandleEngine
from .adapter import normalize_payload


class CandleSynchronizer:
    """Owns the canonical ingestion path used by all downstream evaluators.
n    Feed payloads are accepted once; factors receive one shared history snapshot.
    """

    def __init__(self, max_age_seconds: float = 90.0) -> None:
        self._engine = M1CandleEngine(max_age_seconds=max_age_seconds)

    def ingest_payload(self, payload: Mapping[str, object]) -> Candle:
        candle = normalize_payload(payload)
        return self._engine.ingest(candle)

    def ingest_candle(self, candle: Candle) -> Candle:
        """Allow trusted internal adapters to submit an already validated Candle."""
        return self._engine.ingest(candle)

    def snapshot(self, symbol: str, now: datetime | str | None = None) -> CandleSnapshot:
        return self._engine.snapshot(symbol, now=now)

    def history_snapshot(
        self, symbol: str, limit: int, now: datetime | str | None = None
    ) -> CandleHistorySnapshot:
        """Return one immutable, contiguous M1 history ending at the live snapshot."""
        return self._engine.history_snapshot(symbol, limit=limit, now=now)

    def latest_candle(self, symbol: str) -> Candle | None:
        return self._engine.latest_candle(symbol)
