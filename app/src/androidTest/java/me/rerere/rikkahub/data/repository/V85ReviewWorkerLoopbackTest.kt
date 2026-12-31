package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.io.BufferedInputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.runtime.MemoryMeter
import me.rerere.rikkahub.data.runtime.reviewChargeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * Real WorkManager + runtime + local-only scripted model response + Room.
 * The test stops at a deliberate second pause, before ledger model publication.
 */
@RunWith(AndroidJUnit4::class)
class V85ReviewWorkerLoopbackTest {
    @Test(timeout = 120_000)
    fun realWholeLibraryReviewCommitsGroupAndResumesFrozenSelection() = exercise(false)

    @Test(timeout = 120_000)
    fun wholeLibraryMoveFromNonCoordinatorIntoEmptyGalaxyIsReversible() = exercise(true)

    @Test(timeout = 75_000)
    fun scopedFullReviewLocalBudgetRefusalNeverDispatchesAndAllowsOrdinaryResume() = exercise(false, budgetOnly = true)

    @Test(timeout = 120_000)
    fun allKeptFirstPassSchedulesOneBoundedCrossGalaxyBridgeWithoutRepeatingOriginalPages() =
        exercise(false, bridgeOnly = true)

    @Test(timeout = 120_000)
    fun interruptedScopedLedgerCanResumeFromItsOwnGalaxyWithoutRepeatingReview() =
        exercise(false, ledgerOnly = true)

    @Test(timeout = 120_000)
    fun legacyLedgerFinishReusesCanonicalAtomRatherThanReprojectingAReviewedFact() =
        exercise(false, legacyLedgerOnly = true)

    @Test(timeout = 120_000)
    fun ownCommittedMoveKeepsUnchangedEarlierPendingNoteButNotExternalRevisionGap() = exercise(false, ownRebaseOnly = true)

    private fun exercise(moveOnly: Boolean, budgetOnly: Boolean = false, bridgeOnly: Boolean = false, ledgerOnly: Boolean = false,
        legacyLedgerOnly: Boolean = false, ownRebaseOnly: Boolean = false) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val db = koin.get<AppDatabase>()
        val merge = koin.get<AtomMergeService>()
        val meter = koin.get<MemoryMeter>()
        val previousLimits = if (budgetOnly || ledgerOnly || legacyLedgerOnly) meter.load().limits else null
        val conversations = koin.get<ConversationRepository>()
        val previous = settings.awaitLoaded()
        val actor = Assistant(name = "V85 synthetic reviewer", enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val server = ScriptedReviewProvider(budgetOnly)
        val providers = koin.get<me.rerere.ai.provider.ProviderManager>()
        val originalProvider = providers.getProvider("openai")
        var session: GalaxyReviews? = null
        var queuedSession: GalaxyReviews? = null
        val time = 1_720_000_000_000L
        // A new assistant owns all fixture windows. Neither the owner's original
        // messages nor its archive permissions are touched.
        val sourceWindows = linkedMapOf<String, Conversation>()
        suspend fun fixture(statement: String, date: Long = time, event: String? = null): MemoryAtom {
            val id = UUID.randomUUID().toString()
            val primaryMessage = UIMessage.user(statement)
            val supplementaryMessage = UIMessage.user("$statement。补充记录")
            val conversation = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                .copy(title = "V85 synthetic source")
                .updateCurrentMessages(listOf(primaryMessage, supplementaryMessage))
            conversations.insertConversation(conversation)
            sourceWindows[id] = conversation
            val stored = requireNotNull(conversations.getConversationById(conversation.id))
            assertEquals(actor.id, stored.assistantId)
            assertEquals(listOf(primaryMessage.id, supplementaryMessage.id), stored.currentMessages.map { it.id })
            val primary = AtomicMemoryRepository.chatSourceRef(stored.id.toString(), primaryMessage.id.toString())
            val supplementary = AtomicMemoryRepository.chatSourceRef(stored.id.toString(), supplementaryMessage.id.toString())
            val atom = MemoryAtom(id = id, memoryId = library, statement = statement,
                occurredAt = date, event = event, topic = "阅读", tags = listOf("偏好"),
                sourceKind = "CHAT", sourceRef = primary,
                sourceExcerpt = "隐：「$statement」\n隐：「$statement。补充记录」",
                createdAt = time, updatedAt = time)
            atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to primary, "CHAT" to supplementary)))
            return atom
        }
        suspend fun waitFor(predicate: () -> Boolean) {
            withTimeout(35_000) {
                while (!predicate()) {
                    server.failure?.let { throw AssertionError("Loopback provider failed", it) }
                    delay(50)
                }
            }
        }

        try {
            if (budgetOnly) providers.registerProvider("openai",
                me.rerere.ai.provider.providers.openai.OpenAIProvider(budgetFixtureClient(server.port), context))
            // Only one test-only provider is configured, and it binds localhost.
            settings.update { current -> current.copy(
                providers = listOf(server.provider),
                chatModelId = server.model.id, fastModelId = server.model.id,
                memoryModelId = server.model.id, memoryModelReasoningLevel = ReasoningLevel.OFF,
                modelRoutingPolicy = ModelRoutingPolicy(),
                assistants = current.assistants + actor,
            ) }
            val firstGalaxy = galaxies.create(library, "阅读甲", "v85-fixture")
            val secondGalaxy = galaxies.create(library, "阅读乙", "v85-fixture")
            suspend fun ledgerOnlyScenario() {
                meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
                val atom = fixture("阅读时喜欢清楚的章节目录")
                assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), atom.id, firstGalaxy.id, "v85-fixture"))
                val catalog = galaxies.observeAll(library).first()
                val source = catalog.single { it.id == firstGalaxy.id }
                val reviews = GalaxyReviews(context, actor.id, library, source.id)
                session = reviews
                server.failFirstLedger.set(true)
                server.gateNext.set(false)
                reviews.start(source, listOf(atom), 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                    full = true, catalog = catalog, evidence = atoms.ledgerSourceEdges(library))
                waitFor { reviews.read()?.scopedLedgerHold != null }
                val interrupted = requireNotNull(reviews.read())
                assertTrue(interrupted.paused)
                assertTrue(interrupted.readyForDecision)
                assertEquals(1, server.ledgerCalls.get())
                assertEquals(1, server.requests.size)
                val reopened = GalaxyReviews(context, actor.id, library, source.id)
                val hold = requireNotNull(reopened.read()?.scopedLedgerHold)
                assertTrue(hold.receipt.attemptId.isNotBlank())
                reopened.recoverIfIdle(interrupted)
                assertTrue(runCatching { reopened.pause(interrupted.run, false, home) }.isFailure)
                assertEquals(1, server.ledgerCalls.get())
                val stale = hold.copy(receipt = hold.receipt.copy(attemptId = "not-the-dispatched-attempt"))
                assertTrue(runCatching { reopened.resolveLedgerHold(interrupted.run, stale, home) }.isFailure)
                reopened.resolveLedgerHold(interrupted.run, hold, home)
                waitFor { reopened.read()?.done == true }
                assertNull(reopened.read()?.scopedLedgerHold)
                assertEquals(2, server.ledgerCalls.get())
                assertEquals(0, server.globalLedgerCalls.get())
                assertEquals("already committed atom review must not be billed twice", 1, server.requests.size)
            }
            if (ledgerOnly) { ledgerOnlyScenario(); return@runBlocking }
            if (legacyLedgerOnly) {
                meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
                val atom = fixture("阅读时喜欢清楚的章节目录")
                assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(),
                    galaxies, library, actor.id.toString(), atom.id, firstGalaxy.id, "v85-fixture"))
                val source = galaxies.observeAll(library).first().single { it.id == firstGalaxy.id }
                val reviews = GalaxyReviews(context, actor.id, library, source.id)
                session = reviews
                val files = koin.get<MemoryRepository>()
                val path = "/topics/legacy-review-synthetic.md"
                // This is the very native memory_write tool used by the old
                // legacy model stage, with its old finish_batch flag. No HTTP.
                val write = me.rerere.rikkahub.data.ai.tools.buildMemoryTools(files, library)
                    .single { it.name == me.rerere.rikkahub.data.ai.tools.MemoryToolNames.WRITE }
                write.execute(buildJsonObject {
                    put("path", path); put("if_version", "new")
                    put("content", "# 阅读\n- " + atom.statement)
                    put("finish_batch", true)
                })
                val duplicated = atoms.getAtoms(library).filter { it.state != MemoryAtomState.TOMBSTONED && it.id != atom.id }
                assertEquals(1, duplicated.size)
                assertEquals(atom.statement, duplicated.single().statement)
                assertEquals(AtomicMemoryRepository.MARKDOWN_SOURCE, duplicated.single().sourceKind)
                assertTrue(db.memoryGalaxyDao().getMembershipsForAtom(duplicated.single().id).isEmpty())
                assertEquals(setOf(firstGalaxy.id), db.memoryGalaxyDao().getMembershipsForAtom(atom.id).map { it.galaxyId }.toSet())
                // Remove only our synthetic reproduction file before the upgraded path.
                assertTrue(files.deleteFile(library, path, requireNotNull(files.getFile(library, path)).version) is MemoryWriteResult.Success)
                val run = UUID.randomUUID().toString()
                val initial = ReviewProgress(run, source.id, source.revision, listOf(atom.id), 0, 1,
                    completed = 1, processedCursor = 1, versions = mapOf(atom.id to atom.updatedAt),
                    ledgerIds = listOf(atom.id), pendingDecision = true, affectedGalaxyIds = null)
                home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run,
                    expiresAt = System.currentTimeMillis() + 60_000L * 60)
                reviews.save(initial)
                reviews.enqueue(initial)
                waitFor { reviews.read()?.let { it.readyForDecision || it.done } == true }
                val checked = requireNotNull(reviews.read())
                assertEquals(1, checked.completed)
                assertEquals(1, checked.processedStart)
                assertEquals(1, checked.ledgerCursor)
                assertEquals(1, checked.ledgerVerifiedCount)
                assertEquals(0, checked.ledgerWrites)
                assertTrue(server.requests.isEmpty())
                // The final canonical publication remains on the normal worker path.
                waitFor { reviews.read()?.done == true }
                assertTrue(server.requests.isEmpty())
                assertEquals(0, server.globalLedgerCalls.get())
                assertTrue(server.ledgerCalls.get() > 0)
                val live = atoms.getAtoms(library).filter { it.state != MemoryAtomState.TOMBSTONED }
                assertEquals(listOf(atom.id), live.map { it.id })
                assertEquals(setOf(firstGalaxy.id), db.memoryGalaxyDao().getMembershipsForAtom(atom.id).map { it.galaxyId }.toSet())
                return@runBlocking
            }
            suspend fun bridgeOnlyScenario() {
                val a = fixture("使用星图记录月相日期")
                val b = fixture("查阅星图比较月相变化")
                assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), a.id, firstGalaxy.id, "v85-fixture"))
                assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), b.id, secondGalaxy.id, "v85-fixture"))
                val rows = listOf(a, b)
                val catalog = galaxies.observeAll(library).first()
                val source = catalog.single { it.id == firstGalaxy.id }
                val reviews = GalaxyReviews(context, actor.id, library, source.id)
                session = reviews
                val edges = atoms.ledgerSourceEdges(library)
                val original = reviews.liveSources(rows, edges)
                assertEquals(rows.map { it.id }.toSet(), original.keys)
                val membership = membershipIds(catalog)
                // Two original singleton pages represent a real frozen selection
                // whose earlier route split related inputs. Use the production
                // worker from the durable checkpoint rather than forcing a
                // different budget into its already-issued requests.
                val run = UUID.randomUUID().toString()
                val initial = ReviewProgress(run, source.id, source.revision, rows.map { it.id },
                    0, Int.MAX_VALUE, versions = rows.associate { it.id to it.updatedAt },
                    fullReview = true, wholeLibrary = true, pendingDecision = true,
                    pageEnds = listOf(1, 2),
                    frozenMembers = rows.associate { it.id to membership[it.id].orEmpty().toSet() },
                    originalStamps = original,
                    stamps = rows.associate { it.id to reviewIdentity(it, source.id, membership[it.id].orEmpty(),
                        edges[it.id].orEmpty()).stamp },
                    affectedGalaxyIds = setOf(firstGalaxy.id, secondGalaxy.id))
                home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run,
                    expiresAt = System.currentTimeMillis() + 60_000L * 60)
                reviews.save(initial)
                reviews.enqueue(initial)
                for (expected in 1..2) {
                    waitFor { server.requests.size == expected && server.waiting.isNotEmpty() }
                    assertEquals(1, server.requests.last().size)
                    server.gateNext.set(true)
                    server.waiting.remove().countDown()
                }
                waitFor { server.requests.size == 3 && server.waiting.isNotEmpty() }
                val planned = requireNotNull(reviews.read())
                assertTrue(planned.bridgePlanned)
                assertEquals(1, planned.bridgeCandidatePairs)
                assertEquals(1, planned.bridgeScheduledPairs)
                assertEquals(1, planned.bridgeExtraPages)
                assertEquals(setOf(a.statement, b.statement), server.requests.last().toSet())
                assertEquals(2, planned.completed)
                assertEquals(listOf(1, 2, 4), planned.pageEnds)
                assertEquals(setOf(a.id, b.id), planned.verified)
                assertTrue(planned.nextPassAnchors.isEmpty())
                reviews.pause(run, true, home)
                server.waiting.remove().countDown()
                waitFor { reviews.read()?.let { it.paused && it.completed == 3 } == true }
                val stopped = requireNotNull(reviews.read())
                assertTrue(stopped.bridgePlanned)
                assertEquals(1, stopped.bridgeExtraPages)
                assertTrue(stopped.changes.isEmpty())
                assertEquals(3, server.requests.size)
            }
            if (bridgeOnly) { bridgeOnlyScenario(); return@runBlocking }
            suspend fun budgetOnlyScenario() {
                meter.configure { it.copy(enabled = true, paused = false, prices = emptyMap()) }
                val item = fixture("阅读时喜欢清楚的章节目录")
                assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), item.id, firstGalaxy.id, "v85-fixture"))
                val catalog = galaxies.observeAll(library).first()
                val source = catalog.single { it.id == firstGalaxy.id }
                val reviews = GalaxyReviews(context, actor.id, library, source.id)
                session = reviews
                reviews.start(source, listOf(item), 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                    full = true, catalog = catalog, evidence = atoms.ledgerSourceEdges(library))
                val run = requireNotNull(reviews.read()).run
                waitFor { reviews.read()?.paused == true }
                val paused = requireNotNull(reviews.read())
                assertTrue(paused.failure.contains("人民币单价"))
                assertFalse(paused.failure.contains("可能已经发送"))
                assertNull(paused.uncertainWork)
                assertEquals(0, paused.completed)
                assertEquals(0, server.requests.size)
                assertTrue(meter.load().charges.none { it.task == reviewChargeKey(run) })
                // A proved local rejection is not an ambiguous dispatch. The normal
                // resume action must be accepted (and fail closed at the same budget).
                reviews.pause(run, false, home)
                waitFor { reviews.read()?.let { it.paused && it.generation > paused.generation } == true }
                val again = requireNotNull(reviews.read())
                assertTrue(again.failure.contains("人民币单价"))
                assertNull(again.uncertainWork)
                assertEquals(0, again.completed)
                delay(1_000)
                assertEquals(0, server.requests.size)
                assertEquals(again, reviews.read())
                assertTrue(meter.load().charges.none { it.task == reviewChargeKey(run) })
            }
            if (budgetOnly) { budgetOnlyScenario(); return@runBlocking }
            suspend fun ownRebaseScenario() {
                val waiting = fixture("待核的旧阅读偏好")
                val external = fixture("外部版本变化的旧阅读偏好")
                val moving = fixture("移动书架条目这一册")
                val rows = listOf(waiting, external, moving)
                for (atom in rows) assertTrue(assignReviewFixture(
                    koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library,
                    actor.id.toString(), atom.id, firstGalaxy.id, "v85-fixture"))
                val catalog = galaxies.observeAll(library).first()
                val source = catalog.single { it.id == firstGalaxy.id }
                val target = catalog.single { it.id == secondGalaxy.id }
                val reviews = GalaxyReviews(context, actor.id, library, source.id)
                session = reviews
                val edges = atoms.ledgerSourceEdges(library)
                val membership = membershipIds(catalog)
                val proofs = reviews.liveSources(rows, edges)
                val oldNote = ReviewNote(waiting.id, waiting.updatedAt, destination = target.id,
                    destinationVersion = target.revision, moveFromId = source.id, moveFromRevision = source.revision)
                val stale = ReviewNote(external.id, external.updatedAt, destination = target.id,
                    destinationVersion = target.revision - 1, moveFromId = source.id, moveFromRevision = source.revision)
                val move = ReviewNote(moving.id, moving.updatedAt, destination = target.id,
                    destinationVersion = target.revision, moveFromId = source.id, moveFromRevision = source.revision)
                val run = UUID.randomUUID().toString()
                val initial = ReviewProgress(run, source.id, source.revision, rows.map { it.id }, 0, 3,
                    completed = 1, processedCursor = 2, notes = listOf(oldNote, stale), prepared = listOf(move),
                    pendingDecision = true, pauseRequested = true, fullReview = true, wholeLibrary = true,
                    bridgePlanned = true, pageEnds = listOf(2, 3), versions = rows.associate { it.id to it.updatedAt },
                    frozenMembers = rows.associate { it.id to membership[it.id].orEmpty().toSet() },
                    originalStamps = proofs, stamps = rows.associate { it.id to reviewIdentity(it, source.id,
                        membership[it.id].orEmpty(), edges[it.id].orEmpty()).stamp },
                    transferCatalog = catalog.associate { it.id to it.name }, affectedGalaxyIds = setOf(source.id, target.id))
                home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run,
                    expiresAt = System.currentTimeMillis() + 60_000L * 60)
                reviews.save(initial); reviews.enqueue(initial)
                waitFor { reviews.read()?.let { it.paused && it.completed == 2 } == true }
                val after = requireNotNull(reviews.read())
                assertEquals(1, after.placed)
                assertEquals(setOf(target.id), db.memoryGalaxyDao().getMembershipsForAtom(moving.id).map { it.galaxyId }.toSet())
                val liveRows = galaxies.observeAll(library).first().associateBy { it.id }
                val liveAtoms = atoms.getAtoms(library).associateBy { it.id }
                val current = after.notes.single { it.id == waiting.id }
                assertEquals(liveRows.getValue(target.id).revision, current.destinationVersion)
                assertEquals(liveRows.getValue(source.id).revision, current.moveFromRevision)
                assertTrue(current.restore(liveAtoms, liveRows) != null)
                val noRebase = after.notes.single { it.id == external.id }
                assertEquals(stale.destinationVersion, noRebase.destinationVersion)
                assertNull(noRebase.restore(liveAtoms, liveRows))
                assertTrue(server.requests.isEmpty())
            }
            if (ownRebaseOnly) { ownRebaseScenario(); return@runBlocking }
            suspend fun moveOnlyScenario() {
                val emptyDestination = galaxies.create(library, "空目的地丙", "v85-fixture")
                val untouched = galaxies.create(library, "仍保留丁", "v85-fixture")
                val misplaced = fixture("移动书架条目来自整理工作")
                val another = fixture("移动书架条目另册独立画稿")
                val movedRows = listOf(misplaced, another)
                for (item in movedRows) {
                    assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), item.id, secondGalaxy.id, "v85-fixture"))
                    assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), item.id, untouched.id, "v85-fixture"))
                }
                val before = movedRows.associate { it.id to db.memoryGalaxyDao().getMembershipsForAtom(it.id).toSet() }
                val catalog = galaxies.observeAll(library).first()
                val coordinator = catalog.single { it.id == firstGalaxy.id }
                val reviews = GalaxyReviews(context, actor.id, library, coordinator.id)
                session = reviews
                reviews.start(coordinator, movedRows, 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                    full = true, catalog = catalog, evidence = atoms.ledgerSourceEdges(library), wholeLibrary = true)
                val run = requireNotNull(reviews.read()).run
                waitFor { server.waiting.isNotEmpty() }
                reviews.pause(run, true, home)
                server.waiting.remove().countDown()
                waitFor { reviews.read()?.let { it.paused && it.completed == 1 } == true }
                val progress = requireNotNull(reviews.read())
                assertEquals(1, server.requests.size)
                assertEquals(2, progress.placed)
                val expected = setOf(untouched.id, emptyDestination.id)
                for (item in movedRows) {
                    assertEquals(expected, db.memoryGalaxyDao().getMembershipsForAtom(item.id).map { it.galaxyId }.toSet())
                    assertEquals(expected, progress.frozenMembers[item.id])
                    assertTrue(item.id in progress.ledgerIds)
                }
                for (item in movedRows) {
                    val change = progress.changes.single { it.atomId == item.id }
                    assertTrue(change.canUndo)
                    assertTrue(merge.undo(library, change.receipt, requireNotNull(change.undoAction)).isNotBlank())
                    assertEquals(before[item.id], db.memoryGalaxyDao().getMembershipsForAtom(item.id).toSet())
                }
            }
            if (moveOnly) { moveOnlyScenario(); return@runBlocking }
            suspend fun wholeLibraryScenario() {
            val features = listOf("淡色背景", "大号字体", "纸质书页", "轻柔翻页", "宽松行距", "清楚目录",
                "进度显示", "舒适段距", "书签提示", "批注标记", "夜间模式", "章节标题", "清晰插图",
                "封面索引", "词语注释", "目录导航", "双语对照", "字体切换", "边栏说明", "书页编号",
                "亮度调节", "横向排版", "阅读计时", "全文查找", "章节预览", "最近书籍", "书架分类", "离线书本")
            val preferences = features.map { fixture("阅读时喜欢$it") }
            val events = listOf(fixture("参加阅读活动并朗读诗歌", time + 86_400_000, "诗歌朗读"),
                fixture("在图书馆阅读完成报告", time + 172_800_000, "图书馆报告"))
            val all = preferences + events
            for ((index, atom) in all.withIndex()) {
                val galaxy = if (index % 2 == 0) firstGalaxy else secondGalaxy
                assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), atom.id, galaxy.id, "v85-fixture"))
            }
            val before = all.associate { it.id to atoms.revision(library, it.id) }
            val beforeMembers = all.associate { it.id to db.memoryGalaxyDao().getMembershipsForAtom(it.id).toSet() }
            val catalog = galaxies.observeAll(library).first()
            val source = catalog.single { it.id == firstGalaxy.id }
            val reviews = GalaxyReviews(context, actor.id, library, source.id)
            session = reviews
            reviews.start(source, all, 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                full = true, catalog = catalog, evidence = atoms.ledgerSourceEdges(library), wholeLibrary = true)
            val initial = requireNotNull(reviews.read())
            assertEquals(all.map { it.id }.toSet(), initial.ids.toSet())
            assertTrue(initial.pageEnds.size > 1)
            assertTrue(initial.batch.size <= 16)
            assertTrue(initial.wholeLibrary)
            assertTrue(initial.frozenMembers.values.any { secondGalaxy.id in it })

            suspend fun pauseFirstBatch(): Triple<ReviewProgress, List<MemoryAtom>, List<MemoryAtom>> {
            // Pause while actual inference is returning, not before dispatch. Its paid-equivalent
            // response must still commit, and the worker must durably stop at the checkpoint.
            waitFor { server.waiting.isNotEmpty() }
            assertEquals(ReviewUncertainWork.MODEL_DISPATCH, requireNotNull(reviews.read()).uncertainWork)
            // A second galaxy can independently enroll while the first holds the
            // library's inference lane. Establish that this is a distinct persisted
            // run, not the first run's progress being displayed under a new name.
            val other = catalog.single { it.id == secondGalaxy.id }
            val otherMembers = all.filter { it.id in other.atomIds }
            val queued = GalaxyReviews(context, actor.id, library, other.id)
            queuedSession = queued
            queued.start(other, otherMembers, 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                catalog = catalog, evidence = atoms.ledgerSourceEdges(library))
            val queuedInitial = requireNotNull(queued.read())
            assertTrue(queued.name != reviews.name)
            assertTrue(queuedInitial.run != initial.run)
            assertEquals(other.id, queuedInitial.source)
            assertEquals(otherMembers.map { it.id }.toSet(), queuedInitial.ids.toSet())
            waitFor { GalaxyReviews.activity.value[queued.tag(queuedInitial)] == "等待同库任务" }
            assertEquals(0, requireNotNull(queued.read()).completed)
            assertEquals(1, server.requests.size)
            queued.pause(queuedInitial.run, true, home)
            assertTrue(requireNotNull(queued.read()).pauseRequested)
            // The first proposed multi-member group has already been sent to
            // the provider. Alter only the supplementary original of one
            // donor, preserving its ID, visibility and the exact quoted words.
            // An edge-ID/revision-only check therefore cannot detect the edit.
            val staleStatements = requireNotNull(server.requests.peek())
                .filter { it.startsWith("阅读时喜欢") }.take(3).toSet()
            assertEquals(3, staleStatements.size)
            val staleGroup = all.filter { it.statement in staleStatements }
            assertEquals(3, staleGroup.size)
            // The second scripted group contains every original preference plus a
            // fabricated fourth action. Lexical overlap cannot authorize this write.
            val inventedStatements = requireNotNull(server.requests.peek())
                .filter { it.startsWith("阅读时喜欢") }.drop(3).take(3).toSet()
            val inventedGroup = all.filter { it.statement in inventedStatements }
            assertEquals(3, inventedGroup.size)
            val changedDonor = all.single { it.statement == requireNotNull(server.requests.peek())
                .filter { text -> text.startsWith("阅读时喜欢") }[1] }
            val originalWindow = requireNotNull(conversations.getConversationById(sourceWindows.getValue(changedDonor.id).id))
            val originalMessages = originalWindow.currentMessages
            val edited = originalMessages.last().copy(
                parts = listOf(UIMessagePart.Text("${changedDonor.statement}。补充记录。新增另一句旁注"))
            )
            conversations.updateConversation(originalWindow.updateCurrentMessages(listOf(originalMessages.first(), edited)))
            val currentWindow = requireNotNull(conversations.getConversationById(originalWindow.id))
            assertEquals(originalMessages.last().id, currentWindow.currentMessages.last().id)
            assertTrue(currentWindow.currentMessages.last().toText().contains(originalMessages.last().toText()))
            assertFalse(currentWindow.currentMessages.last().toText() == originalMessages.last().toText())
            assertEquals(edited.parts.filterIsInstance<UIMessagePart.Text>().map { it.text },
                currentWindow.currentMessages.last().parts.filterIsInstance<UIMessagePart.Text>().map { it.text })
            assertEquals(before.getValue(changedDonor.id), atoms.revision(library, changedDonor.id))

            reviews.pause(initial.run, true, home)
            assertTrue(requireNotNull(reviews.read()).pauseRequested)
            server.waiting.remove().countDown()
            waitFor { reviews.read()?.let { it.paused && it.completed == 1 } == true }
            waitFor { queued.read()?.paused == true }
            val queuedStopped = requireNotNull(queued.read())
            assertEquals(queuedInitial.run, queuedStopped.run)
            assertEquals(0, queuedStopped.completed)
            assertEquals(1, server.requests.size)
            assertEquals(0, queuedStopped.batchTiming.batches)
            // Simulate a process loss after an external effect began, without
            // dispatching another request. The production orphan-recovery entry
            // sees a new epoch without matching WorkManager work and must pause.
            val orphan = queuedStopped.copy(paused = false, failure = "",
                generation = queuedStopped.generation + 1,
                uncertainWork = ReviewUncertainWork.MODEL_DISPATCH)
            queued.save(orphan)
            queued.recoverIfIdle(orphan)
            val guarded = requireNotNull(queued.read())
            assertTrue(guarded.paused)
            assertEquals(ReviewUncertainWork.MODEL_DISPATCH, guarded.uncertainWork)
            assertTrue(guarded.failure.contains("不会自动重发"))
            assertEquals(1, server.requests.size)
            val charges = meter.load().charges
            assertTrue(charges.any { it.task == reviewChargeKey(initial.run) && it.stage == "星系复核" })
            assertTrue(charges.none { it.task == reviewChargeKey(queuedInitial.run) })
            val stopped = requireNotNull(reviews.read())
            assertEquals(null, stopped.uncertainWork)
            assertEquals(1, stopped.batchTiming.batches)
            assertTrue(stopped.batchTiming.lastMillis > 0)
            assertTrue(stopped.failure.isEmpty())
            assertTrue(stopped.merged >= 1)
            assertTrue(stopped.changes.any { it.contributors.size >= 3 })
            assertEquals(initial.run, stopped.run)
            assertEquals(initial.processedStart + initial.batch.size, stopped.processedStart)
            return Triple(stopped, staleGroup, inventedGroup)
            }

            suspend fun verifyFirstBatch(stopped: ReviewProgress, staleGroup: List<MemoryAtom>, inventedGroup: List<MemoryAtom>) {
            // The stale source invalidates the entire proposal, while other
            // unaffected groups still commit using the same model response.
            for (atom in staleGroup) {
                assertEquals(before.getValue(atom.id), atoms.revision(library, atom.id))
                assertEquals(beforeMembers.getValue(atom.id), db.memoryGalaxyDao().getMembershipsForAtom(atom.id).toSet())
                assertTrue(stopped.changes.none { atom.id in it.contributors.keys })
            }
            assertTrue(stopped.mergeSkipped > 0 || stopped.skipped > initial.skipped || stopped.notes.any { note ->
                note.allIds.toSet() == staleGroup.map { it.id }.toSet()
            })
            for (atom in inventedGroup) {
                assertEquals(before.getValue(atom.id), atoms.revision(library, atom.id))
                assertEquals(beforeMembers.getValue(atom.id), db.memoryGalaxyDao().getMembershipsForAtom(atom.id).toSet())
                assertTrue(stopped.changes.none { atom.id in it.contributors.keys })
            }
            assertTrue(stopped.notes.any { note -> note.allIds.toSet() == inventedGroup.map { it.id }.toSet() } ||
                inventedGroup.all { it.id in stopped.retainedReasons })

            for (change in stopped.changes.filter { it.canUndo }) {
                val saved = atoms.revision(library, change.atomId)
                val expected = change.contributors.keys.flatMap { before.getValue(it).sources }.toSet()
                assertEquals(expected, saved.sources)
                assertEquals(expected.size, change.sourceCount)
                assertTrue(change.atomId in stopped.ledgerIds)
                val donorIds = change.contributors.keys - change.atomId
                assertTrue(donorIds.all { atoms.getAtom(library, it)?.state == MemoryAtomState.TOMBSTONED })
            }
            }
            suspend fun resumeAndUndo(stopped: ReviewProgress) {
            // New arrivals must not silently join the already-authorized snapshot.
            val late = fixture("阅读时喜欢新添的桌灯")
            assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), late.id, secondGalaxy.id, "v85-fixture"))
            val lateBefore = atoms.revision(library, late.id)

            server.gateNext.set(true)
            reviews.pause(initial.run, false, home)
            waitFor { server.waiting.isNotEmpty() }
            val resumed = requireNotNull(reviews.read())
            assertEquals(initial.run, resumed.run)
            assertEquals(stopped.completed, resumed.completed)
            assertTrue(resumed.generation > stopped.generation)
            assertFalse(late.id in resumed.ids)
            reviews.pause(initial.run, true, home)
            server.waiting.remove().countDown()
            waitFor { reviews.read()?.let { it.paused && it.completed > stopped.completed } == true }
            val checkpoint = requireNotNull(reviews.read())
            assertTrue(checkpoint.failure.isEmpty())
            assertTrue(checkpoint.batchTiming.batches > stopped.batchTiming.batches)
            assertTrue(checkpoint.merged > stopped.merged)
            assertEquals(initial.run, checkpoint.run)
            assertFalse(late.id in checkpoint.ids)
            assertEquals(lateBefore, atoms.revision(library, late.id))
            for (event in events) assertEquals(before.getValue(event.id), atoms.revision(library, event.id))

            // Use actual persisted merge receipts in reverse order, not a fake restore.
            // Pause is required so no WorkManager task competes with these undo operations.
            for (change in checkpoint.changes.filter { it.canUndo }) {
                val receipt = merge.undo(library, change.receipt, requireNotNull(change.undoAction))
                assertTrue(receipt.isNotBlank())
            }
            for (atom in all) {
                val original = before.getValue(atom.id)
                val actual = atoms.revision(library, atom.id)
                assertEquals(original, actual.copy(atom = actual.atom.copy(updatedAt = original.atom.updatedAt)))
                assertEquals(beforeMembers.getValue(atom.id), db.memoryGalaxyDao().getMembershipsForAtom(atom.id).toSet())
            }
            assertEquals(lateBefore, atoms.revision(library, late.id))
            assertTrue(server.requests.size >= 2)
            }
            val (stopped, stale, invented) = pauseFirstBatch()
            verifyFirstBatch(stopped, stale, invented)
            resumeAndUndo(stopped)
            }
            wholeLibraryScenario()
        } finally {
            // Restore the prior routing even if the worker or fixture cleanup fails.
            try {
                server.close()
                for (reviews in listOfNotNull(session, queuedSession)) {
                    WorkManager.getInstance(context).cancelUniqueWork(reviews.name).await()
                    val current = reviews.read()
                    if (current != null) {
                        if (!current.paused && !current.done) reviews.save(current.pauseWith())
                        reviews.clear(current.run)
                        home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", current.run)
                    }
                }
                // Delete only this unique test assistant's windows, atoms and galaxies.
                for (window in sourceWindows.values) {
                    conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally {
                previousLimits?.let { limits -> meter.configure { limits } }
                settings.update { previous }
                if (budgetOnly) providers.registerProvider("openai", originalProvider)
            }
        }
    }

    private class ScriptedReviewProvider(budgetOnly: Boolean = false) : Closeable {
        private val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port get() = listener.localPort
        val model = Model(modelId = "v85-local-review")
        val provider = ProviderSetting.OpenAI(name = "V85 loopback only", models = listOf(model),
            baseUrl = if (budgetOnly) "https://api.deepseek.com/v1" else "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val waiting = ConcurrentLinkedQueue<CountDownLatch>()
        val requests = ConcurrentLinkedQueue<List<String>>()
        val ledgerCalls = java.util.concurrent.atomic.AtomicInteger()
        val globalLedgerCalls = java.util.concurrent.atomic.AtomicInteger()
        val failFirstLedger = AtomicBoolean(false)
        val gateNext = AtomicBoolean(true)
        @Volatile var failure: Throwable? = null
        @Volatile private var activeGate: CountDownLatch? = null
        private val worker = thread(name = "v85-loopback-review", isDaemon = true) {
            try {
                while (!listener.isClosed) listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val size = headers.getValue("content-length").toInt()
                    require(size in 1..8_388_608)
                    val bytes = ByteArray(size)
                    java.io.DataInputStream(input).readFully(bytes)
                    val response = (respond(Json.parseToJsonElement(bytes.decodeToString()).jsonObject) ?: return@use).toByteArray()
                    val output = socket.getOutputStream()
                    output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    output.write(response)
                    output.flush()
                }
            } catch (e: Exception) {
                if (!listener.isClosed) failure = e
            }
        }
        private fun line(input: BufferedInputStream): String = buildString {
            while (true) {
                val ch = input.read()
                require(ch >= 0 && length < 8192)
                if (ch == 10) break
                if (ch != 13) append(ch.toChar())
            }
        }
        private fun respond(body: JsonObject): String? {
            val user = body.getValue("messages").jsonArray.map { it.jsonObject }
                .last { it["role"] == JsonPrimitive("user") }.getValue("content")
            val text = if (user is JsonPrimitive) user.content else user.jsonArray
                .first().jsonObject.getValue("text").jsonPrimitive.content
            val prompt = Json.parseToJsonElement(text).jsonObject
            if ("entries" in prompt) {
                ledgerCalls.incrementAndGet()
                if (body.toString().contains("阶段：长期总账本") || body.toString().contains("阶段：当前常驻记忆注入")) globalLedgerCalls.incrementAndGet()
                if (failFirstLedger.compareAndSet(true, false)) return null // body read; reply lost
                return completion("""{"keep":[0]}""")
            }
            // Other fixtures deliberately stop before ledger publication. Do not fabricate
            // successful ledger evidence or exercise another task on this scripted provider.
            val stars = prompt.getValue("stars").jsonArray.map { it.jsonObject }
            val statements = stars.map { it.getValue("text").jsonPrimitive.content }
            requests.add(statements)
            val rows = stars.filter { it.getValue("text").jsonPrimitive.content.startsWith("阅读时喜欢") }
            val groups = rows.chunked(3).filter { it.size == 3 }
            val changed = groups.flatten().map { it.getValue("n") }.toSet()
            val moves = stars.filter { it.getValue("text").jsonPrimitive.content.startsWith("移动书架条目") }
            val answer = buildJsonObject {
                put("changes", buildJsonArray {
                    for (move in moves) {
                        val targets = prompt.getValue("destinations").jsonArray.associate {
                            it.jsonObject.getValue("name").jsonPrimitive.content to it.jsonObject.getValue("i")
                        }
                        val origin = targets.getValue("阅读乙")
                        check(origin in move.getValue("homes").jsonArray)
                        add(buildJsonObject {
                            put("n", move.getValue("n"))
                            put("move", buildJsonObject { put("from", origin); put("to", targets.getValue("空目的地丙")) })
                        })
                    }
                    for ((groupIndex, group) in groups.withIndex()) {
                        val sorted = group.sortedBy { it.getValue("n").jsonPrimitive.int }
                        add(buildJsonObject {
                            put("n", sorted.first().getValue("n"))
                            put("synthesize", buildJsonObject {
                                put("members", buildJsonArray {
                                    sorted.drop(1).forEach { add(it.getValue("n")) }
                                })
                                val summary = sorted.joinToString(prefix = "阅读时喜欢", separator = "、") {
                                    it.getValue("text").jsonPrimitive.content.removePrefix("阅读时喜欢")
                                }
                                put("text", if (requests.size == 1 && groupIndex == 1) "$summary、划船" else summary)
                                put("kind", "theme")
                            })
                        })
                    }
                })
                put("ledger", buildJsonArray { rows.forEach { add(it.getValue("n")) } })
                put("kept", buildJsonArray {
                    for (row in stars.filterNot { it in moves || it.getValue("n") in changed }) {
                        add(buildJsonObject {
                            put("n", row.getValue("n"))
                            put("reason", "independent")
                        })
                    }
                })
            }.toString()
            if (gateNext.compareAndSet(true, false)) {
                val gate = CountDownLatch(1)
                activeGate = gate
                waiting.add(gate)
                check(gate.await(30, TimeUnit.SECONDS)) { "Test did not release the review response" }
                activeGate = null
            }
            return completion(answer)
        }
        private fun completion(answer: String): String {
            return buildJsonObject {
                put("id", UUID.randomUUID().toString()); put("object", "chat.completion"); put("created", 1)
                put("model", model.modelId)
                put("choices", buildJsonArray { add(buildJsonObject {
                    put("index", 0)
                    put("message", buildJsonObject { put("role", "assistant"); put("content", answer) })
                    put("finish_reason", "stop")
                }) })
                put("usage", buildJsonObject {
                    put("prompt_tokens", 100)
                    put("completion_tokens", 20)
                    put("total_tokens", 120)
                    put("prompt_tokens_details", buildJsonObject { put("cached_tokens", 20) })
                })
            }.toString()
        }
        override fun close() {
            activeGate?.countDown()
            waiting.forEach { it.countDown() }
            listener.close()
            worker.join(1000)
        }
    }
}
