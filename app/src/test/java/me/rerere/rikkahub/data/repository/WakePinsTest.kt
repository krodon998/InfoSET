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
    @Test fun expiryWithdrawsOnlyPinAtBoundaryAndRequiresExplicitNewSelection() {
        val ref = all.first()
        val selected = WakePins().toggle(ref, true, all, 100).setExpiry(ref, 200, 100)
        val checkpoint = WakeProjection().advance("c1", selected.refs, selected.grants)
        assertEquals(listOf(ref), selected.live(all, 199))
        val expired = selected.prune(all, 200)
        assertTrue(expired.refs.isEmpty())
        assertTrue(expired.expiresAt.isEmpty())
        assertTrue(expired.grants.isEmpty())
        // The task itself remains in the same list and its caller can explicitly re-pin it.
        val fresh = expired.toggle(ref, true, all, 201)
        assertNotEquals(selected.grants[ref.id], fresh.grants[ref.id])
        assertTrue(checkpoint.advance("c1", fresh.refs, fresh.grants).refs.isEmpty())
        assertEquals(listOf(ref), checkpoint.advance("c2", fresh.refs, fresh.grants).refs)
    }

    @Test fun expiryEditsAreExplicitAndDoNotAffectOtherPinsOrOlderFormat() {
        val a = all[0]; val b = all[1]
        val imported = WakePins(listOf(a, b))
        val edited = imported.setExpiry(a, 200, 100)
        assertEquals(200L, edited.toggle(a, true, all, 101).expiresAt[a.id])
        assertEquals(listOf(b), edited.live(all, 201))
        assertEquals(all.take(2), edited.setExpiry(a, null, 150).live(all, 300))
        assertTrue(runCatching { imported.setExpiry(a, 100, 100) }.isFailure)
        assertTrue(runCatching { imported.setExpiry(all[2], 200, 100) }.isFailure)
        assertEquals(listOf(b), edited.toggle(a, false, all, 110).refs)
        assertTrue(edited.toggle(a, false, all, 110).expiresAt.isEmpty())
    }
}
