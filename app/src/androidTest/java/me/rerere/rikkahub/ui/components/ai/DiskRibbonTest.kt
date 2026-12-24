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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiskRibbonTest {
    @Test fun frontLightNeverClosesOverTheTop() {
        val at = Offset(330f, 276f)
        for (r in listOf(4f, 22f, 118f, 340f)) {
            for (pitch in listOf(-1f, 0f, 1f)) {
                val view = diskProjection(r, .5f, 0f, 0f, pitch, 0f, 0f)
                val path = diskStrand(at, view.span, view.bend)
                val verbs = path.iterator().asSequence().map { it.type }.toList()
                assertEquals(1, verbs.count { it == PathSegment.Type.Move })
                assertEquals(0, verbs.count { it == PathSegment.Type.Close })
                val trace = PathMeasure().apply { setPath(path, false) }
                val points = (0..256).map { trace.getPosition(trace.length * it / 256f) }
                assertEquals(at.x - view.span, points.first().x, .01f * r)
                assertEquals(at.x + view.span, points.last().x, .01f * r)
                assertTrue(points.all { it.y >= at.y - .001f && it.y <= at.y + view.bend + .01f })
            }
        }
    }

    @Test fun lightPassesInFrontOfAnEmptyShadowAtBothTiltLimits() {
        val at = Offset(256f, 176f)
        val r = 104f
        for (pitch in listOf(-1f, 0f, 1f)) for (reserve in listOf(0f, 1f)) {
            val image = ImageBitmap(512, 352)
            CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, Canvas(image), Size(512f, 352f)) {
                drawRect(Color.Black)
                accretion(at, r, 0f, .5f, 1f, Color.White, pitch = pitch, reserve = reserve)
            }
            val pixels = image.toPixelMap()
            val view = diskProjection(r, .5f, 0f, 0f, pitch, reserve, 0f)
            val angle = view.heading * PI.toFloat() / 180f
            fun brightness(x: Float, y: Float): Float {
                val u = (at.x + cos(angle) * x - sin(angle) * y).roundToInt()
                val v = (at.y + sin(angle) * x + cos(angle) * y).roundToInt()
                return pixels[u,v].green
            }
            for (i in -30..30) {
                val x = i / 100f
                assertTrue(brightness(x * view.span, view.bend * (1f - x * x)) > .6f)
            }
            assertTrue(brightness(0f, -.5f * r) < .08f)
            assertTrue(brightness(0f, .7f * r) < .08f)
            assertTrue(brightness(0f, -.95f * r) > .22f)
            val rim = view.limbCrossing(r)
            assertTrue(brightness(rim.x, rim.y) > .82f)
            // The trailing arcs must remain visible beside the globe at every tilt.
            for (side in listOf(-1f, 1f)) {
                val lit = (112..194 step 2).sumOf { col ->
                    (-75..75).count { row ->
                        brightness(side * col * .01f * r, row * .01f * r) > .17f
                    }
                }
                assertTrue("Orbit light on side $side at pitch $pitch: $lit", lit > 60)
            }
        }
    }
    @Test fun parkedCheckpointHasLightBeyondTheSingleFrontNeedle() {
        val at = Offset(80f, 80f)
        val r = 20f // 10dp is the parked CheckpointRadius at 2x density.
        val image = ImageBitmap(160, 160)
        CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, Canvas(image), Size(160f, 160f)) {
            drawRect(Color.Black)
            accretion(at, r, 0f, 0f, 1f, Color.White, small = true)
        }
        val pixels = image.toPixelMap()
        val view = diskProjection(r, 0f, 0f, 0f, 0f, 0f, 0f)
        val angle = view.heading * PI.toFloat() / 180f
        // Both wings have light outside the globe and separated from the front
        // strand. This exercises the compact branch rather than the large preview.
        for (side in listOf(-1f, 1f)) {
            var lit = 0
            for (x in 22..34) for (y in -11..-4) {
                val dx = side * x
                val u = (at.x + cos(angle) * dx - sin(angle) * y).roundToInt()
                val v = (at.y + sin(angle) * dx + cos(angle) * y).roundToInt()
                if (pixels[u, v].green > .13f) lit++
            }
            assertTrue("Compact back-orbit light on side $side: $lit", lit > 4)
        }
    }

    @Test fun parkedOrbitsRetainContrastOnBothChatSurfaces() {
        val at = Offset(100f, 80f)
        for (density in listOf(2f, 3.5f)) for (light in listOf(true, false)) {
            val r = 10f * density
            val image = ImageBitmap(200, 160)
            val paper = if (light) Color(0xfffafbff) else Color(0xff393941)
            val ink = if (light) Color(0xff242940) else Color(0xffdedff9)
            CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, Canvas(image), Size(200f, 160f)) {
                drawRect(paper)
                accretion(at, r, 0f, 0f, 1f, ink, small = true)
            }
            val pixels = image.toPixelMap()
            val angle = diskProjection(r, 0f, 0f, 0f, 0f, 0f, 0f).heading * PI.toFloat() / 180f
            fun green(x: Float, y: Float): Float {
                val u = (at.x + r * (cos(angle) * x - sin(angle) * y)).roundToInt()
                val v = (at.y + r * (sin(angle) * x + cos(angle) * y)).roundToInt()
                return pixels[u, v].green
            }
            assertTrue("Upper shadow must stay open", green(0f, -.5f) < .1f)
            for (side in listOf(-1f, 1f)) {
                // Ignore the centre, main ribbon and its glow. Check the returning arcs on both sides.
                val columns = (14..20).count { x ->
                    (2..6).any { y -> abs(green(side * x / 10f, -y / 10f) - paper.green) > .16f }
                }
                assertTrue("Faint orbit ($light, ${density}x, side $side): $columns", columns >= 3)
            }
        }
    }
}
