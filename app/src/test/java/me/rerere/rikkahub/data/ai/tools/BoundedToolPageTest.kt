package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BoundedToolPageTest {
    @Test fun seventySevenEntriesRemainReachableWithoutFloodingOneResult() {
        val all = (1..77).map { buildJsonObject { put("id", it) } }
        var offset = 0
        val seen = mutableListOf<Int>()
        while (true) {
            val page = boundedToolPage("items", all, offset, 100)
            val batch = page.getValue("items").jsonArray
            assertTrue(batch.size <= 20)
            assertEquals(77, page.getValue("total").jsonPrimitive.int)
            seen += batch.map { it.jsonObject.getValue("id").jsonPrimitive.int }
            if (!page.getValue("has_more").jsonPrimitive.boolean) break
            offset = page.getValue("next_offset").jsonPrimitive.int
        }
        assertEquals((1..77).toList(), seen)
    }
}
