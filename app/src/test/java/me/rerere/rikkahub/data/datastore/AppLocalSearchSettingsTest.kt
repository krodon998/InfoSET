package me.rerere.rikkahub.data.datastore

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLocalSearchSettingsTest {
    @Test
    fun `normalization keeps one bounded navigation state per actor and App`() {
        val normalized = Settings(
            infoOsSettings = InfoOsSettings(
                appLocalSearchStates = listOf(
                    AppLocalSearchState("actor", "infoset.chat", "old", updatedAt = 1),
                    AppLocalSearchState("actor", "infoset.chat", "x".repeat(300), updatedAt = 2),
                    AppLocalSearchState("", "infoset.settings", "discard"),
                )
            )
        ).normalized().infoOsSettings.appLocalSearchStates

        assertEquals(1, normalized.size)
        assertEquals(256, normalized.single().query.length)
        assertEquals(2L, normalized.single().updatedAt)
    }
}
