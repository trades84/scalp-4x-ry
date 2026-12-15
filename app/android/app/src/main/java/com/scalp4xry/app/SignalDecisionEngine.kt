package com.scalp4xry.app

import kotlin.math.abs
import kotlin.math.max

internal data class SignalDecision(val signal: StrategySignal, val reason: String, val margin: Double, val alignedFactors: Int)

/** Pure signal gates; independent from the factor evaluator and weight learner. */
internal class SignalDecisionEngine(
    private val minimumScore: Double = 70.0,
    private val minimumMargin: Double = 15.0,
    private val minimumAlignedFactors: Int = 3
) {
    fun decide(buyScore: Double, sellScore: Double, validFactors: List<FactorEvaluation>): SignalDecision {
        if(!buyScore.isFinite()||!sellScore.isFinite()||validFactors.isEmpty())
            return SignalDecision(StrategySignal.WAIT,"Skor/data faktor tidak valid.",0.0,0)
        val margin=abs(buyScore-sellScore)
        val side=when { buyScore>sellScore->StrategySignal.BUY; sellScore>buyScore->StrategySignal.SELL; else->StrategySignal.WAIT }
        val aligned=validFactors.count{ if(side==StrategySignal.BUY)it.direction>0 else if(side==StrategySignal.SELL)it.direction<0 else false }
        val reason=when {
            side==StrategySignal.WAIT->"Skor BUY dan SELL sama."
            max(buyScore,sellScore)<minimumScore->"Skor di bawah ambang minimum $minimumScore."
            margin<minimumMargin->"Margin skor di bawah ambang minimum $minimumMargin."
            aligned<minOf(minimumAlignedFactors,validFactors.size)->"Faktor valid searah $aligned; minimum ${minOf(minimumAlignedFactors,validFactors.size)}."
            else->"${side.name} • prediksi candle M1 berikutnya • expiry 1 menit."
        }
        val result=if(reason.startsWith("${side.name} •")) side else StrategySignal.WAIT
        return SignalDecision(result,reason,margin,aligned)
    }
}
