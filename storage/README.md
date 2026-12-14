# Signal Storage

The independent local SQLite ledger stores signal history, all four factor
outputs/reasons, weighted contributions, and the final decision. It uses a
unique candle ID to prevent duplicate records and never overwrites the first
evaluation for a candle.

Default database path: `data/scalp4xry.sqlite3`. This file is runtime data and
must not be committed. No Stockity database or history is read or connected.
