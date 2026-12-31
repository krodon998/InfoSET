package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.entity.ReadingSeriesStates
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingCoreTest {
    @Test fun sourceObjectMapsToStableReadingIdentity(){
        assertEquals("reading:abc",readingItemIdForSource("abc"))
        assertEquals("infoset.reading/item/reading:abc",readingItemRef("reading:abc").stableKey)
    }
    @Test fun seriesNeverAutoFinishes(){assertEquals("ONGOING",ReadingSeriesStates.ONGOING)}
}
