# Four Independent Factors — Build 3

Each evaluator receives the same immutable `FactorContext`, backed by a contiguous `CandleHistorySnapshot` ending at one closed M1 candle ID. Results include factor name, candle ID, direction, BUY score, SELL score, and a human-readable reason.

## Initial deterministic baselines

1. **Trend Direction (30%)** — SMA(5) versus SMA(13), normalized by 5 basis points of the slow average and clamped to a directional range of -1 to +1.
2. **Price Action (25%)** — close breakout above/below the preceding five candles' high/low; absent breakout, use current candle close-location and body position.
3. **Momentum (25%)** — three-candle rate of change, normalized by 15 basis points and clamped to -1 to +1.
4. **Candlestick Confirmation (20%)** — current candle body, close location, and upper/lower wick imbalance.

Each direction is converted to complementary scores: BUY = 50 + 50 × direction; SELL = 50 − 50 × direction. Scores are bounded 0–100 and sum to 100. These are baseline heuristics for reproducible testing, not validated predictive performance. No factor weight or decision threshold is modified by this build.

## Data requirement
Trend requires 13 contiguous closed M1 candles. All four evaluators can be called with the same context; shorter histories are rejected where the relevant lookback is unavailable. Use `CandleSynchronizer.history_snapshot(symbol, limit=13, now=...)` to create the shared input.
