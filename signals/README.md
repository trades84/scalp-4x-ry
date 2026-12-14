# Signal Decision and Lifecycle

`SignalDecisionEngine` consumes the four validated factor results and the weighted score. It returns an immutable `DecisionResult` containing BUY / SELL / WAIT, both weighted scores, score margin, aligned-factor count/names, candle ID, and an explanation.

## Default gates

- Highest weighted side score must be at least 70.
- BUY-vs-SELL score margin must be at least 15.
- At least 3 of the 4 factors must have a direction aligned with the candidate side.
- The current M1 candle must be confirmed closed.
- Invalid, stale, incomplete, missing, duplicate, or mixed-candle input forces WAIT.

The decision engine does not modify factor formulas or weights. It does not place broker orders, execute trades, or claim a signal will win. These are initial deterministic rules for research and testing, not proof of profitability.
