# SCALP 4X RY

Four-factor M1 scalping research and signal-analysis project.

> Status: Build 1 candle engine, Build 2 provider-neutral feed contract/synchronizer, Build 3 four-factor baselines, and the Price Action + SNR enhancement are implemented. No live market-data provider, weighted scoring engine, decision engine, or order execution is connected.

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

Weights and decision thresholds remain provisional until approved and validated. Factor scores are directional heuristic scores, not probabilities of profit.

## Modules

- `app/`: dashboard and interface (planned)
- `config/`: versioned configuration
- `data/`: data contracts and safe test fixtures
- `datafeed/`: provider-neutral M1 payload contract and synchronized history snapshots
- `docs/`: architecture and engineering decisions
- `engine/`: M1 candle validation, sequencing, and immutable snapshots
- `factors/`: four independent evaluators, including Price Action + SNR
- `scoring/`: weighted score aggregation (planned)
- `signals/`: decision gates and signal lifecycle (planned)
- `tests/`: unit, integration, and regression tests
- `.github/workflows/`: automated Python tests

## Engineering rules

1. All four factors in an evaluation consume the same immutable, closed M1 history snapshot and candle ID.
2. Reject stale, incomplete, duplicated, or out-of-order candle data.
3. Do not emit a signal from a high factor score alone; all decision gates must pass.
4. Keep individual factor outputs and BUY/SELL evidence independently auditable.
5. Never commit API keys, passwords, tokens, or private account data.
6. Do not enable live order execution until independently tested and explicitly approved.
7. Changes to agreed factor definitions, weights, or decision thresholds require explicit authorization.

## Milestones

1. M1 candle data contract, validation, and synchronization — implemented; external provider connection remains pending.
2. Four factor evaluators — implemented; Price Action includes causal SNR zones. Predictive validation remains pending.
3. Weighted scoring and BUY/SELL/WAIT decision engine — next.
4. Dashboard, history, and outcome evaluation.
5. CI, reproducible builds, and release automation.

See [docs/architecture.md](docs/architecture.md), [datafeed/README.md](datafeed/README.md), and [factors/README.md](factors/README.md).
