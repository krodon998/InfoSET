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

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        atoms = AtomicMemoryRepository(database.memoryAtomDao())
        galaxies = MemoryGalaxyRepository(database.memoryGalaxyDao())
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun atomCanBelongToMultipleGalaxiesAndDeletingGalaxyKeepsAtom() = runBlocking {
        val atom = atoms.create("memory-a", "同一颗原子")
        val first = galaxies.createGalaxy(
            memoryId = "memory-a",
            name = "我们",
            actorId = "user:self",
            id = "galaxy-a",
            now = 100,
        )
        val second = galaxies.createGalaxy(
            memoryId = "memory-a",
            name = "创作",
            actorId = "assistant",
            id = "galaxy-b",
            now = 110,
        )

        galaxies.addAtom("memory-a", first.id, atom.id, "user:self", now = 120)
        galaxies.addAtom("memory-a", second.id, atom.id, "assistant", now = 130)

        val snapshot = galaxies.snapshot("memory-a")
        assertEquals(setOf(first.id, second.id), snapshot.galaxyIdsByAtom[atom.id])
        assertEquals(2, snapshot.memberships.count { it.atomId == atom.id })

        galaxies.deleteGalaxy("memory-a", first.id, "user:self")

        val afterDelete = galaxies.snapshot("memory-a")
        assertEquals(setOf(second.id), afterDelete.galaxyIdsByAtom[atom.id])
        assertNotNull(atoms.getAtoms("memory-a").singleOrNull { it.id == atom.id })
    }

    @Test
    fun membershipRejectsAtomFromAnotherMemoryLibrary() = runBlocking {
        val other = atoms.create("memory-b", "另一记忆库")
        val galaxy = galaxies.createGalaxy(
            memoryId = "memory-a",
            name = "本库",
            actorId = "user:self",
            id = "galaxy-a",
            now = 100,
        )

        assertTrue(
            runCatching {
                galaxies.addAtom("memory-a", galaxy.id, other.id, "user:self", now = 120)
            }.isFailure
        )
        assertTrue(galaxies.snapshot("memory-a").memberships.isEmpty())
    }
}
