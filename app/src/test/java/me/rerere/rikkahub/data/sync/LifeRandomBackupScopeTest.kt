package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertTrue
import org.junit.Test

class LifeRandomBackupScopeTest {
    @Test
    fun randomLifeBackupCarriesMembershipFavoritesAndHistory() {
        val tables = InfoSetBackupApp.RANDOM.tables
        assertTrue("life_random_pool" in tables)
        assertTrue("life_random_pool_member" in tables)
        assertTrue("life_random_draw" in tables)
    }
}
