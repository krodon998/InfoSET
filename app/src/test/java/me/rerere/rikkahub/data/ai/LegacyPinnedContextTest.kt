package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.RecallPreferences
import org.junit.Assert.*
import org.junit.Test

class LegacyPinnedContextTest {
    private val profile = MemoryFile(MemoryFile.PROFILE_PATH, "Prefers plain language.", 1)
    private val prefs = MemoryFile(MemoryFile.PREFERENCES_PATH,
        "Prefer compact headings.\n\n" + "A long retained note about typography. ".repeat(2000), 2)
    private val files = listOf(profile, prefs)

    private fun select(q: String, recall: RecallPreferences = RecallPreferences(), budget: Int = 4000,
                       minimal: Boolean = false, source: List<MemoryFile> = files) =
        selectLegacyChatFiles(source, recall, budget, RecallIntent(q), minimal, ::isMemoryProjection)

    @Test fun disabledRecallDoesNotInjectEitherLegacyFileEvenInLongQuery() {
        val none = RecallPreferences(includeSegments = false, includeAtoms = false,
            includeArchive = false, includeGalaxyLedgers = false, semanticRecall = false)
        assertTrue(select("Discuss a new library architecture in depth.", none).isEmpty())
        assertTrue(select("Discuss typography and layout.", budget = 0).isEmpty())
        assertTrue(select("Discuss typography and layout.", minimal = true).isEmpty())
        assertTrue(select("不要召回记忆，只看当前").isEmpty())
    }

    @Test fun authorizedStablePreferencesDoNotDependOnQueryLengthAndKeepSourceIntact() {
        assertEquals(files, select("嗯"))
        assertEquals(files, select("Discuss typography and layout for the next work session."))
        val excerpt = requireNotNull(prefs.pinnedChatExcerpt(4000, null, "style_preferences"))
        assertTrue(excerpt.content.startsWith("Prefer compact headings."))
        assertTrue(excerpt.trimmedFromTokens!! > 1000)
        assertTrue(ContextComposer.estimateTextTokens(excerpt.content) < 1024)
        assertTrue(prefs.content.length > 40_000)
        assertEquals(profile.content, profile.pinnedChatExcerpt(4000, null, "user_profile")?.content)
        assertNull(prefs.pinnedChatExcerpt(4000, 0, "style_preferences"))
    }
}
