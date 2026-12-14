# SCALP 4X RY

Four-factor M1 scalping research and signal-analysis project.

> Status: M1 candle engine, provider-neutral feed contract/synchronizer, four factor evaluators including Price Action + SNR, locked weighted scoring, BUY/SELL/WAIT gates, analysis orchestration, SQLite signal ledger, forward market-outcome evaluator, and read-only dashboard query model are implemented. A visual dashboard and live market-data provider are not connected. Broker order execution is disabled.

## Isolation guarantee

This repository is independent from the existing Stockity bot. Do not copy, modify, import, or connect to the legacy bot's source code, formulas, weights, decisions, database, or signal history.

## Initial specification

| Setting | Initial value |
|---|---:|
| Timeframe | M1 |
| Trend Direction | 30% |
| Price Action + SNR | 25% |
| Momentum | 25% |
| Candlestick Confirmation | 20% |
| Score range | 0–100 |
| Decisions | BUY / SELL / WAIT |

Weights are locked to the allocation above. Factor scores are directional heuristic scores, not probabilities of profit.

## Modules

- `app/`: read-only dashboard query model; visual UI pending framework/target selection
- `application/`: one-snapshot four-factor analysis orchestration
- `config/`: versioned configuration
- `data/`: data contracts and safe test fixtures
- `datafeed/`: provider-neutral M1 payload contract and synchronized history snapshots
- `docs/`: architecture and engineering decisions
- `engine/`: M1 candle validation, sequencing, and immutable snapshots
- `factors/`: four independent evaluators, including Price Action + SNR
- `outcomes/`: forward-only market movement classification
- `scoring/`: locked weighted score aggregation
- `signals/`: deterministic BUY/SELL/WAIT decision gates
- `storage/`: independent local SQLite signal and outcome ledger
- `tests/`: unit, integration, and regression tests
- `.github/workflows/`: automated Python tests

## Build 5 behavior

- One immutable closed M1 history snapshot feeds all four factor evaluators.
- The ledger stores the four factor results/reasons, weighted contributions, decision, reference close, and candle identity.
- A unique candle ID prevents duplicate signal history entries; the first evaluation is never overwritten.
- Outcome evaluation uses a configurable count of later contiguous closed M1 candles. BUY and SELL are evaluated directionally; WAIT is excluded.
- WIN/LOSS/NEUTRAL means market-price movement only, not broker fills, settlement, fees, or realized profit.
- The dashboard query model exposes signal counts, recent records, outcome counts, and explicit disconnected/disabled status.

Default runtime database path is `data/scalp4xry.sqlite3`; do not commit runtime databases or secrets.

## Engineering rules

1. All four factors in an evaluation consume the same immutable, closed M1 history snapshot and candle ID.
2. Reject stale, incomplete, duplicated, or out-of-order candle data.
3. Do not emit a signal from a high factor score alone; all decision gates must pass.
4. Keep individual factor outputs and BUY/SELL weighted contributions independently auditable.
5. Never commit API keys, passwords, tokens, private account data, or runtime databases.
6. Do not enable live order execution; this project currently produces analysis decisions only.
7. Changes to agreed factor definitions, weights, or decision thresholds require explicit authorization.

## Milestones

1. M1 candle data contract and synchronization — implemented; external provider connection remains pending.
2. Four factor evaluators including Price Action + SNR — implemented; predictive validation remains pending.
3. Weighted scoring and BUY/SELL/WAIT decision engine — implemented; live market data and demo validation remain pending.
4. Analysis orchestration, local signal history, market-outcome evaluator, dashboard read model — implemented; visual dashboard and live provider remain pending.
5. CI, reproducible builds, and release automation — ongoing.

See [docs/architecture.md](docs/architecture.md), [application/README.md](application/README.md), [storage/README.md](storage/README.md), [outcomes/README.md](outcomes/README.md), [datafeed/README.md](datafeed/README.md), [factors/README.md](factors/README.md), [scoring/README.md](scoring/README.md), and [signals/README.md](signals/README.md).
