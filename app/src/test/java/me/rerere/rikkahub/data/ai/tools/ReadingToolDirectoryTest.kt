package me.rerere.rikkahub.data.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingToolDirectoryTest {
    @Test
    fun readingHandIsDiscoverableAsReadingCapability() {
        assertEquals("reading", toolDirectoryCategory("infoset_reading"))
    }
}
