package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryGalaxyDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var atoms: AtomicMemoryRepository
    private lateinit var galaxies: MemoryGalaxyRepository
    private var now = 100L

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        atoms = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao()) { now++ }
        galaxies = MemoryGalaxyRepository(database.memoryGalaxyDao(), database.memoryAtomDao()) { now++ }
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun oneAtomCanBelongToManyGalaxiesAndSurvivesGalaxyDelete() = runBlocking {
        val atom = atoms.create("memory-a", "A stable memory")
        val first = galaxies.create("memory-a", "People", "user:self", id = "g-people")
        val second = galaxies.create("memory-a", "Projects", "user:self", id = "g-projects")

        galaxies.setAtomMemberships(
            atomId = atom.id,
            galaxyIds = setOf(first.id, second.id),
            actorId = "user:self",
        )

        var rows = galaxies.observe("memory-a").first().associateBy { it.id }
        assertEquals(setOf(atom.id), rows.getValue(first.id).atomIds)
        assertEquals(setOf(atom.id), rows.getValue(second.id).atomIds)

        galaxies.setAtomMemberships(
            atomId = atom.id,
            galaxyIds = setOf(second.id),
            actorId = "user:self",
        )

        rows = galaxies.observe("memory-a").first().associateBy { it.id }
        assertTrue(rows.getValue(first.id).atomIds.isEmpty())
        assertEquals(setOf(atom.id), rows.getValue(second.id).atomIds)

        assertTrue(galaxies.delete(second.id))
        assertNotNull(database.memoryAtomDao().getAtom(atom.id))
        assertTrue(galaxies.galaxyIdsForAtom(atom.id).isEmpty())
    }

    @Test
    fun membershipCannotCrossMemoryLibraries() = runBlocking {
        val atom = atoms.create("memory-a", "A-side memory")
        val foreign = galaxies.create("memory-b", "Foreign", "actor-b", id = "g-foreign")

        val result = runCatching {
            galaxies.setAtomMemberships(
                atomId = atom.id,
                galaxyIds = setOf(foreign.id),
                actorId = "user:self",
            )
        }

        assertTrue(result.isFailure)
        assertTrue(galaxies.galaxyIdsForAtom(atom.id).isEmpty())
    }
}
