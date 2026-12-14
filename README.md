# SCALP 4X RY

Four-factor M1 scalping research and signal-analysis project.

> Status: scaffold and specification only. No live trading or order execution is implemented.

## Isolation guarantee

This repository is independent from the existing Stockity bot. Do not copy, modify, import, or connect to the legacy bot's source code, formulas, weights, decisions, database, or signal history.

## Initial specification

| Setting | Initial value |
|---|---:|
| Timeframe | M1 |
| Factors | 4 |
| Trend Direction | 30% |
| Price Action | 25% |
| Momentum | 25% |
| Candlestick Confirmation | 20% |
| Score range | 0–100 |
| Decisions | BUY / SELL / WAIT |

Weights and thresholds are provisional until explicitly approved and validated through historical and demo testing. A score is not a probability of profit.

## Planned modules

- `app/`: dashboard and interface
- `config/`: versioned configuration
- `data/`: data contracts and safe test fixtures
- `docs/`: architecture and engineering decisions
- `engine/`: M1 candle ingestion, normalization, and synchronization
- `factors/`: four independent factor evaluators
- `scoring/`: weighted score aggregation
- `signals/`: decision gates and signal lifecycle
- `tests/`: unit, integration, and regression tests
- `.github/workflows/`: CI and future build automation

## Engineering rules

1. All four factors must evaluate the same immutable, closed M1 candle snapshot.
2. Reject stale, incomplete, duplicated, or out-of-order candle data.
3. Do not emit a signal from a high score alone; all decision gates must pass.
4. Keep factor outputs and BUY/SELL scores independently auditable.
5. Never commit API keys, passwords, tokens, or private account data.
6. Do not enable live order execution until independently tested and explicitly approved.
7. Changes to approved formulas, weights, and thresholds require explicit authorization.

## Milestones

1. M1 candle data contract and synchronization engine.
2. Four deterministic factor specifications and tests.
3. Weighted scoring and BUY/SELL/WAIT decision engine.
4. Dashboard, history, and outcome evaluation.
5. CI, reproducible builds, and release automation.

See [docs/architecture.md](docs/architecture.md).
