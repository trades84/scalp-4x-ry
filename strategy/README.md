# Selectable 10-Factor M1 Strategy

This package is the new strategy subsystem. It does not modify the legacy factor evaluators, fixed scoring engine, or signal decision engine.

1. Price Action: close breakout beyond prior five closed candles; otherwise 60% candle body/range plus 40% close-location.
2. Support & Resistance: repeated confirmed two-left/two-right swing pivots clustered within 0.25 ATR; close-break and rejection. Current candle cannot create its own level.
3. Trend: least-squares slope of the last 10 closes, normalized by price and 1.5 basis points per candle.
4. Momentum: three-candle ROC normalized by 15 basis points.
5. RSI: RSI(14), centered at 50 and scaled over a 20-point band.
6. MACD: EMA(12)-EMA(26), signal EMA(9), histogram normalized by 1.5 basis points of price.
7. Moving Average: SMA(5)-SMA(20), normalized by 5 basis points of price.
8. Bollinger Bands: 20-period, two-standard-deviation %B centered at 0.5.
9. Stochastic: %K(14), smoothed over three readings and centered at 50.
10. Volume: current volume versus prior 19-bar average multiplied by signed candle-body pressure; neutral when volume is unavailable.

All factor scores are directional heuristics in [-1,+1], not probabilities or validated trading edges. Each selected factor is independently evaluated.

Automatic weights attribute each fully matured market outcome to every selected factor independently. Nonzero factor direction agreeing with subsequent movement is WIN; disagreeing is LOSS. Zero direction and neutral market movement are excluded. A Beta(2,2) prior and n/(n+20) confidence shrinkage prevent small samples dominating. The normalized weights total 100%, with 2%-30% bounds where feasible. With no outcome history, selected factors start equally weighted. Outcome learning must occur only after the configured future-candle horizon closes.

This subsystem is intentionally separate from the existing app signal path and requires integration/backtesting before it replaces that path.
