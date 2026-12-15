package com.scalp4xry.app

import android.content.SharedPreferences
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** Adaptive weights learned from matured, independently attributed factor outcomes. */
internal class AutomaticWeightEngine(
    private val priorStrength: Double = 20.0,
    private val minimumWeight: Double = 2.0,
    private val maximumWeight: Double = 40.0
) {
    data class Stats(val wins: Int = 0, val losses: Int = 0, val observations: Int = 0, val unavailable: Int = 0) {
        val samples: Int get() = wins + losses
    }
    private val stats = mutableMapOf<StrategyFactor, Stats>()
    init { require(priorStrength > 0 && minimumWeight >= 0 && maximumWeight >= minimumWeight) }

    @Synchronized fun restore(preferences: SharedPreferences) {
        stats.clear()
        val root = runCatching { JSONObject(preferences.getString("factor_outcome_stats_v1", "{}") ?: "{}") }.getOrNull() ?: return
        StrategyFactor.entries.forEach { factor ->
            val item = root.optJSONObject(factor.key) ?: return@forEach
            stats[factor] = Stats(item.optInt("wins"),item.optInt("losses"),item.optInt("observations"),item.optInt("unavailable"))
        }
    }

    @Synchronized fun persist(preferences: SharedPreferences) {
        val root=JSONObject()
        stats.forEach{(factor,s)->root.put(factor.key,JSONObject().put("wins",s.wins).put("losses",s.losses).put("observations",s.observations).put("unavailable",s.unavailable))}
        preferences.edit().putString("factor_outcome_stats_v1",root.toString()).apply()
    }

    @Synchronized fun performance(): Map<StrategyFactor,Stats> = stats.toMap()

    /** Called only after the one-minute forward candle has fully closed and passed validation. */
    @Synchronized fun recordMaturedOutcome(
        factorDirections: Map<StrategyFactor,Double>,
        unavailable: Set<StrategyFactor>,
        marketDirection: Int,
        horizonClosed: Boolean
    ) {
        require(horizonClosed) { "Outcome masa depan belum matang; look-ahead update ditolak." }
        require(marketDirection in -1..1)
        unavailable.forEach { f -> val s=stats[f]?:Stats(); stats[f]=s.copy(unavailable=s.unavailable+1) }
        if(marketDirection==0) return
        factorDirections.forEach{(f,d)->
            require(d.isFinite()&&d in -1.0..1.0)
            val s=stats[f]?:Stats()
            if(d==0.0) {
                stats[f]=s.copy(observations=s.observations+1)
            } else {
                val won=d*marketDirection>0
                stats[f]=s.copy(wins=s.wins+if(won)1 else 0,losses=s.losses+if(won)0 else 1,observations=s.observations+1)
            }
        }
    }

    @Synchronized fun weights(selected: Set<StrategyFactor>): Map<StrategyFactor,Double> {
        if(selected.isEmpty()) return emptyMap()
        val list=selected.sortedBy{it.ordinal}; val n=list.size
        val lower=min(minimumWeight,100.0/n); val upper=max(maximumWeight,100.0/n)
        val strength=list.map{f->
            val s=stats[f]?:Stats()
            val posterior=(s.wins+2.0)/(s.samples+4.0)
            val confidence=s.samples.toDouble()/(s.samples+priorStrength)
            val coverage=if(s.observations+s.unavailable==0)1.0 else s.observations.toDouble()/(s.observations+s.unavailable)
            max(.05,(.5+confidence*(posterior-.5))*coverage)
        }
        val output=DoubleArray(n); val active=list.indices.toMutableSet(); var remaining=100.0
        while(active.isNotEmpty()){
            val denominator=active.sumOf{strength[it]}
            if(denominator<=0) break
            val capped=active.filter{strength[it]*remaining/denominator<lower || strength[it]*remaining/denominator>upper}
            if(capped.isEmpty()){active.forEach{output[it]=strength[it]*remaining/denominator};break}
            capped.forEach{i-> val proposed=strength[i]*remaining/denominator; output[i]=proposed.coerceIn(lower,upper); remaining-=output[i];active.remove(i)}
        }
        val drift=100.0-output.sum()
        if(kotlin.math.abs(drift)>1e-8){val i=list.indices.firstOrNull{output[it]+drift in lower-1e-7..upper+1e-7}?:0;output[i]+=drift}
        return list.indices.associate{list[it] to output[it]}
    }
}
