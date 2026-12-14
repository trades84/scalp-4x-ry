# SCALP 4X RY — Architecture

## Scope
Independent M1 scalping analysis system. This repository does not connect to the Stockity bot and contains no broker integration or live order execution.

## Processing pipeline
1. A future provider-specific market data adapter maps feed responses to the canonical M1 payload contract in `datafeed/adapter.py`.
2. `CandleSynchronizer` normalizes and validates payloads, then submits them to the M1 candle engine.
3. The candle engine enforces UTC timestamps, OHLC validity, M1 continuity, deduplication, and stale-feed limits.
4. `history_snapshot()` creates one immutable, contiguous closed-candle window ending at the current snapshot.
5. All four factor evaluators receive the same `FactorContext` and return factor name, candle ID, direction, BUY/SELL scores, and reason.
6. The future scoring engine applies the configured weights.
7. The future decision engine checks score threshold, score margin, factor agreement, candle confirmation, and data quality.
8. A future signal ledger records decisions and later outcomes.

## Implemented in Builds 1–3
- Immutable M1 candle model, OHLC validation, UTC normalization, and stable candle identity.
- Duplicate, out-of-order, interval-gap, pre-close, and stale-snapshot rejection.
- Provider-neutral adapter protocol and strict canonical payload normalizer.
- Per-symbol synchronization facade and immutable contiguous history snapshots.
- Four deterministic factor baseline evaluators with auditable outputs.
- Automated Python unit-test workflow.

No actual market-data provider is connected yet. Provider selection and provider-specific mapping must be implemented and tested separately before live feed use.

## Factors and agreed weights
- Trend Direction: 30% — SMA(5) versus SMA(13).
- Price Action: 25% — five-candle breakout or current candle structure.
- Momentum: 25% — three-candle rate of change.
- Candlestick Confirmation: 20% — body, close location, and wick balance.

The weights are preserved from the project specification. The formula baselines are transparent implementation starting points, not validated predictive performance. They must be assessed on historical and demo data before any claim of effectiveness.

## Candle synchronization invariants
- Use UTC timestamps internally.
- Identify each candle by instrument and candle-open timestamp.
- Evaluate only closed candles for the primary decision.
- All four factors in one evaluation must reference the same history snapshot and current candle ID.
- Reject missing intervals, duplicate IDs, stale feeds, invalid OHLC relationships, and out-of-order updates.
- Never silently replace a candle after its evaluation has been committed.

## Decision safety
BUY, SELL, or WAIT must be deterministic and explainable. Invalid data always results in WAIT. A high factor score is not a win probability and does not guarantee an outcome.

## Separation boundary
No imports, shared database, credentials, deployment target, or source-code dependency from the legacy Stockity project.
