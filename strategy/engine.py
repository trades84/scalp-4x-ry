"""New selectable-factor strategy engine, independent from the legacy fixed engine."""
from __future__ import annotations
from dataclasses import dataclass
from typing import Iterable,Mapping
from factors.base import FactorContext,FactorResult
from .factors import FACTOR_BY_NAME
from .weights import AdaptiveWeightEngine
@dataclass(frozen=True,slots=True)
class StrategyResult:
    candle_id:str
    factor_results:tuple[FactorResult,...]
    weights:Mapping[str,float]
    buy_score:float
    sell_score:float
    aligned_buy:int
    aligned_sell:int
class StrategyEngine:
    def __init__(self,weight_engine:AdaptiveWeightEngine|None=None): self.weight_engine=weight_engine or AdaptiveWeightEngine()
    def evaluate(self,context:FactorContext,selected:Iterable[str])->StrategyResult:
        names=tuple(dict.fromkeys(selected))
        if not names:raise ValueError("select at least one strategy factor")
        unknown=set(names)-set(FACTOR_BY_NAME)
        if unknown:raise ValueError(f"unknown strategy factors: {sorted(unknown)}")
        results=tuple(FACTOR_BY_NAME[n].evaluate(context) for n in names); weights=self.weight_engine.weights(names)
        buy=sum(r.buy_score*weights[r.factor]/100 for r in results); sell=100-buy
        return StrategyResult(context.candle_id,results,weights,round(buy,4),round(sell,4),sum(r.direction>0 for r in results),sum(r.direction<0 for r in results))
    def learn_from_outcome(self,result:StrategyResult,market_direction:float)->None:
        self.weight_engine.record({r.factor:r.direction for r in result.factor_results},market_direction)
