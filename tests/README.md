# Tests

Build 1 includes unit tests for candle timestamp timezone requirements, OHLC validity, closed-candle enforcement, symbol normalization, immutability, M1 sequencing, duplicate rejection, out-of-order rejection, gap rejection, snapshot age, pre-close rejection, and ensuring rejected gaps do not advance engine state.

Run from the repository root:

```bash
python -m unittest discover -s tests -v
```

Factor determinism, weighted scoring, decision gates, feed integration, and regression coverage are reserved for later builds.
