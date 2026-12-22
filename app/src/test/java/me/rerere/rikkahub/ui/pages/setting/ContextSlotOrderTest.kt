package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.ContextPreset
import me.rerere.rikkahub.data.ai.ContextPresetSlotState
import me.rerere.rikkahub.data.ai.ContextSlot
import me.rerere.rikkahub.data.ai.ContextSlotScope
import me.rerere.rikkahub.data.ai.changed
import me.rerere.rikkahub.data.ai.normalized
import me.rerere.rikkahub.data.ai.previewSlots
import me.rerere.rikkahub.data.ai.rollbackLast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ContextSlotOrderTest {
    private fun ContextConfiguration.ids() = previewSlots().sortedBy { it.order }.map { it.id }

    @Test
    fun everyDefaultDropMatchesThePreviewAfterSavingAndOnlyChangesTheMovedOrder() {
        val base = ContextConfiguration()
        val ids = base.ids()
        for (slot in base.slots.filterNot { it.locked }) {
            for ((position, target) in ids.withIndex()) {
                val expected = ids.toMutableList().apply { remove(slot.id); add(position, slot.id) }
                val moved = base.moveSlot(slot.id, target).normalized()
                assertEquals(expected, moved.ids())
                assertEquals(base.slots, moved.slots.map { if (it.id == slot.id) slot else it })
            }
        }
    }

    @Test
    fun aDragInsideAPresetKeepsTheBaseScopeOverridesOrphansAndHistory() {
        val scope = ContextSlotScope(global = false, projectId = "example")
        val entry = ContextPresetSlotState("custom", false, 11, 90, 125, scope)
        val orphan = ContextPresetSlotState("missing", true, 8)
        val preset = ContextPreset("current", "test", listOf(entry, orphan))
        val other = preset.copy(id = "other")
        val base = ContextConfiguration()
        val draft = base.copy(
            slots = base.slots + ContextSlot(id = "custom", content = "test", order = 500),
            presets = listOf(preset, other),
            activePresetId = preset.id,
        )
        val moved = draft.moveSlot("custom", "style_profile")
        assertEquals("custom", moved.ids()[moved.ids().indexOf("style_profile") + 1])
        assertEquals(draft.slots, moved.slots)
        assertEquals(listOf(entry.copy(order = 31), orphan), moved.presets.first().slots)
        assertEquals(other, moved.presets.last())
        assertEquals(draft.history, moved.history)
        val saved = draft.changed("user", "save", "test") { moved }
        assertEquals(draft.presets, saved.rollbackLast().presets)
    }

    @Test
    fun duplicateAndBoundaryOrdersLeaveRoomWithoutRewritingLockedSlots() {
        for (rank in listOf(-10_000, 0, 10_000)) {
            val slots = listOf("a", "b", "c", "d").map { ContextSlot(id = it, order = rank) }
            val base = ContextConfiguration(slots = slots)
            for (id in base.ids()) {
                for ((index, target) in base.ids().withIndex()) {
                    val moved = base.moveSlot(id, target)
                    assertEquals(base.ids().toMutableList().apply { remove(id); add(index, id) }, moved.ids())
                    assertEquals(moved.slots, moved.slots.map { it.copy(order = it.order.coerceIn(-10_000, 10_000)) })
                }
            }
        }
        val base = ContextConfiguration()
        val locked = base.slots.single { it.locked }
        val draft = base.copy(slots = base.slots + ContextSlot("near", order = locked.order - 1))
        val moved = draft.moveSlot("core_bond", "near").normalized()
        assertEquals(locked, moved.slots.single { it.locked })
        assertEquals(listOf("near", "core_bond", locked.id), moved.ids().takeLast(3))
    }

    @Test
    fun missingUnmovedOrLockedCardsNeverWrite() {
        val draft = ContextConfiguration()
        assertSame(draft, draft.moveSlot("missing", "core_bond"))
        assertSame(draft, draft.moveSlot("core_bond", "missing"))
        assertSame(draft, draft.moveSlot("core_bond", "core_bond"))
        assertSame(draft, draft.moveSlot("current_user_message", "core_bond"))
        val packed = ContextConfiguration(slots = listOf(
            ContextSlot("moving", order = 0),
            ContextSlot("left", order = 10, locked = true),
            ContextSlot("right", order = 11, locked = true),
        ))
        assertSame(packed, packed.moveSlot("moving", "left"))
    }
}
