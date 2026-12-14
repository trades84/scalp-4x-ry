# M1 Data Feed Adapter & Synchronization — Build 2

## Canonical provider contract
A future market-data connector must implement `CandleFeedAdapter.fetch_latest_closed_candle(symbol)` and return a mapping with:

- `symbol`: non-empty instrument identifier
- `timeframe`: exactly `M1` (optional; defaults to M1)
- `open_time`: ISO-8601 candle OPEN timestamp with timezone
- `open`, `high`, `low`, `close`: finite positive numeric values
- `is_closed`: exactly boolean `true`
- `volume`: optional finite non-negative number

Provider-specific field names and timestamps must be mapped by the provider adapter. Receive time must never be substituted for candle open time.

## Synchronization behavior
- Payload normalization runs before engine ingestion.
- The M1 engine rejects duplicate, out-of-order, gap, invalid, and stale data.
- Each symbol advances independently.
- Downstream analysis obtains a frozen `CandleSnapshot` from `CandleSynchronizer.snapshot()`. All four factor evaluators for one signal must be passed that same snapshot object/ID.
- Rejected payloads do not advance the accepted latest-candle state.

## Provider integration status
No exchange, broker, Stockity, or other live provider is connected in Build 2. This is intentional: provider selection, API terms, authentication, and feed semantics must be confirmed before adding a network adapter. No secrets are stored in this repository.

## Run tests
```bash
python -m unittest discover -s tests -v
```
