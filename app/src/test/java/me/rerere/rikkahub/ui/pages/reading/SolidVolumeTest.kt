package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SolidVolumeTest {
    private val center = Offset(271f, 192f)

    private fun camera(f: Float, spine: Boolean = false) = VolumeCamera(f, center, 384f, spine)

    @Test
    fun rigidBasisNeverStretchesTheBookDuringDrag() {
        for (spine in listOf(true, false)) for (i in 0..100) {
            val c = camera(i / 100f, spine)
            for (axis in listOf(c.right, c.down, c.front)) assertEquals(1f, axis dot axis, .00001f)
            assertEquals(0f, c.right dot c.down, .00001f)
            assertEquals(0f, c.right dot c.front, .00001f)
            assertEquals(0f, c.down dot c.front, .00001f)
        }
    }

    @Test
    fun theCoverTextureStaysOnThePhysicalCaseAtEveryAngle() {
        for (spine in listOf(true, false)) for (i in 0..50) {
            val c = camera(i / 50f, spine)
            for (x in listOf(0f, 304f, 608f)) for (y in listOf(0f, 400f, 800f)) {
                val model = c.project(x, y, 62f)
                val texture = c.face(62f).map(Offset(x, y))
                assertEquals(model.x, texture.x, .001f)
                assertEquals(model.y, texture.y, .001f)
            }
        }
    }

    @Test
    fun bothViewsConvergeToTheSameSolidVolume() {
        val a = camera(0f, true)
        val b = camera(0f)
        val edge = a.project(0f, 400f, 62f).x - a.project(0f, 400f, -62f).x
        val width = b.project(608f, 400f, 62f).x - b.project(0f, 400f, 62f).x
        assertTrue(edge / 384f in 0.13f..0.16f)
        assertTrue(width / 384f in 0.70f..0.74f)
        assertTrue(!a.sees(a.front, 62f))
        assertTrue(b.sees(b.front, 62f))
        for (x in listOf(0f, 608f)) for (z in listOf(-62f, 62f)) {
            assertEquals(camera(1f, true).project(x, 0f, z), camera(1f).project(x, 0f, z))
        }
    }
}
