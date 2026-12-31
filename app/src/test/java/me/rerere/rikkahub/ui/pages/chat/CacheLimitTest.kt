package me.rerere.rikkahub.ui.pages.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CacheLimitTest {
    @Test fun exactMicrodollarsOnly() {
        assertEquals(1L, cacheLimitMicros("0.000001"))
        assertEquals(25_000L, cacheLimitMicros(".025"))
        assertEquals(1_000_000L, cacheLimitMicros("1.000000"))
    }

    @Test fun invalidBudgetsCannotArmOrBeRounded() {
        for (input in listOf("", ".", "0", "-0.01", "1.000001", "0.0000001", "1e-4", "0.1.2", "0.0000010001")) {
            assertNull(input, cacheLimitMicros(input))
        }
    }
}
