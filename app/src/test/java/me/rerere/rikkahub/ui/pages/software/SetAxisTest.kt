package me.rerere.rikkahub.ui.pages.software

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SetAxisTest {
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
}
