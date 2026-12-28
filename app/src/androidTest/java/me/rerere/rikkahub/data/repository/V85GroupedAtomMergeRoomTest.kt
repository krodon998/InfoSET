package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.util.UUID

/**
 * Exercises the real persisted merge/undo path, not a fake grouping repository.
 * Source IDs and statements are synthetic; no personal data or model calls.
 */
@RunWith(AndroidJUnit4::class)
class V85GroupedAtomMergeRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var directory: File
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        directory = Files.createTempDirectory(context.cacheDir.toPath(), "v85-grouped-atom-merge-").toFile()
        open()
    }

    @After
    fun tearDown() {
        database.close()
        directory.deleteRecursively()
    }

    private fun open() {
        database = AppDatabaseFactory.create(context, File(directory, "db").path)
    }

    private fun atoms() = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao())
    private fun mergeService() =
        AtomMergeService(database, atoms(), MemoryGalaxyService(database), File(directory, "atom-merge-snapshots"))

    @Test(timeout = 90_000)
    fun consolidatesCrossDatePreferencesWithoutLosingEvidenceAndRestoresEveryRevision() = runBlocking {
        val library = UUID.randomUUID().toString()
        val otherLibrary = UUID.randomUUID().toString()
        val start = 1_700_000_000_000L
        val day = 86_400_000L
        val galaxyRepo = MemoryGalaxyRepository(database.memoryGalaxyDao(), database.memoryAtomDao(), MemoryGalaxyService(database))
        val galaxies = (1..3).map { galaxyRepo.create(library, "Reading group $it", "fixture") }
        val clauses = listOf(
            "prefers the original text",
            "prefers adjustable font size",
            "likes private annotations",
            "wants separate progress for each reader",
            "likes an uncluttered page",
            "prefers local reading without internet",
            "likes long-press text selection",
            "wants a comfortable background",
            "likes a calm page turn",
            "wants reliable bookmarks",
            "prefers a full-screen reader",
            "likes adjustable line spacing",
            "likes a dark reading mode",
            "wants independent ratings",
            "likes bilingual text options",
            "prefers easy return to the last position",
            "wants adjustable margins",
            "likes readable progress indicators",
            "prefers portable book backups",
        )
        suspend fun fixture(index: Int, statement: String, event: String? = null, memory: String = library,
            relations: List<String> = emptyList()): String {
            val id = UUID.randomUUID().toString()
            val source = AtomicMemoryRepository.chatSourceRef(UUID.randomUUID().toString(), UUID.randomUUID().toString())
            val supplementary = AtomicMemoryRepository.chatSourceRef(UUID.randomUUID().toString(), UUID.randomUUID().toString())
            val time = start + day * index
            val atom = MemoryAtom(
                id = id,
                memoryId = memory,
                statement = statement,
                occurredAt = time,
                event = event,
                sourceKind = "CHAT",
                sourceRef = source,
                sourceExcerpt = "Distinct source evidence $index",
                tags = listOf("reading", "fixture-$index"),
                people = listOf("synthetic-reader-${index % 3}"),
                relations = relations,
                pinned = index == clauses.lastIndex,
                createdAt = time,
                updatedAt = time,
            )
            atoms().insertRevision(AtomRevision(atom, setOf("CHAT" to source, "CHAT" to supplementary)))
            return id
        }

        val independentEvents = listOf(
            fixture(40, "Finished a reading session on a rainy evening", event = "reading session"),
            fixture(41, "Borrowed a reading club novel", event = "library visit"),
            fixture(42, "Attended a reading presentation", event = "presentation"),
        )
        val foreignEvent = fixture(43, "Started a reading diary", event = "new diary", memory = otherLibrary)
        val inputs = clauses.mapIndexed { index, clause ->
            fixture(index, "Reader $clause", relations = if (index > 0) listOf(independentEvents.first()) else emptyList())
        }
        val anchor = inputs.first()
        val donors = inputs.drop(1)
        for ((index, id) in inputs.withIndex()) {
            assertTrue(galaxyRepo.addAtomToGalaxy(id, galaxies[index % galaxies.size].id, "fixture"))
        }
        assertTrue(galaxyRepo.addAtomToGalaxy(donors.last(), galaxies.first().id, "fixture"))
        assertTrue(galaxyRepo.addAtomToGalaxy(independentEvents.first(), galaxies.first().id, "fixture"))
        val inbound = fixture(44, "A separate reading-plan record", relations = listOf(donors.first(), independentEvents.last(), donors.last(), anchor))
        val allIds = inputs + inbound + independentEvents
        val before = allIds.associateWith { atoms().revision(library, it) }
        val beforeMemberships = allIds.associateWith {
            database.memoryGalaxyDao().getMembershipsForAtom(it).toSet()
        }
        val foreignBefore = atoms().revision(otherLibrary, foreignEvent)
        val mergedEvidence = inputs.flatMap { before.getValue(it).sources }.toSet()
        val expectedGalaxies = inputs.flatMap { beforeMemberships.getValue(it) }.map { it.galaxyId }.toSet()
        assertTrue(inputs.size > 16)
        assertEquals(clauses.size * 2, mergedEvidence.size)
        assertEquals(galaxies.map { it.id }.toSet(), expectedGalaxies)
        assertEquals(clauses.size, inputs.map { before.getValue(it).atom.occurredAt }.toSet().size)

        val synthesis = clauses.joinToString(prefix = "Reading preferences: ", separator = "; ")
        val operation = mergeService().merge(library, anchor, donors, synthesis)

        // Reopen the Room database and snapshot store before verifying persistence and undo.
        database.close()
        open()
        val consolidated = atoms().revision(library, anchor)
        assertEquals(synthesis, consolidated.atom.statement)
        assertEquals(MemoryAtomState.ACTIVE, consolidated.atom.state)
        assertEquals(mergedEvidence, consolidated.sources)
        assertEquals(before.getValue(anchor).atom.sourceRef, consolidated.atom.sourceRef)
        assertEquals(before.getValue(anchor).atom.occurredAt, consolidated.atom.occurredAt)
        assertEquals(before.getValue(anchor).scope, consolidated.scope)
        assertEquals(inputs.flatMap { before.getValue(it).atom.tags }.toSet(), consolidated.atom.tags.toSet())
        assertEquals(inputs.flatMap { before.getValue(it).atom.people }.toSet(), consolidated.atom.people.toSet())
        assertTrue(consolidated.atom.pinned)
        assertEquals(listOf(independentEvents.first()), consolidated.atom.relations)
        assertEquals(inputs.map { before.getValue(it).atom.sourceExcerpt }.toSet(),
            consolidated.atom.sourceExcerpt!!.lines().toSet())
        val consolidatedMemberships = database.memoryGalaxyDao().getMembershipsForAtom(anchor)
        assertEquals(expectedGalaxies, consolidatedMemberships.map { it.galaxyId }.toSet())
        assertEquals(1, consolidatedMemberships.count { it.role == "ANCHOR" })
        assertTrue(consolidatedMemberships.containsAll(beforeMemberships.getValue(anchor)))

        for (id in donors) {
            val removed = atoms().revision(library, id)
            assertEquals(MemoryAtomState.TOMBSTONED, removed.atom.state)
            assertTrue(removed.sources.isEmpty())
            assertTrue(database.memoryGalaxyDao().getMembershipsForAtom(id).isEmpty())
        }
        assertEquals(listOf(anchor, independentEvents.last()), atoms().revision(library, inbound).atom.relations)
        assertEquals((listOf(anchor, inbound) + independentEvents).toSet(),
            atoms().getAtoms(library).filterNot { it.state == MemoryAtomState.TOMBSTONED }.map { it.id }.toSet())
        for (event in independentEvents) {
            assertEquals(before.getValue(event), atoms().revision(library, event))
            assertEquals(beforeMemberships.getValue(event), database.memoryGalaxyDao().getMembershipsForAtom(event).toSet())
        }
        assertEquals(foreignBefore, atoms().revision(otherLibrary, foreignEvent))

        val restored = mergeService().undo(library, operation, "memory_atom_merge") { kind, ref ->
            assertTrue((kind to ref) in mergedEvidence)
        }
        assertEquals(restored, mergeService().undo(library, operation, "memory_atom_merge"))
        database.close()
        open()
        for (id in allIds) {
            val original = before.getValue(id)
            val actual = atoms().revision(library, id)
            // Undo advances optimistic-lock revisions; all semantic fields, evidence, scope and exact membership rows restore.
            assertEquals(original, actual.copy(atom = actual.atom.copy(updatedAt = original.atom.updatedAt)))
            assertEquals(beforeMemberships.getValue(id), database.memoryGalaxyDao().getMembershipsForAtom(id).toSet())
            if (id in inputs || id == inbound) assertTrue(actual.atom.updatedAt > original.atom.updatedAt)
            else assertEquals(original.atom.updatedAt, actual.atom.updatedAt)
        }
        assertEquals(allIds.toSet(), atoms().getAtoms(library).filterNot { it.state == MemoryAtomState.TOMBSTONED }.map { it.id }.toSet())
        assertEquals(foreignBefore, atoms().revision(otherLibrary, foreignEvent))
    }
}
