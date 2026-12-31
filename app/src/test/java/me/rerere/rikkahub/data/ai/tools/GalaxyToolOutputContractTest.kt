package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxyToolOutputContractTest {
    @Test
    fun t7_acceptsOrganizationFactsWithoutVisualCoordinates() {
        val value =
            buildJsonObject {
                put("status", "ok")
                put("galaxy_id", "g")
                put("revision", 3)
                put(
                    "nodes",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("id", "a")
                                put("galaxyStatus", "ACTIVE")
                                put("anchor", true)
                            }
                        )
                    },
                )
            }
        requireNoGalaxyVisualCoordinates(value)
        assertTrue(galaxyToolText(value).text.contains("\"galaxyStatus\":\"ACTIVE\""))
    }

    @Test
    fun t7_rejectsNestedVisualCoordinateKeys() {
        val value =
            buildJsonObject {
                put(
                    "node",
                    buildJsonObject {
                        put("id", "a")
                        put("position", "0,0")
                    },
                )
            }
        assertTrue(runCatching { requireNoGalaxyVisualCoordinates(value) }.isFailure)
    }
}
