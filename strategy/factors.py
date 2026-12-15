"""Ten independent deterministic M1 factor evaluators."""
from __future__ import annotations
from dataclasses import dataclass
import math
from typing import Protocol
from factors.base import FactorContext, FactorResult, clamp, make_result

class StrategyFactor(Protocol):
    name: str
    def evaluate(self, context: FactorContext) -> FactorResult: ...

def _need(context: FactorContext, count: int, name: str) -> None:
    if len(context.candles) < count: raise ValueError(f"{name} requires at least {count} closed M1 candles")

def _ema(values: list[float], period: int) -> float:
    if len(values)<period: raise ValueError(f"EMA{period} requires {period} values")
    alpha=2.0/(period+1.0); value=sum(values[:period])/period
    for item in values[period:]: value=alpha*item+(1-alpha)*value
    return value

class PriceActionFactor:
    name="price_action"; lookback=5
    def evaluate(self,context):
        _need(context,self.lookback+1,self.name); cs=context.candles; cur=cs[-1]; prior=cs[-self.lookback-1:-1]
        hi=max(c.high for c in prior); lo=min(c.low for c in prior); span=max(cur.high-cur.low,1e-12)
        body=(cur.close-cur.open)/span; loc=2*(cur.close-cur.low)/span-1
        if cur.close>hi: d,why=1.0,f"closed above prior {self.lookback}-bar high"
        elif cur.close<lo: d,why=-1.0,f"closed below prior {self.lookback}-bar low"
        else: d,why=clamp(.6*body+.4*loc),f"no breakout; body={body:.3f}; close-location={loc:.3f}"
        return make_result(self.name,context,d,why)

@dataclass(frozen=True,slots=True)
class _Zone:
    center:float
    touches:int

class SupportResistanceFactor:
    name="support_resistance"; left=2; right=2; min_touches=2
    def evaluate(self,context):
        _need(context,12,self.name); cs=context.candles; hist=cs[:-1]
        ranges=[c.high-c.low for c in hist[-14:]]; atr=sum(ranges)/max(len(ranges),1)
        tol=max(atr*.25,cs[-1].close*1e-7); pivots=[]
        for i in range(self.left,len(hist)-self.right):
            c=hist[i]; win=hist[i-self.left:i+self.right+1]
            if all(c.high>x.high for x in win if x is not c): pivots.append(c.high)
            if all(c.low<x.low for x in win if x is not c): pivots.append(c.low)
        clusters=[]
        for p in sorted(pivots):
            if not clusters or abs(p-sum(clusters[-1])/len(clusters[-1]))>tol: clusters.append([p])
            else: clusters[-1].append(p)
        zones=[_Zone(sum(g)/len(g),len(g)) for g in clusters if len(g)>=self.min_touches]
        if not zones: return make_result(self.name,context,0.0,"no repeated confirmed support/resistance zone")
        prev,cur=cs[-2],cs[-1]
        for z in zones:
            if prev.close<=z.center+tol and cur.close>z.center+tol: return make_result(self.name,context,.9,f"resistance close-break at {z.center:.8f}; touches={z.touches}")
            if prev.close>=z.center-tol and cur.close<z.center-tol: return make_result(self.name,context,-.9,f"support close-break at {z.center:.8f}; touches={z.touches}")
        below=[z for z in zones if z.center<=cur.close]; above=[z for z in zones if z.center>=cur.close]
        if below:
            z=max(below,key=lambda x:x.center)
            if cur.low<=z.center+tol and cur.close>z.center: return make_result(self.name,context,.65,f"support rejection at {z.center:.8f}; touches={z.touches}")
        if above:
            z=min(above,key=lambda x:x.center)
            if cur.high>=z.center-tol and cur.close<z.center: return make_result(self.name,context,-.65,f"resistance rejection at {z.center:.8f}; touches={z.touches}")
        z=min(zones,key=lambda x:abs(cur.close-x.center))
        return make_result(self.name,context,0.0,f"nearest S/R {z.center:.8f}; no confirmed reaction")

class TrendFactor:
    name="trend"; period=10
    def evaluate(self,context):
        _need(context,self.period,self.name); ys=[c.close for c in context.candles[-self.period:]]; n=len(ys); xm=(n-1)/2; ym=sum(ys)/n
        den=sum((i-xm)**2 for i in range(n)); slope=sum((i-xm)*(y-ym) for i,y in enumerate(ys))/den
        return make_result(self.name,context,clamp(slope/max(ym*.00015,1e-12)),f"10-candle regression slope={slope:.8g}")

class MomentumFactor:
    name="momentum"; period=3; scale=.0015
    def evaluate(self,context):
        _need(context,self.period+1,self.name); cs=context.candles
        roc=(cs[-1].close-cs[-self.period-1].close)/cs[-self.period-1].close
        return make_result(self.name,context,clamp(roc/self.scale),f"ROC{self.period}={roc*100:.4f}%")

class RSIFactor:
    name="rsi"; period=14
    def evaluate(self,context):
        _need(context,self.period+1,self.name); cl=[c.close for c in context.candles[-self.period-1:]]
        changes=[b-a for a,b in zip(cl,cl[1:])]; gains=sum(max(x,0) for x in changes)/self.period; losses=sum(max(-x,0) for x in changes)/self.period
        rsi=100.0 if losses==0 and gains>0 else 50.0 if losses==0 else 100-(100/(1+gains/losses))
        return make_result(self.name,context,clamp((rsi-50)/20),f"RSI14={rsi:.2f}")

class MACDFactor:
    name="macd"; fast=12; slow=26; signal=9
    def evaluate(self,context):
        _need(context,self.slow+self.signal-1,self.name); closes=[c.close for c in context.candles]; fast=[]; slow=[]
        for end in range(self.slow,len(closes)+1):
            sample=closes[:end]; fast.append(_ema(sample,self.fast)); slow.append(_ema(sample,self.slow))
        macd=[a-b for a,b in zip(fast,slow)]; hist=macd[-1]-_ema(macd,self.signal)
        return make_result(self.name,context,clamp(hist/max(closes[-1]*.00015,1e-12)),f"MACD histogram={hist:.8g}")

class MovingAverageFactor:
    name="moving_average"; fast=5; slow=20
    def evaluate(self,context):
        _need(context,self.slow,self.name); cl=[c.close for c in context.candles]; a=sum(cl[-self.fast:])/self.fast; b=sum(cl[-self.slow:])/self.slow
        return make_result(self.name,context,clamp((a-b)/max(b*.0005,1e-12)),f"SMA5={a:.8f}; SMA20={b:.8f}")

class BollingerBandsFactor:
    name="bollinger_bands"; period=20; deviations=2.0
    def evaluate(self,context):
        _need(context,self.period,self.name); v=[c.close for c in context.candles[-self.period:]]; mean=sum(v)/self.period
        sd=math.sqrt(sum((x-mean)**2 for x in v)/self.period)
        pct=.5 if sd==0 else (v[-1]-(mean-2*sd))/(4*sd); d=0.0 if sd==0 else clamp((pct-.5)*2)
        return make_result(self.name,context,d,f"BB20 %B={pct:.3f}; basis=2σ")

class StochasticFactor:
    name="stochastic"; period=14; smooth=3
    def evaluate(self,context):
        _need(context,self.period+self.smooth-1,self.name); cs=context.candles; ks=[]
        for end in range(len(cs)-self.smooth+1,len(cs)+1):
            w=cs[end-self.period:end]; hi=max(c.high for c in w); lo=min(c.low for c in w)
            ks.append(50.0 if hi==lo else 100*(cs[end-1].close-lo)/(hi-lo))
        value=sum(ks)/len(ks)
        return make_result(self.name,context,clamp((value-50)/25),f"Stochastic %K smoothed={value:.2f}")

class VolumeFactor:
    name="volume"; period=20
    def evaluate(self,context):
        _need(context,self.period,self.name); cs=context.candles[-self.period:]
        if any(c.volume is None for c in cs): return make_result(self.name,context,0.0,"volume feed unavailable; neutral score")
        avg=sum(float(c.volume) for c in cs[:-1])/max(len(cs)-1,1); current=float(cs[-1].volume or 0)
        if avg<=0: return make_result(self.name,context,0.0,"average volume is zero; neutral score")
        rel=current/avg; c=cs[-1]; pressure=(c.close-c.open)/max(c.high-c.low,1e-12)
        participation=clamp((rel-1)/2,0.0,1.0)
        return make_result(self.name,context,clamp(pressure*participation),f"relative volume={rel:.2f}x; candle pressure={pressure:.3f}")

STRATEGY_FACTORS=(PriceActionFactor(),SupportResistanceFactor(),TrendFactor(),MomentumFactor(),RSIFactor(),MACDFactor(),MovingAverageFactor(),BollingerBandsFactor(),StochasticFactor(),VolumeFactor())
FACTOR_BY_NAME={f.name:f for f in STRATEGY_FACTORS}
