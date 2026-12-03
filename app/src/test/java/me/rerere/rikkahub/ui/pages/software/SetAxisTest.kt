package me.rerere.rikkahub.ui.pages.software

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetAxisTest {
    @Test
    fun `every switch to or from chat snaps without transition`() {
        SetAxis.entries.forEach { axis ->
            assertTrue(shouldSnapAxisSwitch(SetAxis.CHAT, axis))
            assertTrue(shouldSnapAxisSwitch(axis, SetAxis.CHAT))
        }
    }

    @Test
    fun `switches outside chat keep their transition`() {
        assertFalse(shouldSnapAxisSwitch(SetAxis.HOME, SetAxis.MEMORY))
        assertFalse(shouldSnapAxisSwitch(SetAxis.CORE, SetAxis.ARMILLARY))
    }
}
