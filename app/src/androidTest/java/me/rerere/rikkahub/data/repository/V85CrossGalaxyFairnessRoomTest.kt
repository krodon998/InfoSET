package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.assistant.detail.canProceedWithoutCrossCandidates
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V85CrossGalaxyFairnessRoomTest {
    @Test(timeout = 90_000)
    fun blockedRelationshipPairsNeverStarveTailAndRetentionAdvancesToNextGroups() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val archive = koin.get<ConversationRepository>()
        val service = koin.get<CrossGalaxyDecisionApplyService>()
        val prior = settings.awaitLoaded()
        val owner = Assistant(name = "V85 fairness synthetic", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val messages = List(19) { UIMessage.user("我喜欢第${it+1}种观星图样") }
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(messages)
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            archive.insertConversation(window)
            val homes = listOf(galaxies.create(library, "星图甲", "synthetic"), galaxies.create(library, "星图乙", "synthetic"))
            val ids = List(19) { n -> listOf("cross-fair-$n-a-${UUID.randomUUID()}", "cross-fair-$n-b-${UUID.randomUUID()}") }
            val homeMembers = homes.associate { it.id to mutableListOf<String>() }
            // Nine high-score linked hints used to saturate all bridge slots.
            for (n in ids.indices) {
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), messages[n].id.toString())
                for ((side, id) in ids[n].withIndex().reversed()) {
                    val row = MemoryAtom(id, library, messages[n].toText(), tags = listOf("偏好"),
                        sourceKind = "CHAT", sourceRef = ref, sourceExcerpt = messages[n].toText(),
                        relations = if (n < 9 && side == 0) listOf(ids[n][1]) else emptyList(),
                        createdAt = 1, updatedAt = 1)
                    atoms.insertRevision(AtomRevision(row, setOf("CHAT" to ref)))
                    assertTrue(assignReviewFixture(koin.get(), galaxies, library, owner.id.toString(), id, homes[side].id, "synthetic"))
                    homeMembers.getValue(homes[side].id).add(id)
                }
            }
            val catalog = galaxies.observeAll(library).first().associateBy { it.id }
            for (home in homes) {
                val row = catalog.getValue(home.id)
                val session = GalaxyReviews(context, owner.id, library, row.id)
                val members = homeMembers.getValue(row.id)
                val revisions = members.associateWith { atoms.revision(library, it) }
                val proofs = session.liveSources(revisions.values.map { it.atom }, revisions.mapValues { it.value.sources })
                assertEquals(members.toSet(), proofs.keys)
                session.save(ReviewProgress(UUID.randomUUID().toString(), row.id, row.revision, members,
                    0, members.size, completed = 1, fullReview = true, pageEnds = listOf(members.size),
                    processedCursor = members.size, verified = members.toSet(),
                    versions = revisions.mapValues { it.value.atom.updatedAt },
                    frozenMembers = members.associateWith { setOf(row.id) },
                    retainedReasons = members.associateWith { "no_change" }, originalStamps = proofs,
                    stamps = revisions.mapValues { (_, rev) -> reviewIdentity(rev.atom, row.id, setOf(row.id), rev.sources).stamp }))
            }
            val planner = CrossGalaxyDecisionPlanner(context, owner.id, library)
            val first = planner.scan()
            val blocked = ids.take(9).flatten().toSet()
            val safe = ids.drop(9).flatten().toSet()
            assertEquals(8, first.groups.size)
            assertTrue(first.groups.all { it.memberIds.all(safe::contains) && it.memberIds.none(blocked::contains) })
            assertTrue(first.excludedAtoms >= blocked.size)
            val selected = first.groups.mapTo(linkedSetOf()) { it.id }
            // Actual Room-backed verification of the visible eight groups in
            // one bounded pass; no discovery/full-library atom read is repeated.
            assertEquals(1, planner.fullScans)
            val batch = requireNotNull(planner.verify(first, selected))
            assertEquals(8, batch.groups.size)
            assertEquals(16, batch.rows.size)
            assertEquals(1, planner.fullScans)
            assertEquals(1, planner.scopedChecks)
            val before = atoms.getAtoms(library).associateBy { it.id }
            assertEquals(8, service.retain(library, owner.id, first, selected))
            assertEquals(before, atoms.getAtoms(library).associateBy { it.id })
            val next = planner.scan()
            assertEquals(2, next.groups.size)
            assertEquals(16, next.retainedAtoms)
            assertTrue(next.groups.none { it.id in selected })
            assertEquals(0, service.apply(library, owner.id, first, selected).applied)
            assertEquals(before, atoms.getAtoms(library).associateBy { it.id })
            val changed = next.groups.first()
            val unaffected = next.groups.last()
            // Add an incoming reference after the candidates were displayed,
            // from an unrelated active atom. Only the referenced pair is stale.
            val link = requireNotNull(atoms.getAtom(library, blocked.first()))
            atoms.upsert(link.copy(relations = link.relations + changed.memberIds.first()))
            val allNext = next.groups.mapTo(linkedSetOf()) { it.id }
            val scansBefore = planner.fullScans
            val checksBefore = planner.scopedChecks
            val fresh = requireNotNull(planner.verify(next, allNext))
            assertEquals(setOf(unaffected.id), fresh.groups.mapTo(hashSetOf()) { it.id })
            assertEquals(unaffected.memberIds, fresh.rows.keys)
            assertEquals(scansBefore, planner.fullScans)
            assertEquals(checksBefore + 1, planner.scopedChecks)
            val result = service.apply(library, owner.id, next, allNext)
            assertEquals(1, result.applied)
            assertEquals(1, result.skipped)
            assertTrue(changed.memberIds.all { atoms.getAtom(library, it)?.state == MemoryAtomState.ACTIVE })
            assertEquals(1, unaffected.memberIds.count { atoms.getAtom(library, it)?.state == MemoryAtomState.ACTIVE })
            assertTrue(blocked.all { atoms.getAtom(library, it)?.state == MemoryAtomState.ACTIVE })
        } finally {
            try {
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally { settings.update { prior } }
        }
    }

    @Test(timeout = 60_000)
    fun oneCompletedOfSevenNonemptyGalaxiesDoesNotAuthorizeAutomaticDecision() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val archive = koin.get<ConversationRepository>()
        val prior = settings.awaitLoaded()
        val owner = Assistant(name = "V85 coverage synthetic", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val sourceMessage = UIMessage.user("我喜欢折纸星星")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(listOf(sourceMessage))
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            archive.insertConversation(window)
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), sourceMessage.id.toString())
            for (i in 0..6) {
                val id = UUID.randomUUID().toString()
                val atom = MemoryAtom(id, library, sourceMessage.toText(), sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = sourceMessage.toText(), createdAt = 1, updatedAt = 1)
                atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref)))
                val home = galaxies.create(library, "覆盖星系$i", "coverage synthetic")
                assertTrue(assignReviewFixture(koin.get(), galaxies, library, owner.id.toString(), id, home.id, "cover"))
                if (i >= 3) continue // genuinely missing reports
                val row = galaxies.observeAll(library).first().single { it.id == home.id }
                val session = GalaxyReviews(context, owner.id, library, row.id)
                val revision = atoms.revision(library, id)
                val proof = session.liveSources(listOf(revision.atom), mapOf(id to revision.sources))
                session.save(ReviewProgress(UUID.randomUUID().toString(), row.id, row.revision, listOf(id), 0, 1,
                    completed = if (i == 0) 1 else 0, paused = i == 1, failure = if (i == 2) "失败" else "",
                    fullReview = true, pageEnds = listOf(1), processedCursor = if (i == 0) 1 else 0,
                    verified = setOf(id), frozenMembers = mapOf(id to setOf(row.id)), originalStamps = proof,
                    versions = mapOf(id to revision.atom.updatedAt), stamps = mapOf(id to reviewIdentity(
                        revision.atom, row.id, setOf(row.id), revision.sources).stamp)))
            }
            val plan = CrossGalaxyDecisionPlanner(context, owner.id, library).scan()
            assertEquals(1, plan.completedGalaxies)
            assertEquals(6, plan.incompleteGalaxies)
            assertFalse(canProceedWithoutCrossCandidates(plan))
        } finally {
            try {
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally { settings.update { prior } }
        }
    }
}
