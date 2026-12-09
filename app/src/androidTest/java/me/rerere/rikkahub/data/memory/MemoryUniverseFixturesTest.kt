package me.rerere.rikkahub.data.memory

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseFixturesTest {
    @Test
    fun repeatedGenerationIsDeterministicAndScopedToBenchLibrary() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            MemoryUniverseFixtures.install(db, 100)
            val first = snapshot(db, 100)
            MemoryUniverseFixtures.install(db, 100)
            val second = snapshot(db, 100)
            assertEquals(first, second)
            assertEquals(100, first.atoms.size)
            assertEquals(6, first.galaxies.size)
            assertTrue(first.atoms.all { it.memoryId == "bench:100" })
        } finally {
            db.close()
        }
    }


    @Test
    fun p8OverviewEvidenceHasTwelveActiveOneReviewAndThreeHundredDrifting() = runBlocking {
        val db =
            Room.inMemoryDatabaseBuilder(
                InstrumentationRegistry.getInstrumentation().targetContext,
                AppDatabase::class.java,
            ).allowMainThreadQueries().build()
        try {
            val installed = MemoryUniverseFixtures.installP8OverviewEvidence(db)
            val galaxies = db.memoryGalaxyDao().getGalaxies(installed.memoryId)
            val memberships = db.memoryGalaxyDao().observeMemberships(installed.memoryId).first()
            val atoms = db.memoryAtomDao().getAtoms(installed.memoryId)
            val activeIds = galaxies.filter { it.status == "ACTIVE" }.mapTo(hashSetOf()) { it.id }
            val activeMemberIds =
                memberships
                    .asSequence()
                    .filter { it.galaxyId in activeIds }
                    .mapTo(hashSetOf()) { it.atomId }
            val drifting = atoms.count { it.id !in activeMemberIds }

            assertEquals(420, atoms.size)
            assertEquals(12, galaxies.count { it.status == "ACTIVE" })
            assertEquals(1, galaxies.count { it.status == "REVIEW" })
            assertEquals(300, drifting)
        } finally {
            db.close()
        }
    }

    private suspend fun snapshot(db: AppDatabase, count: Int): FixtureSnapshot {
        val memoryId = "bench:" + count
        val atomDao = db.memoryAtomDao()
        val galaxyDao = db.memoryGalaxyDao()
        return FixtureSnapshot(
            atoms = atomDao.getAtoms(memoryId),
            galaxies = galaxyDao.observeGalaxies(memoryId).first(),
            memberships = galaxyDao.observeMemberships(memoryId).first(),
            traces = atomDao.observeRecentTraces(memoryId, 20).first(),
            candidates = (0 until 8).associateWith { index ->
                atomDao.getCandidates(memoryId + ":trace:" + index)
            },
        )
    }

    private data class FixtureSnapshot(
        val atoms: List<me.rerere.rikkahub.data.db.entity.MemoryAtomEntity>,
        val galaxies: List<me.rerere.rikkahub.data.db.dao.MemoryGalaxyRow>,
        val memberships: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity>,
        val traces: List<me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity>,
        val candidates: Map<Int, List<me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity>>,
    )
}
