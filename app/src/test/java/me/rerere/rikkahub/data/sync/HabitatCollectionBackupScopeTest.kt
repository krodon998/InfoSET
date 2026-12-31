package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertTrue
import org.junit.Test

class HabitatCollectionBackupScopeTest {
    @Test
    fun habitatBackupCarriesItemIdentityPlacementAndStableSourceLinks() {
        val tables = InfoSetBackupApp.HABITAT.tables
        for (table in listOf("habitat_room_layout", "habitat_room_object", "habitat_room_placement", "habitat_room_object_link")) {
            assertTrue(table + " missing from Habitat backup scope", table in tables)
        }
    }
}
