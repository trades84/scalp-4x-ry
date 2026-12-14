package com.scalp4xry.app

import android.graphics.Bitmap
import com.google.mlkit.vision.text.Text
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Converts candle pixel geometry to price only with a validated axis calibration. */
internal object ChartOhlcExtractor {
    data class Candle(val xCenter:Int,val open:Double,val high:Double,val low:Double,val close:Double,val bullish:Boolean)
    data class Result(val axisMarks:Int,val detectedCandles:Int,val latest:Candle?,val status:String)
    private data class Mark(val y:Double,val price:Double)
    private data class Column(val x:Int,val ys:IntArray)
    private data class Calibration(val y1:Double,val p1:Double,val slope:Double) {
        fun priceAt(y:Double)=p1+(y-y1)*slope
    }

    fun extract(bitmap:Bitmap, lines:List<Text.Line>):Result {
        val marks=lines.mapNotNull { line ->
            val box=line.boundingBox ?: return@mapNotNull null
            if(box.centerX()<bitmap.width*0.68f) return@mapNotNull null
            val p=parsePrice(line.text) ?: return@mapNotNull null
            if(p<=0.0) return@mapNotNull null
            Mark(box.centerY().toDouble(),p)
        }.distinctBy { (it.y/3.0).toInt() to it.price }.sortedBy { it.y }
        if(marks.size<2) return Result(marks.size,0,null,"Label skala harga kanan kurang dari dua.")
        val cal=calibrate(marks) ?: return Result(marks.size,0,null,"Kalibrasi sumbu harga tidak konsisten.")
        val axisLeft=lines.mapNotNull { it.boundingBox?.takeIf { b -> b.centerX()>bitmap.width*0.68f }?.left }.minOrNull()
            ?: (bitmap.width*0.88f).toInt()
        val left=(bitmap.width*0.015f).toInt()
        val right=(axisLeft-8).coerceIn((bitmap.width*0.45f).toInt(),(bitmap.width*0.97f).toInt())
        val top=max(0,(marks.first().y-45).toInt())
        val bottom=min(bitmap.height-1,(marks.last().y+45).toInt())
        if(bottom-top<70 || right-left<100) return Result(marks.size,0,null,"Area grafik tidak cukup.")
        val columns=mutableListOf<Column>()
        for(x in left until right step 2) {
            val ys=ArrayList<Int>()
            for(y in top..bottom step 2) if(isCandle(bitmap.getPixel(x,y))) ys.add(y)
            if(ys.size>=2) columns.add(Column(x,ys.toIntArray()))
        }
        if(columns.isEmpty()) return Result(marks.size,0,null,"Piksel candle tidak ditemukan.")
        val clusters=mutableListOf<MutableList<Column>>()
        for(col in columns) {
            val group=clusters.lastOrNull()
            if(group==null || col.x-group.last().x>6) clusters.add(mutableListOf(col)) else group.add(col)
        }
        val candles=clusters.mapNotNull { group ->
            if(group.size<2) return@mapNotNull null
            val x1=group.first().x; val x2=group.last().x
            if(x2-x1+1 !in 3..34) return@mapNotNull null
            val ys=group.flatMap { it.ys.asIterable() }
            val wickTop=ys.minOrNull() ?: return@mapNotNull null
            val wickBottom=ys.maxOrNull() ?: return@mapNotNull null
            val counts=mutableMapOf<Int,Int>()
            group.forEach { col -> col.ys.forEach { y -> val bucket=(y/2)*2; counts[bucket]=(counts[bucket]?:0)+1 } }
            val body=counts.filterValues { it>=max(2,(group.size*0.45).toInt()) }.keys.sorted()
            if(body.size<2) return@mapNotNull null
            val bodyTop=body.first(); val bodyBottom=body.last()+1
            val color=bodyColor(bitmap,x1,x2,bodyTop,bodyBottom) ?: return@mapNotNull null
            val high=cal.priceAt(wickTop.toDouble()); val low=cal.priceAt(wickBottom.toDouble())
            val a=cal.priceAt(bodyTop.toDouble()); val b=cal.priceAt(bodyBottom.toDouble())
            val bullish=color>0
            val open=if(bullish)b else a
            val close=if(bullish)a else b
            if(!listOf(open,high,low,close).all { it.isFinite() && it>0.0 }) return@mapNotNull null
            if(high+1e-9<max(open,close) || low-1e-9>min(open,close)) return@mapNotNull null
            Candle((x1+x2)/2,open,high,low,close,bullish)
        }
        val latest=candles.lastOrNull()
        return if(latest==null) Result(marks.size,0,null,"Sumbu terkalibrasi, tetapi candle belum terdeteksi konsisten.")
        else Result(marks.size,candles.size,latest,"Skala harga terkalibrasi; kandidat candle terdeteksi. Timestamp dan status candle tertutup masih wajib diverifikasi.")
    }

    private fun calibrate(m:List<Mark>):Calibration? {
        // OCR can misread one axis tick. Search all descending-price pairs and
        // select the linear calibration supported by the largest consistent subset.
        if (m.size < 3) return null
        var best: Calibration? = null
        var bestInliers = 0
        var bestError = Double.POSITIVE_INFINITY
        for (i in 0 until m.lastIndex) {
            for (j in i + 1 until m.size) {
                val a = m[i]
                val b = m[j]
                val dy = b.y - a.y
                if (dy < 28.0 || a.price <= b.price) continue
                val slope = (b.price - a.price) / dy
                if (!slope.isFinite() || slope >= 0.0) continue
                val totalRange = abs(a.price - b.price)
                val tolerance = max(totalRange * 0.035, abs(slope) * 16.0)
                var inliers = 0
                var error = 0.0
                for (mark in m) {
                    val residual = abs((a.price + (mark.y - a.y) * slope) - mark.price)
                    if (residual <= tolerance) {
                        inliers++
                        error += residual / max(abs(slope), 1e-12)
                    }
                }
                if (inliers > bestInliers || (inliers == bestInliers && error < bestError)) {
                    bestInliers = inliers
                    bestError = error
                    best = Calibration(a.y, a.price, slope)
                }
            }
        }
        // Require at least three aligned ticks and most of the OCR labels.
        return best?.takeIf { bestInliers >= 3 && bestInliers >= (m.size * 2 + 2) / 3 }
    }

    private fun parsePrice(raw:String):Double? {
        val token=Regex("[-+]?[0-9][0-9.,]*").find(raw)?.value ?: return null
        val decimalPart=token.substringAfterLast('.', token.substringAfterLast(',', ""))
        if(decimalPart.length<4) return null
        val normalized=when {
            token.contains(',') && token.contains('.') -> if(token.lastIndexOf(',')>token.lastIndexOf('.')) token.replace(".","").replace(',','.') else token.replace(",","")
            token.contains(',')->token.replace(',','.')
            else->token
        }
        return normalized.toDoubleOrNull()
    }
    private fun isCandle(c:Int):Boolean {
        val r=(c shr 16) and 255; val g=(c shr 8) and 255; val b=c and 255
        return (g>105 && g>r*1.28 && g>b*1.12) || (r>145 && r>g*1.28 && r>b*1.15)
    }
    private fun bodyColor(bitmap:Bitmap,l:Int,r:Int,t:Int,b:Int):Int? {
        var green=0; var red=0
        for(x in l..r) for(y in t..b step 2) {
            val c=bitmap.getPixel(x,y); val rr=(c shr 16) and 255; val g=(c shr 8) and 255; val bb=c and 255
            if(g>105 && g>rr*1.28 && g>bb*1.12) green++
            if(rr>145 && rr>g*1.28 && rr>bb*1.15) red++
        }
        if(max(green,red)<4 || min(green,red).toDouble()/max(green,red)>0.35) return null
        return if(green>red) 1 else -1
    }
}
