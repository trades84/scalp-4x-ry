# Application Orchestration

`AnalysisService` evaluates all four existing factors against one immutable
closed M1 history snapshot, aggregates the existing locked weights, applies the
existing BUY/SELL/WAIT gates, and stores an auditable signal record.

The service does not alter factor logic, weights, thresholds, or execute orders.
Duplicate `(symbol, candle_id)` analyses are ignored by the SQLite unique key.
