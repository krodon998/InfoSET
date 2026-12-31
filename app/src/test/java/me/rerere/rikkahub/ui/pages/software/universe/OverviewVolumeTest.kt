package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewVolumeTest {
    private data class Lens(val x: Float, val y: Float, val depth: Float, val radius: Float)

    private fun opening(w: Float, h: Float, count: Int = 6, spread: Float = .84f): List<Lens> {
        val x = FloatArray(count) { cos(2.0 * PI * it / count).toFloat() * spread }
        val y = FloatArray(count)
        val z = FloatArray(count) { sin(2.0 * PI * it / count).toFloat() * spread }
        val radius = FloatArray(count) { .58f }
        val bias = FloatArray(count) { if (it == 2) .18f else 0f }
        arrangeOverview(w, h, x, y, z, radius, bias)
        return x.indices.map { i ->
            val u = x[i] * cos(SKY_YAW) + z[i] * sin(SKY_YAW)
            val v = z[i] * cos(SKY_YAW) - x[i] * sin(SKY_YAW)
            val depth = v * cos(SKY_PITCH) + y[i] * sin(SKY_PITCH) + bias[i]
            val s = .43f * .84f * min(w, h) * 2.75f / (2.75f - depth)
            Lens(w / 2 + u * s, h / 2 + (y[i] * cos(SKY_PITCH) - v * sin(SKY_PITCH)) * s, depth, radius[i] * s)
        }
    }

    @Test fun sixFoldersHaveSeparateCentresAndKeepTheirDepth() {
        val view = opening(390f, 844f)
        assertEquals(view, opening(390f, 844f))
        assertTrue(view.maxOf { it.depth } - view.minOf { it.depth } > .6f)
        assertTrue(view.maxOf { it.radius } > view.minOf { it.radius } * 1.2f)
        for (i in view.indices) for (j in 0 until i) {
            val a = view[i]
            val b = view[j]
            assertTrue(hypot(a.x - b.x, a.y - b.y) >= .87f * (a.radius + b.radius))
        }
    }

    @Test fun openingUsesBothHalvesOfAnUprightPortraitWithoutStackingTheCentres() {
        val view = opening(390f, 844f, 6)
        assertEquals(0f, SKY_PITCH, 0f)
        assertTrue(view.minOf { it.y } < 844f * .36f)
        assertTrue(view.maxOf { it.y } > 844f * .64f)
        assertTrue(view.all { it.x in it.radius..(390f-it.radius) && it.y in it.radius..(844f-it.radius) })
    }

    @Test fun emptyAndCoincidentLayoutsStayInFrame() {
        assertTrue(opening(360f, 720f, 0).isEmpty())
        for ((w, h) in listOf(360f to 360f, 720f to 360f, 390f to 844f)) {
            val view = opening(w, h, spread = 0f)
            assertEquals(6, view.map { it.x to it.y }.distinct().size)
            assertTrue(view.all { it.x in it.radius..(w - it.radius) && it.y in it.radius..(h - it.radius) })
        }
    }
}
