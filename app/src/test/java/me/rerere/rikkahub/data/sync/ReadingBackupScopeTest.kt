package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingBackupScopeTest {
    @Test
    fun readingBackupCarriesShelfSeriesProgressAnnotationsAndPreferences() {
        val tables = InfoSetBackupApp.READING.tables
        for (table in listOf(
            "reading_item",
            "reading_series",
            "reading_series_member",
            "reading_group",
            "reading_group_membership",
            "reading_progress",
            "reading_annotation",
            "reading_comment",
            "reading_preference",
        )) {
            assertTrue(table + " missing from reading backup scope", table in tables)
        }
    }
}
