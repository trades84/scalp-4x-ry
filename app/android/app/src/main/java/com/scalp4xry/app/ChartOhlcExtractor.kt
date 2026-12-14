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
        if(marks.size<3) return Result(marks.size,0,null,"Minimal tiga label harga sumbu kanan harus terbaca.")
        val cal=calibrate(marks) ?: return Result(marks.size,0,null,"Kalibrasi sumbu harga tidak konsisten.")
        val axisLeft=lines.mapNotNull { it.boundingBox?.takeIf { b -> b.centerX()>bitmap.width*0.68f }?.left }.minOrNull()
            ?: (bitmap.width*0.88f).toInt()
        val left=(bitmap.width*0.015f).toInt()
        val right=(axisLeft-8).coerceIn((bitmap.width*0.45f).toInt(),(bitmap.width*0.97f).toInt())
        val top=max(0,(marks.first().y-45).toInt())
        val bottom=min(bitmap.height-1,(marks.last().y+45).toInt())
        if(bottom-top<70 || right-left<100) return Result(marks.size,0,null,"Area grafik tidak cukup.")
        val roiLeft=(bitmap.width*0.01f).toInt().coerceAtLeast(0)
        val roiRight=(axisLeft-5).coerceIn((bitmap.width*0.45f).toInt(),bitmap.width-1)
        val roiTop=max(0,(marks.first().y-65).toInt())
        val roiBottom=min(bitmap.height-1,(marks.last().y+65).toInt())
        val candles=detectConnectedCandles(bitmap,roiLeft,roiRight,roiTop,roiBottom,cal)
            .sortedBy { it.xCenter }
        val latest=candles.lastOrNull()
        return when {
            candles.size < 8 -> Result(marks.size,candles.size,null,"Hanya ${candles.size} candle visual terdeteksi; minimal 8 kandidat diperlukan. OHLC ditahan agar tidak menampilkan angka dari deteksi parsial.")
            latest == null -> Result(marks.size,candles.size,null,"Candle terbaru belum terdeteksi konsisten.")
            else -> Result(marks.size,candles.size,latest,"Skala harga terkalibrasi; kandidat visual terdeteksi. Simbol, waktu M1, dan status candle tertutup tetap wajib diverifikasi.")
        }
    }

    /**
     * Segment candles by horizontal color runs instead of 8-neighbour connected
     * components. Connected components can join neighboring wicks/bodies or
     * split one candle when anti-aliasing creates a one-pixel break.
     */
    private fun detectConnectedCandles(
        bitmap:Bitmap,left:Int,right:Int,top:Int,bottom:Int,cal:Calibration
    ):List<Candle> {
        val w=right-left+1
        val h=bottom-top+1
        if(w<20 || h<30) return emptyList()

        data class ColumnData(val x:Int,val ys:IntArray,val green:Int,val red:Int) {
            val direction:Int get() = if(green>red) 1 else if(red>green) -1 else 0
        }
        val columns=ArrayList<ColumnData>()
        for(x in 0 until w) {
            val ys=IntArray(h)
            var count=0
            var green=0
            var red=0
            for(y in 0 until h) {
                val color=bitmap.getPixel(left+x,top+y)
                if(!isCandle(color)) continue
                ys[count++]=y
                val rr=(color shr 16) and 255
                val gg=(color shr 8) and 255
                val bb=color and 255
                if(gg>105 && gg>rr*1.28 && gg>bb*1.12) green++
                if(rr>145 && rr>gg*1.28 && rr>bb*1.15) red++
            }
            if(count>=2 && max(green,red)>=2 && min(green,red).toDouble()/max(green,red)<=0.30) {
                columns.add(ColumnData(x,ys.copyOf(count),green,red))
            }
        }
        if(columns.isEmpty()) return emptyList()

        val found=mutableListOf<Candle>()
        var run=mutableListOf<ColumnData>()
        fun flush() {
            if(run.size<2) { run.clear(); return }
            val direction=run.sumOf { it.green } - run.sumOf { it.red }
            if(direction==0) { run.clear(); return }
            val minY=run.minOf { it.ys.minOrNull() ?: h }
            val maxY=run.maxOf { it.ys.maxOrNull() ?: -1 }
            val minX=run.first().x
            val maxX=run.last().x
            val width=maxX-minX+1
            val height=maxY-minY+1
            if(width !in 2..12 || height !in 6..240 || height<width) { run.clear(); return }

            val rowCounts=IntArray(h)
            run.forEach { column -> column.ys.forEach { y -> rowCounts[y]++ } }
            val bodyThreshold=max(2,(run.size*0.45).toInt())
            var bodyTop=-1
            var bodyBottom=-1
            for(y in minY..maxY) {
                if(rowCounts[y]>=bodyThreshold) {
                    if(bodyTop<0) bodyTop=y
                    bodyBottom=y
                }
            }
            if(bodyTop<0 || bodyBottom<=bodyTop) { run.clear(); return }

            val high=cal.priceAt((top+minY).toDouble())
            val low=cal.priceAt((top+maxY).toDouble())
            val edgeTop=cal.priceAt((top+bodyTop).toDouble())
            val edgeBottom=cal.priceAt((top+bodyBottom+1).toDouble())
            val bullish=direction>0
            val open=if(bullish) edgeBottom else edgeTop
            val close=if(bullish) edgeTop else edgeBottom
            if(listOf(open,high,low,close).all { it.isFinite() && it>0.0 } &&
                high+1e-9>=max(open,close) && low-1e-9<=min(open,close)) {
                found.add(Candle(left+(minX+maxX)/2,open,high,low,close,bullish))
            }
            run.clear()
        }

        for(column in columns) {
            if(run.isEmpty()) {
                run.add(column)
                continue
            }
            val previous=run.last()
            val sameDirection=(previous.direction==column.direction)
            val horizontalGap=column.x-previous.x
            if(sameDirection && horizontalGap<=2 && horizontalGap>=1) {
                run.add(column)
            } else {
                flush()
                run.add(column)
            }
        }
        flush()
        return found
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
