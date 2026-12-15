package com.scalp4xry.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Independent ten-factor strategy types. No dependency on M1AnalysisEngine. */
internal enum class StrategyFactor(val key: String, val label: String) {
    PRICE_ACTION("price_action", "Price Action"),
    SUPPORT_RESISTANCE("support_resistance", "Support & Resistance (SNR)"),
    TREND("trend", "Trend"),
    MOMENTUM("momentum", "Momentum"),
    RSI("rsi", "RSI"),
    MACD("macd", "MACD"),
    MOVING_AVERAGE("moving_average", "Moving Average"),
    BOLLINGER_BANDS("bollinger_bands", "Bollinger Bands"),
    STOCHASTIC("stochastic", "Stochastic"),
    VOLUME("volume", "Volume")
}

internal data class StrategyCandle(
    val symbol: String,
    val openTimeEpochMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double? = null,
    val isClosed: Boolean = true
) {
    val id: String get() = "${symbol.uppercase()}:$openTimeEpochMs"
}

internal data class FactorEvaluation(
    val factor: StrategyFactor,
    val direction: Double,
    val buyScore: Double,
    val sellScore: Double,
    val available: Boolean,
    val reason: String
)

internal data class StrategyEvaluation(
    val candleId: String,
    val buyScore: Double,
    val sellScore: Double,
    val weights: Map<StrategyFactor, Double>,
    val factors: List<FactorEvaluation>,
    val decision: StrategySignal,
    val reason: String
)

internal enum class StrategySignal { BUY, SELL, WAIT }

/** Evaluates each formula independently on the same closed-candle history. */
internal class TenFactorAnalysisEngine {
    private val minute = 60_000L

    fun evaluate(
        candles: List<StrategyCandle>,
        selected: Set<StrategyFactor>,
        weights: Map<StrategyFactor, Double>,
        nowEpochMs: Long
    ): StrategyEvaluation {
        val last = candles.lastOrNull()
        fun wait(reason: String, results: List<FactorEvaluation> = emptyList()) =
            StrategyEvaluation(last?.id.orEmpty(), 0.0, 0.0, emptyMap(), results, StrategySignal.WAIT, reason)
        if (selected.isEmpty()) return wait("Pilih minimal satu faktor.")
        if (candles.size < 35) return wait("Riwayat minimal 35 candle M1 tertutup diperlukan.")
        if (candles.any { !it.isClosed }) return wait("Ada candle yang belum tertutup.")
        if (candles.any { it.symbol != last?.symbol }) return wait("Riwayat mencampur simbol.")
        if (candles.any { it.openTimeEpochMs % minute != 0L }) return wait("Timestamp tidak sejajar dengan batas M1.")
        if (candles.zipWithNext().any { (a,b) -> b.openTimeEpochMs-a.openTimeEpochMs != minute }) return wait("Riwayat M1 memiliki duplikasi atau celah.")
        if (last == null || nowEpochMs < last.openTimeEpochMs+minute || nowEpochMs-(last.openTimeEpochMs+minute)>90_000L) return wait("Candle terakhir belum selesai atau data kedaluwarsa.")
        if (candles.any { c -> listOf(c.open,c.high,c.low,c.close).any { !it.isFinite() || it<=0.0 } || c.high<max(c.open,max(c.close,c.low)) || c.low>min(c.open,min(c.close,c.high)) || (c.volume!=null && (!c.volume.isFinite() || c.volume<0.0)) }) return wait("Data OHLC/volume tidak valid.")

        val results = selected.sortedBy { it.ordinal }.map { factor -> evaluateFactor(factor,candles) }
        val usable = results.filter { it.available }
        if (usable.isEmpty()) return wait("Tidak ada data faktor terpilih yang tersedia.",results)
        val rawWeights = usable.associate { it.factor to (weights[it.factor] ?: 0.0).coerceAtLeast(0.0) }
        val totalWeight = rawWeights.values.sum()
        if (totalWeight<=0.0) return wait("Bobot faktor aktif belum valid.",results)
        val buy = usable.sumOf { it.buyScore*rawWeights.getValue(it.factor)/totalWeight }
        val sell = usable.sumOf { it.sellScore*rawWeights.getValue(it.factor)/totalWeight }
        val margin = abs(buy-sell)
        val side = if (buy>sell) StrategySignal.BUY else if (sell>buy) StrategySignal.SELL else StrategySignal.WAIT
        val aligned = usable.count { if(side==StrategySignal.BUY) it.direction>0 else if(side==StrategySignal.SELL) it.direction<0 else false }
        val decision = if(side!=StrategySignal.WAIT && max(buy,sell)>=70.0 && margin>=15.0 && aligned>=3) side else StrategySignal.WAIT
        val reason = when {
            usable.size<3 -> "Faktor valid tersedia hanya ${usable.size}; minimal 3 diperlukan."
            decision==StrategySignal.WAIT -> "Skor, margin, atau keselarasan faktor belum memenuhi ambang."
            else -> "${decision.name} untuk candle berikutnya; expiry 1 menit."
        }
        return StrategyEvaluation(last.id,buy,sell,rawWeights.mapValues { it.value/totalWeight*100.0 },results,decision,reason)
    }

    private fun score(f:StrategyFactor,d:Double,reason:String)=FactorEvaluation(f,d.coerceIn(-1.0,1.0),50.0+50.0*d.coerceIn(-1.0,1.0),50.0-50.0*d.coerceIn(-1.0,1.0),true,reason)
    private fun unavailable(f:StrategyFactor,why:String)=FactorEvaluation(f,0.0,50.0,50.0,false,why)
    private fun mean(v:List<Double>)=v.average()
    private fun ema(v:List<Double>,period:Int):Double { if(v.size<period) return Double.NaN; val a=2.0/(period+1); var x=v.take(period).average(); v.drop(period).forEach { x=a*it+(1-a)*x }; return x }
    private fun evaluateFactor(f:StrategyFactor,c:List<StrategyCandle>):FactorEvaluation {
        val closes=c.map{it.close}; val x=c.last(); val span=max(x.high-x.low,1e-12)
        return when(f) {
            StrategyFactor.PRICE_ACTION -> {
                val prev=c.subList(c.size-6,c.size-1); val body=(x.close-x.open)/span; val loc=2*(x.close-x.low)/span-1
                val d=when { x.close>prev.maxOf{it.high}->1.0; x.close<prev.minOf{it.low}->-1.0; else->(0.6*body+0.4*loc) }
                score(f,d,"Breakout 5 candle; fallback 60% body + 40% close-location.")
            }
            StrategyFactor.SUPPORT_RESISTANCE -> {
                val hist=c.dropLast(1); val atr=hist.takeLast(14).map{it.high-it.low}.average(); val tol=max(atr*.25,x.close*1e-7)
                val pivots=mutableListOf<Double>()
                for(i in 2 until hist.size-2){ val q=hist[i]; val w=hist.subList(i-2,i+3); if(w.filter{it!==q}.all{q.high>it.high})pivots+=q.high; if(w.filter{it!==q}.all{q.low<it.low})pivots+=q.low }
                val clusters=mutableListOf<MutableList<Double>>()
                pivots.sorted().forEach{p-> if(clusters.isEmpty()||abs(p-clusters.last().average())>tol)clusters+= mutableListOf(p) else clusters.last()+=p}
                val levels=clusters.filter{it.size>=2}.map{it.average()}
                val prev=c[c.size-2]
                val bull=levels.any{prev.close<=it+tol&&x.close>it+tol}
                val bear=levels.any{prev.close>=it-tol&&x.close<it-tol}
                val support=levels.filter{it<=x.close}.maxOrNull(); val resistance=levels.filter{it>=x.close}.minOrNull()
                val d=when { bull->.9; bear->-.9; support!=null&&x.low<=support+tol&&x.close>support->.65; resistance!=null&&x.high>=resistance-tol&&x.close<resistance->-.65; else->0.0 }
                if(levels.isEmpty()) unavailable(f,"Tidak ada zona pivot berulang yang tervalidasi.") else score(f,d,"Pivot 2+2, cluster 0.25 ATR, breakout/rejection.")
            }
            StrategyFactor.TREND -> {
                val y=closes.takeLast(10); val n=y.size; val xm=(n-1)/2.0; val ym=mean(y); val den=(0 until n).sumOf{(it-xm)*(it-xm)}
                val slope=(0 until n).sumOf{(it-xm)*(y[it]-ym)}/den
                score(f,(slope/max(ym*.00015,1e-12)).coerceIn(-1.0,1.0),"Regresi linear 10 close.")
            }
            StrategyFactor.MOMENTUM -> score(f,((x.close-c[c.size-4].close)/c[c.size-4].close/.0015).coerceIn(-1.0,1.0),"ROC 3 candle / 0.15%.")
            StrategyFactor.RSI -> {
                val ch=closes.takeLast(15).zipWithNext{a,b->b-a}; val gain=ch.sumOf{max(it,0.0)}/14; val loss=ch.sumOf{max(-it,0.0)}/14
                val rsi=if(loss==0.0) if(gain>0)100.0 else 50.0 else 100-100/(1+gain/loss)
                score(f,((rsi-50)/20).coerceIn(-1.0,1.0),"RSI 14, pusat 50.")
            }
            StrategyFactor.MACD -> {
                val macd=(27..closes.size).map{end-> val v=closes.take(end); ema(v,12)-ema(v,26)}
                val hist=macd.last()-ema(macd,9)
                score(f,(hist/max(x.close*.00015,1e-12)).coerceIn(-1.0,1.0),"MACD 12/26, signal 9, histogram.")
            }
            StrategyFactor.MOVING_AVERAGE -> {
                val a=mean(closes.takeLast(5)); val b=mean(closes.takeLast(20))
                score(f,((a-b)/max(b*.0005,1e-12)).coerceIn(-1.0,1.0),"SMA 5 dibanding SMA 20.")
            }
            StrategyFactor.BOLLINGER_BANDS -> {
                val v=closes.takeLast(20); val m=mean(v); val sd=sqrt(v.sumOf{(it-m)*(it-m)}/20)
                if(sd==0.0) score(f,0.0,"BB 20, deviasi 2; volatilitas nol.") else {
                    val pct=(x.close-(m-2*sd))/(4*sd); score(f,((pct-.5)*2).coerceIn(-1.0,1.0),"Bollinger 20, 2σ, %B.")
                }
            }
            StrategyFactor.STOCHASTIC -> {
                val ks=(0 until 3).map{offset-> val end=c.size-offset; val w=c.subList(end-14,end); val hi=w.maxOf{it.high}; val lo=w.minOf{it.low}; if(hi==lo)50.0 else 100*(c[end-1].close-lo)/(hi-lo)}
                score(f,((ks.average()-50)/25).coerceIn(-1.0,1.0),"Stochastic %K 14, smoothing 3.")
            }
            StrategyFactor.VOLUME -> {
                if(c.takeLast(20).any{it.volume==null}) unavailable(f,"Data volume tidak tersedia; faktor dikecualikan.")
                else { val avg=c.subList(c.size-20,c.size-1).map{it.volume!!}.average(); if(avg<=0) unavailable(f,"Rata-rata volume nol.") else { val relative=x.volume!!/avg; val pressure=(x.close-x.open)/span; score(f,(pressure*((relative-1)/2).coerceIn(0.0,1.0)).coerceIn(-1.0,1.0),"Volume relatif 19 candle × tekanan body.") } }
            }
        }
    }
}
