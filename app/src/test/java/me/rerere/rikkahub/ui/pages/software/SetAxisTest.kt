package me.rerere.rikkahub.ui.pages.software

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SetAxisTest {
    @Test
    fun frostCanOnlyCoverTheOuterBandOfBothLenses() {
        for (height in listOf(42f, 54f, 108f, 162f)) {
            for (rim in listOf(0f, 1f, 6f, 28f, 84f)) {
                val clear = height - 2f * clearInset(rim, height)
                org.junit.Assert.assertTrue(clear >= height * .789f)
            }
        }
        assertEquals(0f, clearInset(0f, 42f), 0f)
    }

    @Test
    fun `bottom axis keeps the visible one to five order`() {
        assertEquals(
            listOf("此间", "叙说", "记忆之宇", "栖所", "万象"),
            SetAxis.entries.map(SetAxis::label),
        )
    }

    @Test
    fun `every switch involving chat keeps visible motion`() {
        val chat = SetAxis.CHAT
        val cases = listOf(
            SetAxis.HOME to chat,
            chat to SetAxis.HOME,
            chat to chat,
            chat to SetAxis.MEMORY,
            chat to SetAxis.CORE,
            chat to SetAxis.ARMILLARY,
            SetAxis.MEMORY to chat,
            SetAxis.CORE to chat,
            SetAxis.ARMILLARY to chat,
        )

        cases.forEach { (from, to) ->
            assertNotEquals(SetAxisMotion.NONE, setAxisMotion(from, to, reducedMotion = false))
        }
        assertEquals(SetAxisMotion.RESELECT, setAxisMotion(chat, chat, reducedMotion = false))
    }

    @Test
    fun `reduced motion still disables decorative axis motion`() {
        assertEquals(SetAxisMotion.NONE, setAxisMotion(SetAxis.HOME, SetAxis.CHAT, reducedMotion = true))
    }

    @Test
    fun `axis travel reverses when moving back across the dock`() {
        assertEquals(false, setAxisTravelBack(SetAxis.CORE, SetAxis.ARMILLARY))
        assertEquals(true, setAxisTravelBack(SetAxis.ARMILLARY, SetAxis.CORE))
        for (from in listOf(SetAxis.MEMORY, SetAxis.CORE, SetAxis.ARMILLARY)) {
            assertEquals(true, setAxisTravelBack(from, SetAxis.CHAT))
            assertEquals(false, setAxisTravelBack(SetAxis.CHAT, from))
        }
        assertEquals(false, setAxisTravelBack(SetAxis.HOME, SetAxis.CHAT))
        assertEquals(true, setAxisTravelBack(SetAxis.CHAT, SetAxis.HOME))
    }

    @Test
    fun lensStretchDependsOnLagAndResetsAtRest() {
        for (i in 0..400) {
            val x = i / 100f
            assertEquals(0f, lensStretch(x, x), 0f)
            assertEquals(lensStretch(0f, x), lensStretch(x, 0f), 0f)
            org.junit.Assert.assertTrue(lensStretch(0f, x) in 0f..1f)
        }
        org.junit.Assert.assertTrue(lensStretch(1.6f, 1.12f) > 0f)
    }
}
