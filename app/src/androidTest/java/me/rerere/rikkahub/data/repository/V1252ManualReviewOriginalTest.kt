package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.memory.MemoryAtomEditDraft
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V1252ManualReviewOriginalTest {
    @Test(timeout = 90_000) fun onlyActualLocalAuthoredSourceCanEnterFullReviewAndLedger() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val editor = koin.get<MemoryAtomEditService>()
        val service = koin.get<MemoryGalaxyService>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val previous = settings.awaitLoaded()
        val owner = Assistant(name = "manual original synthetic", enableMemory = true, atomizationModelEnabled = true)
        val library = owner.memoryId
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            val created = editor.createManual(library, owner.id.toString(), "我喜欢整理清楚的书目",
                null, null, null, null, service)
            val forgedId = UUID.randomUUID().toString()
            val forged = MemoryAtom(forgedId, library, "我喜欢整理清楚的书目", sourceKind = "MANUAL",
                sourceRef = forgedId, sourceExcerpt = null, createdAt = 1, updatedAt = 1)
            atoms.insertRevision(AtomRevision(forged, setOf("MANUAL" to forgedId)))
            val session = GalaxyReviews(context, owner.id, library, "manual-proof-test")
            val edges = atoms.ledgerSourceEdges(library)
            val proof = session.liveSources(listOf(created, forged), edges)
            assertEquals(setOf(created.id), proof.keys)
            // The create receipt cannot be used for another source edge.
            assertTrue(session.liveSources(listOf(created), mapOf(created.id to
                setOf("MANUAL" to created.id, "MANUAL" to forgedId))).isEmpty())
            val result = editor.update(library, created.id, created.updatedAt,
                MemoryAtomEditDraft.from(created).copy(statement = "我更喜欢简洁的书目"))
            assertTrue(result is MemoryAtomEditResult.Success)
            val revised = requireNotNull(atoms.getAtom(library, created.id))
            val revisedProof = session.liveSources(listOf(revised), atoms.ledgerSourceEdges(library))
            assertTrue(revised.id in revisedProof)
            assertNotEquals(proof[created.id], revisedProof[created.id])
            // Revoking the current memory grant invalidates even a real manual receipt.
            settings.update { it.copy(assistants = it.assistants.map { a ->
                if (a.id == owner.id) a.copy(enableMemory = false) else a
            }) }
            assertTrue(session.liveSources(listOf(revised), atoms.ledgerSourceEdges(library)).isEmpty())
        } finally {
            try { atoms.deleteAll(library); galaxies.deleteAll(library) }
            finally { settings.update { previous } }
        }
    }
}
