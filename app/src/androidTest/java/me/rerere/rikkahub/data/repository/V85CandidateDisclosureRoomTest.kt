package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V85CandidateDisclosureRoomTest {
    @Test(timeout = 75_000)
    fun everyFullCandidateKindUsesCurrentOriginalAndOnlyMergeNeedsSameAuthor() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = koin.get<SettingsStore>()
        val db = koin.get<AppDatabase>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val archive = koin.get<ConversationRepository>()
        val prior = store.awaitLoaded()
        val owner = Assistant(name = "Aire synthetic disclosure", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val messages = listOf(
            UIMessage.user("我喜欢纸质日记"), // rewrite
            UIMessage.user("我喜欢晨间散步"), // move
            UIMessage.user("我喜欢蓝色雨伞"), // retire
            UIMessage.user("我喜欢阅读目录"), // compound
            UIMessage.user("我喜欢蓝莓。我不喜欢红茶。"), // split
            UIMessage.user("我喜欢绘制星图"), // same-author merge both use exact same source
            UIMessage.user("我喜欢折纸星星"),
            UIMessage.assistant("我喜欢折纸星星"),
        )
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(messages)
        try {
            store.update { it.copy(assistants = it.assistants + owner) }
            archive.insertConversation(window)
            val home = galaxies.create(library, "星系候选", "synthetic")
            val destination = galaxies.create(library, "另一归属", "synthetic")
            val sourceIndexes = listOf(0, 1, 2, 3, 4, 5, 5, 6, 7)
            val ids = sourceIndexes.map { UUID.randomUUID().toString() }
            for ((i, source) in sourceIndexes.withIndex()) {
                val msg = messages[source]
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), msg.id.toString())
                val atom = MemoryAtom(ids[i], library, msg.toText(), sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = msg.toText(), createdAt = 1, updatedAt = 1)
                atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref)))
                assertTrue(assignReviewFixture(koin.get(), galaxies, library, owner.id.toString(), atom.id, home.id, "synthetic"))
            }
            val source = galaxies.observeAll(library).first().single { it.id == home.id }
            val dest = galaxies.observeAll(library).first().single { it.id == destination.id }
            val session = GalaxyReviews(context, owner.id, library, source.id)
            val revisions = ids.associateWith { atoms.revision(library, it) }
            val proof = session.liveSources(revisions.values.map { it.atom }, revisions.mapValues { it.value.sources })
            val versions = revisions.mapValues { it.value.atom.updatedAt }
            fun note(i: Int) = ReviewNote(ids[i], versions.getValue(ids[i]))
            val notes = listOf(
                note(0).copy(rewrite = "隐偏好纸质日记"),
                note(1).copy(destination = dest.id, destinationVersion = dest.revision),
                note(2).copy(retireReason = "待人工检查"),
                note(3).copy(rewrite = "隐喜欢清晰目录", tags = listOf("阅读")),
                note(4).copy(splitPieces = listOf(AtomSplitPart("我喜欢蓝莓", "隐喜欢蓝莓"),
                    AtomSplitPart("我不喜欢红茶", "隐不喜欢红茶"))),
                note(5).copy(merge = ids[6], mergeVersion = versions.getValue(ids[6])),
                note(7).copy(merge = ids[8], mergeVersion = versions.getValue(ids[8])),
            )
            val progress = ReviewProgress(UUID.randomUUID().toString(), source.id, source.revision, ids, 0, ids.size,
                completed = 1, fullReview = true, pageEnds = listOf(ids.size), processedCursor = ids.size,
                notes = notes, versions = versions, frozenMembers = ids.associateWith { setOf(source.id) },
                transferCatalog = mapOf(source.id to source.name, dest.id to dest.name),
                originalStamps = proof, stamps = revisions.mapValues { (_, row) ->
                    reviewIdentity(row.atom, source.id, setOf(source.id), row.sources).stamp })
            session.save(progress)
            suspend fun gate(selected: Set<String>? = null) = authorizedFullReviewCandidates(
                session, progress, library, owner.id, store, db, atoms, archive, selected)
            val initial = gate()
            assertEquals(notes.take(6).map { it.id }.toSet(), initial.noteIds)
            assertEquals(ids.take(7).toSet(), initial.rows.map { it.id }.toSet())
            // Three non-merge proposals lose permission independently while the
            // saved generated notes themselves remain byte-for-byte unchanged.
            val changed = messages.toMutableList()
            changed[0] = changed[0].copy(hiddenSegments = setOf("synthetic revoked segment"))
            changed[2] = changed[2].copy(parts = listOf(UIMessagePart.Text("我不喜欢蓝色雨伞")))
            changed[4] = UIMessage.user("我现在喜欢绿色苹果") // different selected message version
            archive.updateConversation(window.updateCurrentMessages(changed))
            val current = gate()
            assertEquals(setOf(ids[1], ids[3], ids[5]), current.noteIds)
            assertEquals(setOf(ids[1], ids[3], ids[5], ids[6]), current.rows.map { it.id }.toSet())
            assertTrue(gate(setOf(ids[0])).rows.isEmpty())
            assertEquals(notes, session.read()?.notes)
            assertEquals(revisions, ids.associateWith { atoms.revision(library, it) })
            store.update { s -> s.copy(assistants = s.assistants.map {
                if (it.id == owner.id) it.copy(enableMemory = false) else it
            }) }
            assertTrue(gate().noteIds.isEmpty())
        } finally {
            try {
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { store.update { prior } }
        }
    }
}
