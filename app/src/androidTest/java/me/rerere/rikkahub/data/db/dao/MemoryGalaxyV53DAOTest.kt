package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.db.entity.MemoryUniverseEventEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryGalaxyV53DAOTest {
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun d5_seedKeyUniquePerLibraryAndNullKeysRemainUnlimited() = runBlocking {
        val dao = db.memoryGalaxyDao()
        suspend fun add(id: String, memory: String, seed: String?) {
            dao.insertGalaxy(
                MemoryGalaxyEntity(
                    id = id,
                    memoryId = memory,
                    name = id,
                    createdByActorId = "test",
                    createdAt = 1,
                    updatedAt = 1,
                    seedKey = seed,
                )
            )
        }
        add("null-a", "m", null)
        add("null-b", "m", null)
        add("seed-a", "m", "about_yin")
        assertTrue(runCatching { add("seed-b", "m", "about_yin") }.isFailure)
        assertEquals(
            -1L,
            dao.insertGalaxyIfAbsent(
                MemoryGalaxyEntity(
                    id = "seed-race",
                    memoryId = "m",
                    name = "seed-race",
                    createdByActorId = "test",
                    createdAt = 2,
                    updatedAt = 2,
                    seedKey = "about_yin",
                )
            ),
        )
        add("seed-other-library", "other", "about_yin")
        assertEquals(3, dao.getGalaxies("m").size)
    }

    @Test
    fun d5_universeDaoProvidesFoundationalCrud() = runBlocking {
        val dao = db.memoryUniverseDao()
        dao.upsertAlias(MemoryGalaxyAliasEntity("m", "g", "Old Name", "oldname", "FORMER_NAME", 1))
        assertEquals("Old Name", dao.aliasesByKey("m", "oldname").single().alias)

        dao.insertLineage(MemoryGalaxyLineageEntity("m", "parent", "child", "SPLIT", "change", 2))
        assertEquals("child", dao.lineageByParent("parent").single().childId)

        dao.insertChange(
            MemoryGalaxyChangeEntity(
                id = "change",
                memoryId = "m",
                kind = "MIGRATION",
                actorKind = "MIGRATION",
                actorId = "infoset:migration",
                beforeJson = "{}",
                afterJson = "{}",
                galaxyIdsJson = "[]",
                affectedAtomCount = 0,
                createdAt = 3,
            )
        )
        assertEquals("MIGRATION", dao.change("change")?.kind)
        assertEquals(1, dao.markChangeUndone("change", "undo"))

        dao.upsertProposal(
            MemoryGalaxyProposalEntity(
                id = "proposal",
                memoryId = "m",
                kind = "BIRTH",
                status = "PENDING",
                fingerprint = "fp",
                payloadJson = "{}",
                basisJson = "{}",
                score = 0.8,
                runsObserved = 1,
                firstSeenAt = 4,
                lastSeenAt = 4,
                createdAt = 4,
                updatedAt = 4,
            )
        )
        assertEquals(1, dao.proposalsByStatus("m", "PENDING").size)

        assertTrue(
            dao.insertEvent(
                MemoryUniverseEventEntity(
                    id = "event",
                    memoryId = "m",
                    kind = "COMET",
                    subjectKind = "ATOM",
                    subjectId = "a",
                    relatedIdsJson = "[]",
                    occurredAt = 5,
                    sourceKind = "TRACE",
                    sourceId = "t",
                    intensity = 1.0,
                    payloadJson = "{}",
                    createdAt = 5,
                )
            ) != -1L
        )
        assertEquals(1, dao.events("m", 10, 10, 0).size)
        assertEquals(1, dao.markEventSeen("event", 6))
        assertEquals(1, dao.clearEvents("m"))
    }
}
