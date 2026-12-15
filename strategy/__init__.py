"""Selectable 10-factor M1 strategy and adaptive evidence-based weighting."""
from .engine import StrategyEngine, StrategyResult
from .factors import STRATEGY_FACTORS, StrategyFactor
from .weights import AdaptiveWeightEngine, FactorPerformance, FactorOutcome
__all__ = ["StrategyEngine","StrategyResult","STRATEGY_FACTORS","StrategyFactor","AdaptiveWeightEngine","FactorPerformance","FactorOutcome"]
