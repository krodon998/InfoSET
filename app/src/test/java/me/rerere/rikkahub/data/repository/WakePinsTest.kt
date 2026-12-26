package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class WakePinsTest {
    private val all = (1..7).map { WakeRef("$it", 10L, "a") }
    @Test fun sixOnlyAndNeverMarkDoneByReading() {
        val six = all.take(6).fold(WakePins()) { pins, ref -> pins.toggle(ref, true, all) }
        assertEquals(6, six.live(all).size)
        assertEquals(six, six.toggle(all.first(), true, all))
        assertTrue(runCatching { six.toggle(all.last(), true, all) }.isFailure)
        assertEquals(5, six.toggle(all.first(), false, all).refs.size)
    }
    @Test fun withdrawnPinsDoNotReappearWhenTaskReturns() {
        val ref = all.first()
        val pinned = WakePins(listOf(ref))
        assertSame(pinned, pinned.prune(all))
        val pruned = pinned.prune(all.drop(1))
        assertTrue(pruned.live(all).isEmpty())
        assertEquals(listOf(ref), pruned.toggle(ref, true, all).refs)
    }
    @Test fun hiddenEditedOrRecreatedTasksCannotLeak() {
        val ref = all.first()
        val notes = WakePins(listOf(ref, ref))
        assertEquals(1, notes.live(all).size)
        assertTrue(notes.live(all.drop(1)).isEmpty())
        assertTrue(notes.live(listOf(ref.copy(created = 42L), ref.copy(revision = "b"))).isEmpty())
        assertTrue(runCatching { notes.toggle(ref, true, emptyList()) }.isFailure)
        assertTrue(notes.toggle(all.last(), true, all.drop(1)).refs == listOf(all.last()))
    }
}
