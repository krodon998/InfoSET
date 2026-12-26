package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.CrossLibrary
import me.rerere.rikkahub.data.memory.universe.GalaxySplitGroup
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.projectMemoryStars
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
    private lateinit var service: MemoryGalaxyService
    private lateinit var galaxies: MemoryGalaxyRepository
    private var now = 100L

    @Before
    fun setUp() {
        database =
            Room.inMemoryDatabaseBuilder(
                InstrumentationRegistry.getInstrumentation().targetContext,
                AppDatabase::class.java,
            ).allowMainThreadQueries().build()
        atoms = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao()) { now++ }
        service = MemoryGalaxyService(database, clock = { now++ })
        galaxies =
            MemoryGalaxyRepository(
                database.memoryGalaxyDao(),
                database.memoryAtomDao(),
                service,
            ) { now++ }
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun oneAtomCanBelongToManyGalaxiesAndSurvivesGalaxyLifecycle() = runBlocking<Unit> {
        val atom = atoms.create("memory-a", "A stable memory")
        service.create("memory-a", UniverseActor.User, "People", id = "g-people")
        service.create("memory-a", UniverseActor.User, "Projects", id = "g-projects")
        service.setMemberships(
            library = "memory-a",
            actor = UniverseActor.User,
            atomId = atom.id,
            galaxyIds = setOf("g-people", "g-projects"),
        )

        val merge =
            service.merge(
                library = "memory-a",
                actor = UniverseActor.User,
                sourceIds = listOf("g-people"),
                targetId = "g-projects",
            )
        assertEquals("MERGED", database.memoryGalaxyDao().getGalaxy("g-people")?.status)
        assertNotNull(database.memoryAtomDao().getAtom(atom.id))
        service.undo("memory-a", UniverseActor.User, merge.changeId)
        assertEquals("ACTIVE", database.memoryGalaxyDao().getGalaxy("g-people")?.status)

        val other = atoms.create("memory-a", "second member")
        service.assign("memory-a", UniverseActor.User, listOf(other.id), "g-people")
        val split =
            service.split(
                library = "memory-a",
                actor = UniverseActor.User,
                galaxyId = "g-people",
                groups = listOf(GalaxySplitGroup("New cluster", setOf(other.id), id = "g-new")),
                retireSource = false,
            )
        assertEquals(
            listOf(other.id),
            database.memoryGalaxyDao().getMembershipsForGalaxy("g-new").map { it.atomId },
        )
        service.undo("memory-a", UniverseActor.User, split.changeId)
        assertEquals("ARCHIVED", database.memoryGalaxyDao().getGalaxy("g-new")?.status)

        var rows = galaxies.observe("memory-a").first().associateBy { it.id }
        val projection = projectMemoryStars(atoms.getAtoms("memory-a"), rows.values.toList())
        assertEquals(setOf(atom.id, other.id), projection.members["g-people"]?.map { it.id }?.toSet())
        assertEquals(listOf(atom.id), projection.members["g-projects"]?.map { it.id })
        assertTrue(projection.unassigned.none { it.id == atom.id })

        service.setMemberships(
            library = "memory-a",
            actor = UniverseActor.User,
            atomId = atom.id,
            galaxyIds = setOf("g-projects"),
        )
        rows = galaxies.observe("memory-a").first().associateBy { it.id }
        assertEquals(setOf(other.id), rows.getValue("g-people").atomIds)
        assertEquals(setOf(atom.id), rows.getValue("g-projects").atomIds)

        service.archive("memory-a", UniverseActor.User, "g-projects")
        assertNotNull(database.memoryAtomDao().getAtom(atom.id))
        assertEquals("ARCHIVED", database.memoryGalaxyDao().getGalaxy("g-projects")?.status)
        assertEquals(setOf("g-projects"), galaxies.galaxyIdsForAtom(atom.id))
        assertTrue(galaxies.observe("memory-a").first().none { it.id == "g-projects" })
    }

    @Test
    fun visibleMembershipCountExcludesTombstonesWithoutRemovingMembership() = runBlocking<Unit> {
        val live = atoms.create("memory-a", "Current fact")
        val removed = atoms.create("memory-a", "Removed fact")
        service.create("memory-a", UniverseActor.User, "Example", id = "g-count")
        service.assign("memory-a", UniverseActor.User, listOf(live.id, removed.id), "g-count")
        val dao = database.memoryGalaxyDao()
        assertEquals(2, dao.observeVisibleMembershipCounts("memory-a").first().single().atomCount)
        atoms.upsert(removed.copy(state = me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED))
        assertEquals(1, dao.observeVisibleMembershipCounts("memory-a").first().single().atomCount)
        assertEquals(2, dao.getMembershipsForGalaxy("g-count").size)
    }

    @Test
    fun membershipCannotCrossMemoryLibraries() = runBlocking<Unit> {
        val atom = atoms.create("memory-a", "A-side memory")
        service.create("memory-b", UniverseActor.User, "Foreign", id = "g-foreign")

        val result =
            runCatching {
                service.setMemberships(
                    library = "memory-a",
                    actor = UniverseActor.User,
                    atomId = atom.id,
                    galaxyIds = setOf("g-foreign"),
                )
            }

        assertTrue(result.exceptionOrNull() is CrossLibrary)
        assertTrue(galaxies.galaxyIdsForAtom(atom.id).isEmpty())
    }
}
