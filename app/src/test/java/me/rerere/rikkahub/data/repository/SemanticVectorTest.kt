package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class SemanticVectorTest {
    @Test fun precisionAndInvalidation() {
        val values = List(1536) { (it - 710) * 0.00037f }
        val row = SemanticVector.encode("v1", values)
        assertEquals(values, row.decode("v1")!!.asList())
        assertNull(row.decode("v2"))
        assertNull(row.copy(bytes = "bad#").decode("v1"))
        assertNull(row.copy(bytes = "AAAA").decode("v1"))
    }
    @Test fun noMalformedVectors() {
        for (bad in listOf(emptyList(), listOf(Float.NaN), listOf(Float.POSITIVE_INFINITY))) {
            assertTrue(runCatching { SemanticVector.encode("v1", bad) }.isFailure)
        }
    }
}
