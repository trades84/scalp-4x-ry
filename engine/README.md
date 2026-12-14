# Candle Engine — Build 1

Implemented in Python 3.11+ in `engine/candle.py`.

## Responsibilities
- Normalize timezone-aware timestamps to UTC; reject naive timestamps.
- Validate positive, finite OHLC values and candle high/low relationships.
- Require exact minute-aligned M1 open times and explicitly closed candles.
- Create stable candle IDs from normalized symbol + UTC open timestamp.
- Reject duplicate, out-of-order, and missing-interval candles.
- Reject snapshots taken before candle close or after the configured age limit (default 90 seconds).
- Produce frozen `CandleSnapshot` objects so downstream factors can share the same candle identity and captured time.

## Scope and limitations
This is a deterministic ingestion/validation core, not a market-data connector. It does not fetch prices, predict direction, calculate factors, generate BUY/SELL signals, or place orders. The in-memory engine must be connected to a trusted feed adapter in a later build. The 90-second age limit is an initial configurable guard, not a claim about feed latency or trading performance.

## Run
```bash
python -m unittest discover -s tests -v
```
