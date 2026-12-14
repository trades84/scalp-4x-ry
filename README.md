# SCALP 4X RY

Four-factor M1 scalping research and signal-analysis project.

> Status: M1 candle engine, provider-neutral feed contract/synchronizer, four factor evaluators including Price Action + SNR, locked weighted scoring, and BUY/SELL/WAIT decision gates are implemented. No live market-data provider, dashboard, signal ledger, or broker order execution is connected.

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

- `app/`: dashboard and interface (planned)
- `config/`: versioned configuration
- `data/`: data contracts and safe test fixtures
- `datafeed/`: provider-neutral M1 payload contract and synchronized history snapshots
- `docs/`: architecture and engineering decisions
- `engine/`: M1 candle validation, sequencing, and immutable snapshots
- `factors/`: four independent evaluators, including Price Action + SNR
- `scoring/`: locked weighted score aggregation
- `signals/`: deterministic BUY/SELL/WAIT decision gates
- `tests/`: unit, integration, and regression tests
- `.github/workflows/`: automated Python tests

## Engineering rules

1. All four factors in an evaluation consume the same immutable, closed M1 history snapshot and candle ID.
2. Reject stale, incomplete, duplicated, or out-of-order candle data.
3. Do not emit a signal from a high factor score alone; all decision gates must pass.
4. Keep individual factor outputs and BUY/SELL weighted contributions independently auditable.
5. Never commit API keys, passwords, tokens, or private account data.
6. Do not enable live order execution; this project currently produces analysis decisions only.
7. Changes to agreed factor definitions, weights, or decision thresholds require explicit authorization.

## Milestones

1. M1 candle data contract and synchronization — implemented; external provider connection remains pending.
2. Four factor evaluators including Price Action + SNR — implemented; predictive validation remains pending.
3. Weighted scoring and BUY/SELL/WAIT decision engine — implemented; live market data and demo validation remain pending.
4. Dashboard, signal history, and outcome evaluation — next.
5. CI, reproducible builds, and release automation.

See [docs/architecture.md](docs/architecture.md), [datafeed/README.md](datafeed/README.md), [factors/README.md](factors/README.md), [scoring/README.md](scoring/README.md), and [signals/README.md](signals/README.md).
