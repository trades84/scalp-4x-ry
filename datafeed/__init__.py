"""Provider-neutral market data adapter contracts for SCALP 4X RY."""
from .adapter import CandleFeedAdapter, CandlePayloadError, normalize_payload
from .synchronizer import CandleSynchronizer

__all__ = ["CandleFeedAdapter", "CandlePayloadError", "CandleSynchronizer", "normalize_payload"]
