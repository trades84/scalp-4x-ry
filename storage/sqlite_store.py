"""SQLite signal ledger; intentionally independent of any broker or legacy bot."""
from __future__ import annotations

from dataclasses import asdict
from datetime import datetime, timezone
import json
import sqlite3
from pathlib import Path
from threading import RLock

from application.service import SignalRecord


class SQLiteSignalStore:
    def __init__(self, path: str | Path = "data/scalp4xry.sqlite3") -> None:
        self.path = str(path)
        if self.path != ":memory:":
            Path(self.path).parent.mkdir(parents=True, exist_ok=True)
        self._lock = RLock()
        self._connection = sqlite3.connect(self.path, check_same_thread=False)
        self._connection.row_factory = sqlite3.Row
        self._connection.execute("PRAGMA foreign_keys = ON")
        self._initialize()

    def _initialize(self) -> None:
        with self._connection:
            self._connection.execute("""
                CREATE TABLE IF NOT EXISTS signal_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    symbol TEXT NOT NULL,
                    timeframe TEXT NOT NULL CHECK(timeframe = 'M1'),
                    candle_id TEXT NOT NULL UNIQUE,
                    candle_open_time TEXT NOT NULL,
                    entry_reference_price REAL NOT NULL CHECK(entry_reference_price > 0),
                    evaluated_at TEXT NOT NULL,
                    decision TEXT NOT NULL CHECK(decision IN ('BUY','SELL','WAIT')),
                    buy_score REAL NOT NULL,
                    sell_score REAL NOT NULL,
                    score_margin REAL NOT NULL,
                    aligned_factors INTEGER NOT NULL,
                    reason TEXT NOT NULL,
                    details_json TEXT NOT NULL
                )
            """)
            self._connection.execute("""
                CREATE INDEX IF NOT EXISTS idx_signal_history_symbol_time
                ON signal_history(symbol, candle_open_time DESC)
            """)
            self._connection.execute("""
                CREATE TABLE IF NOT EXISTS signal_outcomes (
                    candle_id TEXT PRIMARY KEY REFERENCES signal_history(candle_id),
                    horizon_candles INTEGER NOT NULL CHECK(horizon_candles > 0),
                    evaluated_at TEXT NOT NULL,
                    exit_reference_price REAL NOT NULL CHECK(exit_reference_price > 0),
                    move_bps REAL NOT NULL,
                    outcome TEXT NOT NULL CHECK(outcome IN ('WIN','LOSS','NEUTRAL','NOT_APPLICABLE'))
                )
            """)

    @staticmethod
    def _details(record: SignalRecord) -> str:
        return json.dumps({
            "factor_results": [asdict(item) for item in record.factor_results],
            "weighted_score": {
                "buy_score": record.weighted_score.buy_score,
                "sell_score": record.weighted_score.sell_score,
                "contributions": record.weighted_score.contributions,
            },
            "decision": {
                "score_margin": record.decision.score_margin,
                "aligned_factors": record.decision.aligned_factors,
                "aligned_factor_names": record.decision.aligned_factor_names,
            },
        }, sort_keys=True, separators=(",", ":"))

    def save_signal(self, record: SignalRecord) -> bool:
        """Return False for an already-recorded candle; never overwrite its analysis."""
        with self._lock, self._connection:
            cursor = self._connection.execute("""
                INSERT OR IGNORE INTO signal_history (
                    symbol, timeframe, candle_id, candle_open_time,
                    entry_reference_price, evaluated_at, decision, buy_score,
                    sell_score, score_margin, aligned_factors, reason, details_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, (
                record.symbol, record.timeframe, record.candle_id,
                record.candle_open_time, record.entry_reference_price,
                record.evaluated_at, record.decision.decision.value,
                record.decision.buy_score, record.decision.sell_score,
                record.decision.score_margin, record.decision.aligned_factors,
                record.decision.reason, self._details(record),
            ))
            return cursor.rowcount == 1

    def get_signal(self, candle_id: str) -> dict | None:
        row = self._connection.execute(
            "SELECT * FROM signal_history WHERE candle_id = ?", (candle_id,)
        ).fetchone()
        return dict(row) if row else None

    def list_signals(self, *, symbol: str | None = None, limit: int = 100) -> list[dict]:
        if isinstance(limit, bool) or not isinstance(limit, int) or not 1 <= limit <= 1000:
            raise ValueError("limit must be an integer from 1 to 1000")
        if symbol:
            rows = self._connection.execute(
                "SELECT * FROM signal_history WHERE symbol = ? ORDER BY candle_open_time DESC LIMIT ?",
                (symbol.strip().upper(), limit),
            ).fetchall()
        else:
            rows = self._connection.execute(
                "SELECT * FROM signal_history ORDER BY candle_open_time DESC LIMIT ?", (limit,)
            ).fetchall()
        return [dict(row) for row in rows]

    def save_outcome(self, *, candle_id: str, horizon_candles: int,
                     evaluated_at: datetime, exit_reference_price: float,
                     move_bps: float, outcome: str) -> bool:
        if outcome not in {"WIN", "LOSS", "NEUTRAL", "NOT_APPLICABLE"}:
            raise ValueError("unsupported outcome")
        if evaluated_at.tzinfo is None or evaluated_at.utcoffset() is None:
            raise ValueError("evaluated_at must be timezone-aware")
        with self._lock, self._connection:
            cursor = self._connection.execute("""
                INSERT OR IGNORE INTO signal_outcomes
                (candle_id, horizon_candles, evaluated_at, exit_reference_price, move_bps, outcome)
                VALUES (?, ?, ?, ?, ?, ?)
            """, (
                candle_id, horizon_candles,
                evaluated_at.astimezone(timezone.utc).isoformat().replace("+00:00", "Z"),
                exit_reference_price, move_bps, outcome,
            ))
            return cursor.rowcount == 1

    def list_outcomes(self, *, limit: int = 100) -> list[dict]:
        if isinstance(limit, bool) or not isinstance(limit, int) or not 1 <= limit <= 1000:
            raise ValueError("limit must be an integer from 1 to 1000")
        rows = self._connection.execute("""
            SELECT h.symbol, h.candle_id, h.decision, h.entry_reference_price,
                   o.horizon_candles, o.exit_reference_price, o.move_bps,
                   o.outcome, o.evaluated_at
            FROM signal_outcomes o JOIN signal_history h USING(candle_id)
            ORDER BY o.evaluated_at DESC LIMIT ?
        """, (limit,)).fetchall()
        return [dict(row) for row in rows]

    def close(self) -> None:
        self._connection.close()
