"""Read-only dashboard query model, independent of the UI framework."""
from __future__ import annotations


class DashboardQuery:
    """Expose cards, recent history, and market-outcome counts without mutating data."""

    def __init__(self, store) -> None:
        self.store = store

    def snapshot(self, *, symbol: str | None = None, limit: int = 50) -> dict:
        signals = self.store.list_signals(symbol=symbol, limit=limit)
        outcomes = self.store.list_outcomes(limit=1000)
        if symbol:
            outcomes = [item for item in outcomes if item["symbol"] == symbol.strip().upper()]
        counts = {"BUY": 0, "SELL": 0, "WAIT": 0}
        for item in signals:
            counts[item["decision"]] += 1
        outcome_counts = {"WIN": 0, "LOSS": 0, "NEUTRAL": 0, "NOT_APPLICABLE": 0}
        for item in outcomes:
            outcome_counts[item["outcome"]] += 1
        return {
            "project": "SCALP 4X RY",
            "timeframe": "M1",
            "signal_counts": counts,
            "outcome_counts": outcome_counts,
            "signals": signals,
            "outcomes": outcomes,
            "live_market_data_connected": False,
            "broker_execution_enabled": False,
            "outcome_semantics": "forward market movement; not broker trade settlement",
        }
