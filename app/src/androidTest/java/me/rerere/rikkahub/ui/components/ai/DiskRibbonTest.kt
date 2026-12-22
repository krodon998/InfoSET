package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiskRibbonTest {
    @Test
    fun bothTurnsBelongToOneClosedContourAtEveryScale() {
        val at = Offset(332.5f, 278.25f)
        for (r in listOf(4f, 22f, 118f, 340f)) {
            for (tilt in listOf(.061f, .2f, .379f)) {
                for (scale in listOf(1.53f, 1.68f)) {
                    val path = diskRibbon(at, r, r * scale, tilt)
                    val verbs = path.iterator().asSequence().map { it.type }.toList()
                    assertEquals(1, verbs.count { it == PathSegment.Type.Move })
                    assertEquals(1, verbs.count { it == PathSegment.Type.Close })
                    // getBounds() includes the conic control points beyond the visible turns.
                    val trace = PathMeasure().apply { setPath(path, false) }
                    val points = (0 until 1024).map { trace.getPosition(trace.length * it / 1024f) }
                    assertEquals(at.x - r * scale, points.minOf { it.x }, .01f * r)
                    assertEquals(at.x + r * scale, points.maxOf { it.x }, .01f * r)
                    assertTrue(points.minOf { it.y } < at.y - r && points.maxOf { it.y } > at.y)
                }
            }
        }
    }

    @Test
    fun luminousStrokeSurvivesCompositingAcrossTheHorizonAndBothTips() {
        val at = Offset(256f, 176f)
        val r = 104f
        for (pitch in listOf(-1f, 0f, 1f)) for (reserve in listOf(0f, 1f)) {
            val image = ImageBitmap(512, 352)
            CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, Canvas(image), Size(512f, 352f)) {
                drawRect(Color.Black)
                accretion(at, r, 0f, .5f, 1f, Color.White, pitch = pitch, reserve = reserve)
            }
            val pixels = image.toPixelMap()
            val angle = (-15f + 13f * pitch) * PI.toFloat() / 180f
            val ribbon = diskRibbon(Offset.Zero, r, r * (1.68f - .15f * reserve), .22f + .107f * pitch)
            val trace = PathMeasure().apply { setPath(ribbon, false) }
            for (i in 0 until 1024) {
                val point = trace.getPosition(trace.length * i / 1024f)
                val x = (at.x + cos(angle) * point.x - sin(angle) * point.y).roundToInt()
                val y = (at.y + sin(angle) * point.x + cos(angle) * point.y).roundToInt()
                val lit = (x - 1..x + 1).any { u -> (y - 1..y + 1).any { v -> pixels[u, v].green > .64f } }
                assertTrue("gap at ($x, $y) pitch=$pitch reserve=$reserve", lit)
            }
        }
    }
}
