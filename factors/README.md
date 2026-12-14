# Four Independent Factors — Build 3 + Price Action SNR enhancement

Each evaluator receives the same immutable `FactorContext`, backed by a contiguous `CandleHistorySnapshot` ending at one closed M1 candle ID. Results include factor name, candle ID, direction, BUY score, SELL score, and an auditable reason.

## Factor definitions and weights

1. **Trend Direction (30%)** — SMA(5) versus SMA(13), normalized by 5 basis points of the slow average and clamped to -1 to +1.
2. **Price Action + SNR (25%)** — retains the existing Price Action factor identity and weight. It combines the existing five-candle close breakout / candle-body logic with confirmed swing-high and swing-low support/resistance zones.
3. **Momentum (25%)** — three-candle rate of change, normalized by 15 basis points and clamped to -1 to +1.
4. **Candlestick Confirmation (20%)** — current candle body, close location, and upper/lower wick imbalance.

No fifth factor is added. The factor result key remains `price_action`; the weight remains exactly 25%.

## Price Action + SNR rules

- Swing pivots use two closed candles on the left and two on the right. A pivot is unavailable until both right-side candles have closed.
- Support/resistance candidates are clustered using a zone half-width of 0.25 × the 14-period average true range (ATR). A tiny price-relative floor prevents a zero-width zone.
- A zone needs at least two independent pivot touches; touches must be separated by at least three bars. Adjacent candles do not count as separate tests.
- A breakout or breakdown requires a candle close beyond the zone. A wick-only excursion is not enough.
- Retest requires price to revisit the broken zone and close back on the breakout side. Rejection is recognized only at a repeated, confirmed zone.
- SNR zones are built from history ending before the candle being evaluated. Pivot confirmation uses only already-closed right-side candles; no future data or repainting is permitted.
- When SNR has no confirmed reaction, the factor preserves the original Price Action direction. When SNR confirms a reaction, the combined directional score uses 55% Price Action and 45% SNR.
- The documented defaults are explicit research parameters, not tuned or validated market-performance claims. The current implementation uses these class defaults; the JSON settings document the same baseline and are not yet a runtime configuration loader.

## Score mapping

Each factor direction is converted to complementary scores: BUY = 50 + 50 × direction; SELL = 50 − 50 × direction. Scores are bounded 0–100 and sum to 100. These are directional heuristic scores, not probabilities of profit. No factor weight or decision threshold is modified by this enhancement.

## Data requirement

Trend Direction requires 13 contiguous closed M1 candles. Price Action + SNR currently requires at least 15 closed M1 candles for its ATR and pivot calculations. A 60-candle history is the documented preferred maximum/lookback target. All factors must use the same immutable history snapshot and candle ID.
