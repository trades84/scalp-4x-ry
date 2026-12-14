# SCALP 4X RY — Architecture

## Scope
Independent M1 scalping analysis system. This repository does not connect to the Stockity bot and contains no broker integration or live order execution.

## Processing pipeline
1. A future provider-specific market data adapter maps feed responses to the canonical M1 payload contract in `datafeed/adapter.py`.
2. `CandleSynchronizer` normalizes and validates payloads, then submits them to the M1 candle engine.
3. The candle engine enforces UTC timestamps, OHLC validity, M1 continuity, deduplication, and stale-feed limits.
4. A single immutable `CandleSnapshot` is passed to all four factor evaluators.
5. Factor evaluators return independently auditable BUY and SELL scores.
6. Scoring engine applies the versioned weights.
7. Decision engine checks score threshold, score margin, factor agreement, candle confirmation, and data quality.
8. Signal ledger records the decision and later outcome.

## Implemented in Builds 1–2
- Immutable M1 candle model and OHLC validation.
- UTC normalization and stable candle identity.
- Duplicate, out-of-order, interval-gap, pre-close, and stale-snapshot rejection.
- Provider-neutral adapter protocol and strict canonical payload normalizer.
- Per-symbol synchronization facade and immutable snapshot retrieval.
- Automated Python unit-test workflow.

No actual market-data provider is connected yet. Provider selection and provider-specific mapping must be implemented and tested separately before live feed use.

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
