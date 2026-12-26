package me.rerere.rikkahub.data.model
import org.junit.Assert.*
import org.junit.Test

class PromptBookActivePresetTest {
    @Test fun selectionHasIdentityAndEditsOnlySelectedPreset() {
        val a = PromptBook().edit("TITLE", "first").save("A").save("B")
        assertEquals("B", a.activePreset)
        val b = a.applyPreset("A").edit("TITLE", "changed")
        assertEquals("A", b.activePreset)
        assertEquals(mapOf("TITLE" to "changed"), b.presets["A"])
        assertEquals(mapOf("TITLE" to "first"), b.presets["B"])
        val c = b.rename("A", "C")
        assertEquals("C", c.activePreset)
        assertEquals(c.values, c.presets["C"])
        val d = c.forget("C")
        assertNull(d.activePreset)
        assertEquals(c.values, d.values)
        assertEquals(a.presets["B"], d.presets["B"])
    }
    @Test fun oldSnapshotHasNoClaimedActivePreset() {
        val book = PromptBook(values = mapOf("TITLE" to "x"), presets = mapOf("old" to mapOf("TITLE" to "x")))
        assertNull(book.activePreset)
        assertEquals("old", book.applyPreset("old").activePreset)
    }
}
