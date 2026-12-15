package me.rerere.rikkahub.data.repository

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class SkyPoolTest {
    private val rows = listOf(RandomPoolCandidate("blue","a"),RandomPoolCandidate("gold","b"),
        RandomPoolCandidate("private","c"))
    @Test fun skyBeforeContent() {
        val enabled = setOf("blue", "gold", "empty")
        for (i in 0..99) {
            assertEquals(skyPool(rows,enabled,null,Random(i)),skyPool(rows + rows.first(),enabled,null,Random(i)))
            assertEquals("gold",skyPool(rows,enabled,"a",Random(i)))
        }
    }
    @Test fun exclusionsAndNoContent() {
        assertEquals("blue",skyPool(rows,setOf("blue"),"a",Random(0)))
        assertTrue(runCatching { skyPool(rows,emptySet(),null,Random(0)) }.isFailure)
        assertTrue(runCatching { skyPool(rows,setOf("empty"),null,Random(0)) }.isFailure)
    }
}
