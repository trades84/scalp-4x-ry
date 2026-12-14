package com.scalp4xry.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChartOhlcExtractorAxisTest {
    @Test
    fun fitsLinearPriceAxisAndInterpolatesBetweenLabels() {
        val labels = listOf(
            ChartOhlcExtractor.AxisLabel(100.0, 641.8672790000),
            ChartOhlcExtractor.AxisLabel(250.0, 641.8672785000),
            ChartOhlcExtractor.AxisLabel(400.0, 641.8672780000),
            ChartOhlcExtractor.AxisLabel(550.0, 641.8672775000)
        )

        val fit = ChartOhlcExtractor.calibrateAxis(labels)

        requireNotNull(fit)
        assertEquals(641.8672782500, fit.priceAt(325.0), 1e-10)
        assertEquals(-0.0000000033333333, fit.pricePerPixel, 1e-14)
    }

    @Test
    fun rejectsInsufficientLabels() {
        val labels = listOf(
            ChartOhlcExtractor.AxisLabel(100.0, 641.867279),
            ChartOhlcExtractor.AxisLabel(300.0, 641.867278)
        )
        assertNull(ChartOhlcExtractor.calibrateAxis(labels))
    }

    @Test
    fun rejectsNonMonotonicPriceLabels() {
        val labels = listOf(
            ChartOhlcExtractor.AxisLabel(100.0, 641.867279),
            ChartOhlcExtractor.AxisLabel(250.0, 641.867278),
            ChartOhlcExtractor.AxisLabel(400.0, 641.8672785)
        )
        assertNull(ChartOhlcExtractor.calibrateAxis(labels))
    }

    @Test
    fun toleratesOneOcrOutlierButFitsConsensus() {
        val labels = listOf(
            ChartOhlcExtractor.AxisLabel(100.0, 641.8672790),
            ChartOhlcExtractor.AxisLabel(250.0, 641.8672785),
            ChartOhlcExtractor.AxisLabel(400.0, 641.8672780),
            ChartOhlcExtractor.AxisLabel(550.0, 641.8672775),
            ChartOhlcExtractor.AxisLabel(700.0, 641.8672760),
            ChartOhlcExtractor.AxisLabel(850.0, 641.8672765)
        )

        val fit = ChartOhlcExtractor.calibrateAxis(labels)

        requireNotNull(fit)
        assertEquals(641.86727825, fit.priceAt(325.0), 1e-10)
    }

    @Test
    fun rejectsIrregularScaleThatCannotReachConsensus() {
        val labels = listOf(
            ChartOhlcExtractor.AxisLabel(100.0, 641.8672790),
            ChartOhlcExtractor.AxisLabel(250.0, 641.8672785),
            ChartOhlcExtractor.AxisLabel(400.0, 641.8672770),
            ChartOhlcExtractor.AxisLabel(550.0, 641.8672750)
        )
        assertNull(ChartOhlcExtractor.calibrateAxis(labels))
    }
}
