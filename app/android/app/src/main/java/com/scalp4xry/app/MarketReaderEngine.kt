package com.scalp4xry.app

import android.content.SharedPreferences

/** Single market-reader handoff. Accepts only explicitly labelled, closed M1 OHLC. */
internal class MarketReaderEngine(private val weights: AutomaticWeightEngine) {
    private val history=mutableListOf<StrategyCandle>()
    private var lastResult:StrategyEvaluation?=null
    private var lastResultOpenMs:Long?=null
    private var lastMarketContext:String?=null
    private val analysis=TenFactorAnalysisEngine()

    data class Update(val accepted:Boolean,val status:String,val result:StrategyEvaluation?=null,val maturedOutcome:Boolean=false)

    @Synchronized fun reset(contextKey:String?=null) {
        history.clear();lastResult=null;lastResultOpenMs=null;lastMarketContext=contextKey
    }

    @Synchronized fun ingest(
        ohlc:VisibleM1Ohlc,
        selected:Set<StrategyFactor>,
        nowEpochMs:Long,
        preferences:SharedPreferences
    ):Update {
        val context="${ohlc.symbol}|M1"
        if(lastMarketContext!=null&&lastMarketContext!=context) reset(context)
        lastMarketContext=context
        val openMs=ohlc.openTime.toInstant().toEpochMilli()
        val candle=StrategyCandle(ohlc.symbol,openMs,ohlc.open,ohlc.high,ohlc.low,ohlc.close,ohlc.volume,true)
        if(openMs%60_000L!=0L||nowEpochMs<openMs+60_000L||nowEpochMs-(openMs+60_000L)>90_000L)
            return Update(false,"Waktu candle M1 belum sinkron atau snapshot kedaluwarsa.")
        val previous=history.lastOrNull()
        if(previous?.id==candle.id)return Update(false,"Candle sama sudah diproses.")
        if(previous!=null&&openMs-previous.openTimeEpochMs!=60_000L)
            return Update(false,"Ada celah/perubahan urutan candle M1; riwayat direset dan menunggu sinkronisasi ulang.").also{reset(context)}
        if(previous!=null&&lastResult!=null) {
            // One-minute expiry is measured from the signal candle close to
            // the next candle close, not from the next candle's own open.
            val entryReference = previous.close
            val direction=when { candle.close>entryReference->1; candle.close<entryReference->-1; else->0 }
            val prior=lastResult!!
            weights.recordMaturedOutcome(prior.factors.filter{it.available}.associate{it.factor to it.direction},
                prior.factors.filter{!it.available}.map{it.factor}.toSet(),direction,true)
            weights.persist(preferences)
            lastResult=null
        }
        history+=candle
        if(history.size>240)history.removeAt(0)
        if(history.size<35)return Update(true,"M1 tersinkron • ${history.size}/35 candle tertutup terkumpul.",maturedOutcome=previous!=null&&lastResult!=null)
        val result=analysis.evaluate(history.toList(),selected,weights.weights(selected),nowEpochMs)
        lastResult=result;lastResultOpenMs=openMs
        return Update(true,"Pembacaan market M1 valid • analisis faktor selesai.",result,previous!=null)
    }
}
