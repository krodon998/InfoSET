package me.rerere.rikkahub.ui.components.ai

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReasoningScaleTest {
    @Test
    fun noGapsAtTheTopOrAtQuadrantBoundaries() {
        val pitch = (2.0 * PI / ORBIT_TICKS).toFloat()
        for (i in 0 until ORBIT_TICKS) {
            val a = orbitTickAngle(i)
            val next = if (i + 1 == ORBIT_TICKS) orbitTickAngle(0) + (2 * PI).toFloat() else orbitTickAngle(i + 1)
            assertEquals(pitch, next - a, .00001f)
        }
        assertEquals(192, ORBIT_TICKS)
        assertEquals(-1f, sin(orbitTickAngle(0)), .00001f)
        assertEquals(1f, cos(orbitTickAngle(48)), .00001f)
        assertEquals(1f, sin(orbitTickAngle(96)), .00001f)
        assertEquals(-1f, cos(orbitTickAngle(144)), .00001f)
    }

    @Test
    fun labelsStayOnTheirOwnRingsInOneColumnEvenWithTheKeyboardOpen() {
        for (u in listOf(1f, 2.625f, 3.5f)) for (count in 2..7) for (step in listOf(21f, 27f, 36f)) {
            val orbit = ReasoningOrbit(count, step * u, u)
            for (anchor in listOf(24f, 65f, 160f, 296f)) for (text in listOf(12f, 25f, 98f, 240f)) {
                val column = orbit.column(anchor * u, 320f * u, text * u)
                assertTrue(column.centerX - column.width / 2 >= 9.99f * u)
                assertTrue(column.centerX + column.width / 2 <= 310.01f * u)
                var previous = 0f
                for (i in 0 until count) {
                    val rise = column.rise(orbit.radius(i))
                    assertEquals(orbit.radius(i), hypot(column.dx, rise), .001f)
                    assertEquals(i, orbit.hit(column.centerX - anchor * u, -rise))
                    assertTrue(rise - previous >= orbit.step - .001f)
                    previous = rise
                }
            }
        }
    }

    @Test
    fun everyTickKeepsItsOriginalGestureTarget() {
        val orbit = ReasoningOrbit(7, 35f, 1f)
        repeat(7) { i ->
            repeat(ORBIT_TICKS) { tick ->
                val a = orbitTickAngle(tick)
                val r = orbit.radius(i)
                assertEquals(i, orbit.hit(r * cos(a), r * sin(a)))
            }
        }
    }
}
