# SCALP 4X RY — Initial Architecture

## Scope
Independent M1 scalping analysis system. This scaffold does not connect to the Stockity bot and contains no broker integration or live order execution.

## Processing pipeline
1. Market data adapter supplies timestamped OHLC candles.
2. Candle engine validates, orders, deduplicates, and closes M1 candles.
3. A single immutable candle snapshot is passed to all four factor evaluators.
4. Factor evaluators return independently auditable BUY and SELL scores.
5. Scoring engine applies the versioned weights.
6. Decision engine checks score threshold, score margin, factor agreement, candle confirmation, and data quality.
7. Signal ledger records the decision and later outcome.

## Initial factors and weights
- Trend Direction: 30%
- Price Action: 25%
- Momentum: 25%
- Candlestick Confirmation: 20%

These are provisional configuration values, not validated performance claims.

## Candle synchronization invariants
- Use UTC timestamps internally.
- Identify each candle by instrument and candle-open timestamp.
- Evaluate only closed candles for the primary decision.
- All factors in one evaluation must reference the same candle snapshot ID.
- Reject missing intervals, duplicate IDs, stale feeds, invalid OHLC relationships, and out-of-order updates.
- Never silently replace a candle after its evaluation has been committed.

## Decision safety
BUY, SELL, or WAIT must be deterministic and explainable. Invalid data always results in WAIT. A high score is not a win probability and does not guarantee an outcome.

## Separation boundary
No imports, shared database, credentials, deployment target, or source-code dependency from the legacy Stockity project.
