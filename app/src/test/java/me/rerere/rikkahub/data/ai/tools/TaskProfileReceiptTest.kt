package me.rerere.rikkahub.data.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskProfileReceiptTest {
    @Test fun receiptRoundTripsAndRejectsMalformedValues() {
        val encoded = taskProfileReceipt(1234L, 7)
        assertEquals(TaskProfileReceipt(1234L, 7), parseTaskProfileReceipt(encoded))
        assertTrue(runCatching { parseTaskProfileReceipt("1234") }.isFailure)
        assertTrue(runCatching { parseTaskProfileReceipt("-1:2") }.isFailure)
        assertTrue(runCatching { parseTaskProfileReceipt("1:0") }.isFailure)
    }
}
