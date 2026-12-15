package com.scalp4xry.app

import org.junit.Assert.*
import org.junit.Test

class TenFactorStrategyTest {
    private fun candles(count:Int=40,volume:Boolean=true):List<StrategyCandle> =
        (0 until count).map { i ->
            val base=1.10+i*0.00002
            StrategyCandle("EURUSD",1_766_000_040_000L+i*60_000L,base-0.00003,base+0.00008,base-0.00008,base+0.00001,if(volume)1000.0+i*3 else null,true)
        }

    @Test fun catalogHasExactlyTenFactors() {
        assertEquals(10,StrategyFactor.values().size)
    }

    @Test fun unavailableVolumeIsNotAValidFactor() {
        val result=TenFactorAnalysisEngine().evaluate(candles(volume=false),setOf(StrategyFactor.VOLUME),mapOf(StrategyFactor.VOLUME to 100.0),1_766_000_040_000L+40*60_000L)
        assertEquals(StrategySignal.WAIT,result.decision)
        assertEquals(false,result.factors.single().available)
    }

    @Test fun activeFactorsOnlyAreEvaluatedAndWeightsRenormalized() {
        val selected=setOf(StrategyFactor.TREND,StrategyFactor.MOMENTUM,StrategyFactor.MOVING_AVERAGE)
        val result=TenFactorAnalysisEngine().evaluate(candles(),selected,selected.associateWith{1.0},1_766_000_040_000L+40*60_000L)
        assertEquals(selected,result.factors.map{it.factor}.toSet())
        assertEquals(100.0,result.weights.values.sum(),0.0001)
    }

    @Test fun invalidM1HistoryAlwaysWaits() {
        val data=candles().toMutableList()
        data[10]=data[10].copy(openTimeEpochMs=data[10].openTimeEpochMs+60_000L)
        val result=TenFactorAnalysisEngine().evaluate(data,setOf(StrategyFactor.MOMENTUM),mapOf(StrategyFactor.MOMENTUM to 100.0),1_766_000_040_000L+40*60_000L)
        assertEquals(StrategySignal.WAIT,result.decision)
    }

    @Test fun automaticWeightsLearnOnlyAfterMaturedOutcomeAndSumTo100() {
        val engine=AutomaticWeightEngine()
        val selected=setOf(StrategyFactor.TREND,StrategyFactor.MOMENTUM,StrategyFactor.RSI)
        repeat(100) {
            engine.recordMaturedOutcome(mapOf(StrategyFactor.TREND to 1.0,StrategyFactor.MOMENTUM to -1.0,StrategyFactor.RSI to 0.0),emptySet(),1,true)
        }
        val weights=engine.weights(selected)
        assertTrue(weights.getValue(StrategyFactor.TREND)>weights.getValue(StrategyFactor.MOMENTUM))
        assertEquals(100.0,weights.values.sum(),0.0001)
        assertEquals(100,engine.performance().getValue(StrategyFactor.RSI).observations)
    }

    @Test(expected=IllegalArgumentException::class)
    fun futureOutcomeCannotBeUsedBeforeHorizonCloses() {
        AutomaticWeightEngine().recordMaturedOutcome(mapOf(StrategyFactor.TREND to 1.0),emptySet(),1,false)
    }

    @Test fun selectionCanBeChangedWithoutDeletingFactorEvidence() {
        val engine=AutomaticWeightEngine()
        engine.recordMaturedOutcome(mapOf(StrategyFactor.TREND to 1.0),emptySet(),1,true)
        val before=engine.performance().getValue(StrategyFactor.TREND)
        engine.weights(setOf(StrategyFactor.RSI))
        assertEquals(before,engine.performance().getValue(StrategyFactor.TREND))
    }
}
