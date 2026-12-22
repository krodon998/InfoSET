package me.rerere.rikkahub.ui.pages.mailbox

import me.rerere.rikkahub.ui.pages.software.visual.EnvelopeUi
import org.junit.Assert.*
import org.junit.Test

class FavoriteLettersTest {
    @Test fun importedReceiptDatesAreNeverTrustedAsAuthoredDates() {
        listOf("delayed_box", "import", "monthly_life_letters", "historical_letter").forEach {
            assertFalse(hasLetterDate(it))
        }
        assertTrue(hasLetterDate("mailbox_draft"))
    }

    private fun card(id: String, sent: Boolean = false) =
        EnvelopeUi(id, "同题信", null, 1, favorite = true, sent = sent)

    @Test fun mixesOnlyVisibleOriginalsInReverseFavoriteOrder() {
        val dates = mapOf("opened" to 1L, "sent" to 2L, "otherRecipient" to 3L, "sealed" to 4L, "draft" to 5L)
        val a = card("opened")
        val b = card("sent", true)
        val result = favoriteLetters(dates, emptySet(), listOf(a, card("notSaved"), a), listOf(b))
        assertEquals(listOf(b, a), result)
        assertTrue(result.first().sent)
        assertFalse(result.last().sent)
    }

    @Test fun sameTitleIsNotIdentityAndRestoringPreservesOrder() {
        val dates = mapOf("b" to 2L, "a" to 2L)
        val letters = listOf(card("b"), card("a"))
        val hidden = favoriteLetters(dates, setOf("a"), letters, emptyList())
        assertEquals(listOf("b"), hidden.map { it.id })
        val restored = favoriteLetters(dates, emptySet(), letters, emptyList())
        assertEquals(listOf("a", "b"), restored.map { it.id })
        assertEquals(listOf(card("a")), favoriteLetters(dates - "b", emptySet(), letters, emptyList()))
    }

    @Test fun removingLastBookmarkDoesNotRemoveTheLetter() {
        val original = listOf(card("a"))
        assertTrue(favoriteLetters(emptyMap(), emptySet(), original, emptyList()).isEmpty())
        assertEquals("a", original.single().id)
        assertTrue(favoriteLetters(mapOf("a" to 1L), emptySet(), emptyList(), emptyList()).isEmpty())
    }
}
