"""Adaptive evidence-based factor weights; outcomes are learned only after maturity."""
from __future__ import annotations
from dataclasses import dataclass
from enum import Enum
import math
from typing import Iterable,Mapping
class FactorOutcome(str,Enum): WIN="WIN"; LOSS="LOSS"; NEUTRAL="NEUTRAL"
@dataclass(frozen=True,slots=True)
class FactorPerformance:
    wins:int=0
    losses:int=0
    @property
    def samples(self): return self.wins+self.losses
    @property
    def posterior_win_rate(self): return (self.wins+2.0)/(self.samples+4.0)
class AdaptiveWeightEngine:
    def __init__(self,prior_strength=20.0,minimum_weight=2.0,maximum_weight=40.0):
        if not math.isfinite(prior_strength) or prior_strength<=0: raise ValueError("prior_strength must be positive")
        if not 0<=minimum_weight<=10 or not 10<=maximum_weight<=100 or minimum_weight>=maximum_weight: raise ValueError("invalid weight bounds")
        self.prior_strength=float(prior_strength); self.minimum_weight=float(minimum_weight); self.maximum_weight=float(maximum_weight); self._stats={}
    @property
    def performance(self)->Mapping[str,FactorPerformance]: return dict(self._stats)
    def record(self,factor_directions:Mapping[str,float],market_direction:float):
        if not math.isfinite(market_direction) or market_direction not in (-1,0,1): raise ValueError("market_direction must be -1, 0, or 1")
        if market_direction==0:return
        for name,d in factor_directions.items():
            if not name or not math.isfinite(d) or not -1<=d<=1: raise ValueError("invalid factor observation")
            if d==0:continue
            old=self._stats.get(name,FactorPerformance()); won=d*market_direction>0
            self._stats[name]=FactorPerformance(old.wins+int(won),old.losses+int(not won))
    def weights(self,selected:Iterable[str])->dict[str,float]:
        names=tuple(dict.fromkeys(selected))
        if not names:return {}
        n=len(names); low=min(self.minimum_weight,100/n); high=max(self.maximum_weight,100/n)
        strengths=[]
        for name in names:
            if not name:raise ValueError("factor names cannot be empty")
            s=self._stats.get(name,FactorPerformance()); confidence=s.samples/(s.samples+self.prior_strength)
            strengths.append(max(.05,.5+confidence*(s.posterior_win_rate-.5)))
        result=[0.0]*n; active=set(range(n)); remaining=100.0
        while active:
            scale=remaining/sum(strengths[i] for i in active); capped=[]
            for i in active:
                proposed=strengths[i]*scale
                if proposed<low: result[i]=low; capped.append(i)
                elif proposed>high: result[i]=high; capped.append(i)
            if not capped:
                for i in active: result[i]=strengths[i]*scale
                break
            for i in capped: remaining-=result[i]; active.remove(i)
        drift=100.0-sum(result)
        if abs(drift)>1e-9:
            idx=next((i for i in range(n) if low-1e-8<=result[i]+drift<=high+1e-8),0); result[idx]+=drift
        return {name:round(result[i],4) for i,name in enumerate(names)}
