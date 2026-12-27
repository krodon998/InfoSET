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
    @Test fun scopedSelectionAndNewEditsDoNotTouchOtherTasksOrPresets() {
        val keys = setOf("TITLE", "OCR")
        val original = PromptBook().edit("TITLE", "saved title").edit("COMPRESSION", "saved summary")
            .save("A").edit("COMPRESSION", "live summary").edit("TITLE", "live title").save("B")
        val applied = original.applyPreset("A", keys)
        assertTrue(applied.isApplied("A", keys))
        assertEquals("saved title", applied.values["TITLE"])
        assertEquals("live summary", applied.values["COMPRESSION"])
        val updated = applied.edit("OCR", "new OCR").edit("TITLE", "edited title")
        assertEquals("edited title", updated.presets.getValue("A")["TITLE"])
        assertEquals("new OCR", updated.presets.getValue("A")["OCR"])
        assertEquals("saved summary", updated.presets.getValue("A")["COMPRESSION"])
        assertEquals(original.presets["B"], updated.presets["B"])
        val unrelated = updated.edit("COMPRESSION", "changed independently")
        assertEquals(updated.presets, unrelated.presets)
        val reset = unrelated.restore(keys)
        assertEquals("changed independently", reset.values["COMPRESSION"])
    }
    @Test fun identicalSnapshotStillRequiresAnExplicitSelectionToEdit() {
        val saved = PromptBook().edit("TITLE", "same").save("A")
        assertFalse(saved.isApplied("A"))
        assertEquals("same", saved.edit("TITLE", "draft").presets.getValue("A")["TITLE"])
        val applied = saved.applyPreset("A")
        assertTrue(applied.isApplied("A"))
        assertEquals("edited", applied.edit("TITLE", "edited").presets.getValue("A")["TITLE"])
    }
    @Test fun standaloneEditorDoesNotRewriteOrApplyLegacyPresets() {
        val selected = PromptBook().edit("TITLE", "old title").edit("COMPRESSION", "old summary")
            .save("old").applyPreset("old", setOf("TITLE"))
        val edited = selected.editStandalone("TITLE", "new title")
        assertEquals("new title", edited.values["TITLE"])
        assertEquals("old summary", edited.values["COMPRESSION"])
        assertEquals(selected.presets, edited.presets)
        assertNull(edited.activePreset)
        assertFalse(edited.activePresetEditing)
        assertEquals(selected.values, edited.history.first())
        assertEquals(edited.presets, edited.editStandalone("TITLE", null).presets)
    }
    @Test fun oldSnapshotHasNoClaimedActivePreset() {
        val book = PromptBook(values = mapOf("TITLE" to "x"), presets = mapOf("old" to mapOf("TITLE" to "x")))
        assertNull(book.activePreset)
        assertEquals("old", book.applyPreset("old").activePreset)
    }
}
