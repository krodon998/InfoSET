package me.rerere.rikkahub.data.model

import org.junit.Assert.*
import org.junit.Test

class PromptBookTest {
    @Test fun snapshotIsImmutableAndScoped() {
        val old = PromptBook()
        val owner = old.edit("OCR", "preserve\n  spaces").save("work")
        val other = old.edit("TITLE", "only title")
        val next = owner.edit("COMPRESSION", "archive")
        assertEquals(mapOf("TITLE" to "only title"), other.values)
        assertEquals(owner.values, next.restore().values)
        assertEquals(owner.values, next.applyPreset("work").values)
        assertEquals(next.values, next.applyPreset("work").restore().values)
        assertTrue(owner.edit("OCR", null).values.isEmpty())
        assertTrue(next.forget("work").presets.isEmpty())
        assertTrue(old.values.isEmpty())
    }
    @Test fun noAccidentalReplaceOrBlankInstructions() {
        val actor = PromptBook().save("day")
        assertTrue(runCatching { actor.save("day") }.isFailure)
        assertTrue(runCatching { actor.edit("OCR", " ") }.isFailure)
        val changed = (1..20).fold(actor) { book, i -> book.edit("OCR", "$i") }
        assertEquals(6, changed.history.size)
        assertEquals("19", changed.restore().values["OCR"])
    }
}
