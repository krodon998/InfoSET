package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.uuid.Uuid
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Real startup records the complete requested scope before any model work. */
@RunWith(AndroidJUnit4::class)
class V85ReviewStartExclusionRoomTest {
    @Test(timeout = 90_000) fun protectedOnlyReviewIsLocalAndMixedReviewFreezesOnlyAuthorizedOriginals() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>(); val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>(); val galaxies = koin.get<MemoryGalaxyRepository>()
        val home = koin.get<DaddyHomeRepository>(); val meter = koin.get<MemoryMeter>()
        val previous = settings.awaitLoaded(); val previousLimits = meter.load().limits
        val actor = Assistant(name = "Start counts fixture", enableMemory = true, useGlobalMemory = false,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId; val windows = mutableListOf<Conversation>()
        var session: GalaxyReviews? = null
        suspend fun fixture(text: String, pinned: Boolean = false, dormant: Boolean = false, scope: String = "library", missing: Boolean = false,
            statement: String = text, excerpt: String = text): MemoryAtom {
            val message = UIMessage.user(text)
            val window = Conversation.ofId(Uuid.random(), assistantId = actor.id).updateCurrentMessages(listOf(message))
            if (!missing) { archive.insertConversation(window); windows += window }
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
            val atom = MemoryAtom(UUID.randomUUID().toString(), library, statement, sourceKind = "CHAT", sourceRef = ref,
                sourceExcerpt = "隐：「$excerpt」", pinned = pinned, createdAt = 1, updatedAt = 1,
                state = if (dormant) MemoryAtomState.DORMANT else MemoryAtomState.ACTIVE)
            atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref), scope)); return atom
        }
        try {
            // Only localhost and fail-closed local prices; this fixture cannot
            // issue an external request even if a nonempty worker starts racing.
            val model = Model(modelId = "start-exclusion-test")
            val provider = ProviderSetting.OpenAI(name = "local only", models = listOf(model),
                baseUrl = "http://127.0.0.1:1/v1", apiKey = "fixture")
            settings.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id, providers = listOf(provider),
                chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = true, paused = false, prices = emptyMap()) }
            val galaxy = galaxies.create(library, "复核起始计数", "fixture")
            val items = listOf(fixture("应用崩溃后我很伤心"), fixture("私密日记保留内容"),
                fixture("已钉住记录", pinned = true), fixture("旧的活动记录", dormant = true, missing = true),
                fixture("仅此窗口可读", scope = "conversation:only"), fixture("原话暂缺的记录", missing = true),
                fixture("我喜欢红茶色的头发", statement = "我喜欢红茶", excerpt = "我喜欢红茶"))
            for (item in items) assertTrue(galaxies.addAtomToGalaxy(item.id, galaxy.id, "fixture"))
            suspend fun live() = galaxies.observeAll(library).first()
            var catalog = live(); var row = catalog.single { it.id == galaxy.id }
            val reviews = GalaxyReviews(context, actor.id, library, row.id); session = reviews
            val before = items.associate { it.id to atoms.revision(library, it.id) }
            reviews.start(row, items, 0, Int.MAX_VALUE, emptyList(), emptySet(), home, full = true, catalog = catalog)
            val local = requireNotNull(reviews.read())
            assertTrue(local.done && local.noModelResult); assertEquals(0, local.total)
            assertEquals(ReviewStartBreakdown(7, 0, 3, 1, 0), local.startBreakdown)
            assertEquals(2, local.unverifiableOriginals); assertEquals(1, local.legacyLocatorOnlyCount); assertEquals(7, local.skipped)
            assertTrue(local.ids.isEmpty() && local.originalStamps.isEmpty() && local.versions.isEmpty())
            assertTrue(local.retentionAudit()!!.visible)
            assertTrue(WorkManager.getInstance(context).getWorkInfosForUniqueWork(reviews.name).get().isEmpty())
            for (atom in items) assertEquals(before.getValue(atom.id), atoms.revision(library, atom.id))
            val technical = fixture("应用崩溃后草稿本地保存")
            val dormant = fixture("明确有原话的旧记录", dormant = true)
            val recovered = fixture("我喜欢红茶色的头发", statement = "隐喜欢红茶色的头发", excerpt = "我喜欢红茶")
            assertTrue(galaxies.addAtomToGalaxy(technical.id, galaxy.id, "fixture"))
            assertTrue(galaxies.addAtomToGalaxy(recovered.id, galaxy.id, "fixture"))
            assertTrue(galaxies.addAtomToGalaxy(dormant.id, galaxy.id, "fixture")); catalog = live(); row = catalog.single { it.id == galaxy.id }
            reviews.start(row, items + technical + recovered + dormant, 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                full = true, catalog = catalog, replaceCompleted = local, priorLiveMembers = row.atomIds)
            val mixed = requireNotNull(reviews.read())
            assertEquals(ReviewStartBreakdown(10, 0, 3, 1, 0), mixed.startBreakdown)
            assertEquals(1, mixed.legacyLocatorOnlyCount)
            assertEquals(setOf(technical.id, recovered.id, dormant.id), mixed.ids.toSet())
            assertEquals(setOf(technical.id, recovered.id, dormant.id), mixed.originalStamps.keys)
            assertEquals(setOf(technical.id, recovered.id, dormant.id), mixed.versions.keys)
            assertEquals(local, reviews.readRun(local.run))
        } finally {
            try {
                session?.let { reviews ->
                    WorkManager.getInstance(context).cancelUniqueWork(reviews.name).await()
                    reviews.read()?.let { state ->
                        if (!state.paused && !state.done) reviews.save(state.pauseWith())
                        reviews.clear(state.run); home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", state.run)
                    }
                }
                for (window in windows) archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { meter.configure { previousLimits }; settings.update { previous } }
        }
    }
}
