import unittest
from datetime import datetime,timedelta,timezone
from engine.candle import Candle,CandleHistorySnapshot,CandleSnapshot
from factors.base import FactorContext
from strategy.factors import STRATEGY_FACTORS
from strategy.engine import StrategyEngine
from strategy.weights import AdaptiveWeightEngine
UTC=timezone.utc

def history(count=40,with_volume=True):
    start=datetime(2026,1,1,10,0,tzinfo=UTC); candles=[]
    for i in range(count):
        base=1.1+i*0.00002
        op=base-0.00003; close=base+0.00001
        vol=(1000+i*5) if with_volume else None
        candles.append(Candle("EURUSD",start+timedelta(minutes=i),op,base+0.00008,base-0.00008,close,volume=vol))
    last=candles[-1]
    snap=CandleSnapshot(last,last.close_time+timedelta(seconds=5),5.0)
    return FactorContext(CandleHistorySnapshot(tuple(candles),snap))

class TenFactorTests(unittest.TestCase):
    def test_catalog_contains_exactly_ten_independent_factors(self):
        self.assertEqual([f.name for f in STRATEGY_FACTORS],[
            "price_action","support_resistance","trend","momentum","rsi",
            "macd","moving_average","bollinger_bands","stochastic","volume"])
    def test_every_factor_returns_valid_result_on_closed_history(self):
        ctx=history()
        results=[f.evaluate(ctx) for f in STRATEGY_FACTORS]
        self.assertEqual(len(results),10)
        self.assertEqual(len({r.factor for r in results}),10)
        self.assertEqual({r.candle_id for r in results},{ctx.candle_id})
        for r in results:
            self.assertGreaterEqual(r.direction,-1); self.assertLessEqual(r.direction,1)
            self.assertAlmostEqual(r.buy_score+r.sell_score,100)
    def test_volume_is_neutral_when_feed_missing(self):
        ctx=history(with_volume=False)
        r=next(f for f in STRATEGY_FACTORS if f.name=="volume").evaluate(ctx)
        self.assertEqual(r.direction,0)
        self.assertIn("unavailable",r.reason)
    def test_strategy_uses_only_selected_factors_and_weights_total_100(self):
        engine=StrategyEngine(); result=engine.evaluate(history(),["price_action","rsi","volume"])
        self.assertEqual(set(result.weights),{"price_action","rsi","volume"})
        self.assertAlmostEqual(sum(result.weights.values()),100,places=3)
        self.assertEqual(len(result.factor_results),3)
    def test_adaptive_weights_reward_factor_that_agrees_with_outcomes(self):
        w=AdaptiveWeightEngine()
        for _ in range(100): w.record({"good":1.0,"bad":-1.0},1.0)
        weights=w.weights(["good","bad","unknown"])
        self.assertGreater(weights["good"],weights["bad"])
        self.assertAlmostEqual(sum(weights.values()),100,places=3)
    def test_neutral_outcome_and_zero_direction_are_not_counted(self):
        w=AdaptiveWeightEngine(); w.record({"flat":0.0,"active":1.0},0.0)
        w.record({"flat":0.0,"active":1.0},1.0)
        self.assertEqual(w.performance["active"].wins,1)
        self.assertNotIn("flat",w.performance)
    def test_no_evidence_means_equal_weights(self):
        w=AdaptiveWeightEngine(); result=w.weights(["a","b","c","d"])
        self.assertEqual(set(result.values()),{25.0})
    def test_empty_or_unknown_selection_rejected_by_engine(self):
        engine=StrategyEngine()
        with self.assertRaises(ValueError): engine.evaluate(history(),[])
        with self.assertRaises(ValueError): engine.evaluate(history(),["not_a_factor"])

if __name__=="__main__": unittest.main()
