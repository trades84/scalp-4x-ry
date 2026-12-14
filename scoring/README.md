# Weighted Scoring Engine

`WeightedScoringEngine` accepts exactly one `FactorResult` for each of the four approved factor keys. Every result must share the same candle ID.

## Locked weights

| Factor | Weight |
|---|---:|
| Trend Direction | 30% |
| Price Action + SNR (`price_action`) | 25% |
| Momentum | 25% |
| Candlestick Confirmation | 20% |

The engine rejects missing, duplicate, unknown, or mixed-candle results. It also rejects any attempt to change the approved weight allocation. Weighted BUY and SELL scores are retained separately, and per-factor weighted contributions are returned for audit.

The resulting 0–100 values are directional evidence scores, not probabilities of profit. This module does not place orders or connect to a broker.
