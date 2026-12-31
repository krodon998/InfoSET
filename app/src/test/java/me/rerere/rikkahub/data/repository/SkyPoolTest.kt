package me.rerere.rikkahub.data.repository

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class SkyPoolTest {
    private val rows = listOf(RandomPoolCandidate("blue","a"),RandomPoolCandidate("gold","b"),
        RandomPoolCandidate("private","c"))
    @Test fun independentIdsEvenAtSameVirtualMicrosecond() {
        val ids = (1..4096).map { skyReceipt("fixture-$it", 1234567L, 0) }
        assertEquals(4096, ids.toSet().size)
        assertTrue(ids.all { skyMicros(it) == 1234567L && it.endsWith(":card:0") })
        assertNull(skyMicros("old:card:21"))
        assertNull(skyMicros("bad:sky:-1"))
        assertEquals("00:00:00.000001", skyStamp(1L))
        assertEquals("23:59:59.999999", skyStamp(SKY_DAY_MICROS - 1))
        assertEquals("12:00:00.001000", skyStamp(SKY_DAY_MICROS / 2 + 1000))
        assertTrue(runCatching { skyReceipt("bad", SKY_DAY_MICROS, null) }.isFailure)
    }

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
