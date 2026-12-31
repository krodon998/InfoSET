package me.rerere.rikkahub.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TombstonePurgeRoomTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: AtomicMemoryRepository
    private val library = "test:purge"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        repo = AtomicMemoryRepository(db.memoryAtomDao(), db.objectReferenceDao()) { 0L }
    }

    @After
    fun tearDown() = db.close()

    private fun tombstone(id: String, relationsJson: String? = null) = MemoryAtomEntity(
        id = id,
        memoryId = library,
        statement = "[removed]",
        state = MemoryAtomState.TOMBSTONED.name,
        relationsJson = relationsJson,
        createdAt = 1,
        updatedAt = 1,
    )

    @Test
    fun unreferencedTombstoneIsPurged() = runBlocking {
        db.memoryAtomDao().upsertAtom(tombstone("t1"))
        assertEquals(1, repo.purgeUnreferencedTombstones(library))
        assertNull(db.memoryAtomDao().getAtom("t1"))
    }

    @Test
    fun objectReferencedTombstoneIsKept() = runBlocking {
        db.memoryAtomDao().upsertAtom(tombstone("t1"))
        db.objectReferenceDao().insertEdge(
            ObjectReferenceEdgeEntity(
                id = "edge-1",
                ownerActorId = library,
                ownerAppId = "infoset.other",
                ownerObjectType = "note",
                ownerObjectId = "note-1",
                slotKey = "ref",
                sourceAppId = "infoset.memory",
                sourceObjectType = "memory_atom",
                sourceObjectId = "t1",
                createdByActorId = library,
                createdAt = 1,
            )
        )
        assertEquals(0, repo.purgeUnreferencedTombstones(library))
        assertNotNull(db.memoryAtomDao().getAtom("t1"))
    }

    @Test
    fun relationReferencedTombstoneIsKept() = runBlocking {
        // Another live atom's relations_json names the tombstone id.
        db.memoryAtomDao().upsertAtom(tombstone("t1"))
        db.memoryAtomDao().upsertAtom(
            MemoryAtomEntity(
                id = "live",
                memoryId = library,
                statement = "live fact",
                state = MemoryAtomState.ACTIVE.name,
                relationsJson = """["t1"]""",
                createdAt = 1,
                updatedAt = 1,
            )
        )
        assertEquals(0, repo.purgeUnreferencedTombstones(library))
        assertNotNull(db.memoryAtomDao().getAtom("t1"))
        assertNotNull(db.memoryAtomDao().getAtom("live"))
    }

    @Test
    fun onlyPurgeableTombstonesAreDeleted() = runBlocking {
        db.memoryAtomDao().upsertAtom(tombstone("free"))
        db.memoryAtomDao().upsertAtom(tombstone("kept-by-edge"))
        db.objectReferenceDao().insertEdge(
            ObjectReferenceEdgeEntity(
                id = "edge-kept",
                ownerActorId = library,
                ownerAppId = "infoset.other",
                ownerObjectType = "note",
                ownerObjectId = "note-2",
                slotKey = "ref",
                sourceAppId = "infoset.memory",
                sourceObjectType = "memory_atom",
                sourceObjectId = "kept-by-edge",
                createdByActorId = library,
                createdAt = 1,
            )
        )
        assertEquals(1, repo.purgeUnreferencedTombstones(library))
        assertNull(db.memoryAtomDao().getAtom("free"))
        assertNotNull(db.memoryAtomDao().getAtom("kept-by-edge"))
    }

    @Test
    fun noTombstonesReturnsZero() = runBlocking {
        db.memoryAtomDao().upsertAtom(
            MemoryAtomEntity(
                id = "active",
                memoryId = library,
                statement = "still here",
                state = MemoryAtomState.ACTIVE.name,
                createdAt = 1,
                updatedAt = 1,
            )
        )
        assertEquals(0, repo.purgeUnreferencedTombstones(library))
        assertNotNull(db.memoryAtomDao().getAtom("active"))
    }
}
