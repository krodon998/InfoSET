package me.rerere.rikkahub.data.repository

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.io.DataInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import me.rerere.ai.agent.*
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.*
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import okhttp3.OkHttpClient
import okhttp3.Dns
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.*
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.TaskModelProfile
import me.rerere.rikkahub.data.datastore.withTaskModelProfile
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.*
import me.rerere.rikkahub.data.runtime.MemoryMeter
import me.rerere.rikkahub.data.runtime.MemoryPrice
import me.rerere.rikkahub.ui.pages.assistant.detail.dreamMissingRequirements
import me.rerere.rikkahub.ui.pages.assistant.detail.withDreamWindow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

private const val RAW = "以后碰头前咱俩先确认地点吧"
private const val FACT = "隐希望两人见面前先确认地点"
private const val CUE = "准备去见面了，碰头地点要怎么安排？"
private const val ANSWER = "先把碰头地点确认下来。"

/** Fresh disposable AVD ONLY. All external provider operations terminate on loopback. */
@RunWith(AndroidJUnit4::class)
class V1252FirstNightTest {
    @Test(timeout = 540_000)
    fun concurrentScopedReviewsThenRealFirstNightThenFreshChat() = runBlocking<Unit> {
        check(InstrumentationRegistry.getArguments().getString("disposableFirstNight") == "yes" &&
            (Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")) { "Disposable emulator required" }
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val k = GlobalContext.get()
        val store = k.get<SettingsStore>()
        val archive = k.get<ConversationRepository>()
        val atoms = k.get<AtomicMemoryRepository>()
        val groups = k.get<MemoryGalaxyRepository>()
        val files = k.get<MemoryRepository>()
        val meter = k.get<MemoryMeter>()
        val home = k.get<DaddyHomeRepository>()
        val scheduler = k.get<MemoryConsolidationScheduler>()
        val factory = k.get<ChatRequestFactory>()
        val prior = store.awaitLoaded()
        val limits = meter.load().limits
        val actor = Assistant(name = "Synthetic nightly user companion", enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false,
            streamOutput = false, useGlobalMemory = false)
        val lib = actor.memoryId
        val main = softwarePrimaryConversationId(actor.id)
        val window = main.toString()
        val wmgr = WorkManager.getInstance(ctx)
        val round = UUID.randomUUID().toString()
        val s = NightServer()
        val manager = k.get<ProviderManager>()
        val previousOpenAI = manager.getProvider("openai")
        val reviews = mutableListOf<GalaxyReviews>()
        val originals = mutableListOf<Conversation>()
        val snapshots = mutableListOf<AtomRevision>()
        val legacyDrifters = linkedSetOf<String>()
        val galaxyIds = mutableListOf<String>()
        val evidence = File(ctx.cacheDir,"v1252-first-night.json")
        var phase = "starting"
        var passed = false
        var chatContainsFact = false
        var phasePosts = mutableMapOf<String, Int>()
        val proofAudit = linkedMapOf<String,JsonObject>()
        var journeyPosts = -1
        var queuedForLater = false
        val challenges = linkedMapOf<String,Int>()
        suspend fun audit(label: String) {
            val rows = atoms.getAtoms(lib)
            val edges = atoms.ledgerSourceEdges(lib)
            val session = GalaxyReviews(ctx, actor.id, lib, "ledger-source-proof")
            val strict = session.liveSources(rows, edges)
            val ledger = session.liveLedgerSources(rows, edges, true)
            proofAudit[label] = buildJsonObject { for (r in rows) put(r.id,buildJsonObject {
                put("statement",r.statement); put("state",r.state.name); put("strict",strict[r.id].orEmpty())
                put("ledger",ledger[r.id].orEmpty()); put("ref",r.ledgerFact(edges[r.id].orEmpty())?.ref.orEmpty())
            }) }
        }
        suspend fun observe(until: () -> Boolean, timeout: Long) {
            withTimeout(timeout) { while (!until()) {
                s.errors.peek()?.let { throw AssertionError("Loopback model contract", it) }
                reviews.mapNotNull { it.read() }.firstOrNull { it.paused && it.failure.isNotBlank() }?.let {
                    error("Scoped review paused: " + it.failure)
                }
                delay(80)
            } }
        }
        fun mark(name: String) { phasePosts[name] = s.posts.size; phase = name }
        suspend fun scopedReviewsAndDecision() {
            store.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id,
                providers = listOf(s.provider), chatModelId = s.model.id, fastModelId = s.model.id,
                memoryModelId = s.model.id, memoryModelReasoningLevel = ReasoningLevel.OFF,
                modelRoutingPolicy = ModelRoutingPolicy()) }
            val priceKey = "${s.provider.id}/${s.model.id}/${s.model.modelId}"
            meter.configure { it.copy(enabled = true, daily = 2_000_000, task = 1_000_000,
                roundId = round, roundCeiling = 1_000_000, paused = false,
                prices = mapOf(priceKey to MemoryPrice("1", "2", "0.5"))) }
            val names = listOf("阅读安排", "日常约定")
            val inputs = listOf("读书时偏好纸质书", "出门前会检查天气")
            val groupRows = names.map { groups.create(lib, it, "synthetic-first-night") }
            galaxyIds += groupRows.map { it.id }
            for ((index, text) in inputs.withIndex()) {
                val msg = UIMessage.user(text)
                val chat = Conversation.ofId(Uuid.random(), assistantId = actor.id).updateCurrentMessages(listOf(msg))
                archive.insertConversation(chat); originals += chat
                val ref = AtomicMemoryRepository.chatSourceRef(chat.id.toString(), msg.id.toString())
                val row = MemoryAtom(UUID.randomUUID().toString(), lib, text, sourceKind = "CHAT",
                    sourceRef = ref, sourceExcerpt = "隐：「$text」", createdAt = 1720000000000L, updatedAt = 1720000000000L)
                atoms.insertRevision(AtomRevision(row, setOf("CHAT" to ref)))
                assertTrue(groups.addAtomToGalaxy(row.id, groupRows[index].id, "synthetic-first-night"))
                snapshots += atoms.revision(lib, row.id)
            }
            val cat = groups.observeAll(lib).first()
            val edges = atoms.ledgerSourceEdges(lib)
            mark("scope_reviews")
            for ((i,g) in groupRows.withIndex()) {
                val session = GalaxyReviews(ctx, actor.id, lib, g.id)
                reviews += session
                session.start(cat.single { it.id == g.id }, listOf(snapshots[i].atom), 0, Int.MAX_VALUE,
                    emptyList(), emptySet(), home, full = true, catalog = cat, evidence = edges)
            }
            observe({ s.reviewGate.count == 0L }, 50_000)
            observe({ reviews.all { it.read()?.done == true } }, 100_000)
            reviews.forEachIndexed { i, r ->
                val p = requireNotNull(r.read())
                assertTrue(p.failure.isEmpty() && p.outputDeferredIds.isEmpty() && p.notes.isEmpty())
                assertTrue(snapshots[i].atom.id in p.verified)
                assertTrue(requireNotNull(files.getFile(lib,galaxyLedgerPath(galaxyIds[i]))).content.contains(inputs[i]))
            }
            mark("manual_decision")
            scheduler.decideMemory(lib,actor.id)
            assertNotNull(parseLedger(files.getFile(lib,MEMORY_TOTAL_PATH)?.content))
            val d = requireNotNull(files.getFile(lib,MEMORY_DECISION_PATH))
            assertTrue(inputs.all(d.content::contains))
            val decisionsBefore = s.posts.size
            scheduler.decideMemory(lib,actor.id)
            assertEquals("unchanged repeat manual decision must not dispatch",decisionsBefore,s.posts.size)
        }
        suspend fun driveNight() {
            mark("dream")
            // Real pre-existing backlog, not from tonight's source page. Every row
            // has a live ordinary source; the model explicitly keeps these separate.
            val olderMessages = (1..323).map { UIMessage.user("纸样记录第 ${it} 页为蓝白图案") }
            val older = Conversation.ofId(Uuid.random(), assistantId = actor.id).updateCurrentMessages(olderMessages)
            archive.insertConversation(older); originals += older
            for (message in olderMessages) {
                val text = message.toText()
                val ref = AtomicMemoryRepository.chatSourceRef(older.id.toString(), message.id.toString())
                val id = UUID.randomUUID().toString()
                atoms.insertRevision(AtomRevision(MemoryAtom(id, lib, text, sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = "隐：「$text」", createdAt = 1720000000000L, updatedAt = 1720000000000L),
                    setOf("CHAT" to ref)))
                legacyDrifters += id
            }
            val mainChat = Conversation.ofId(main, assistantId = actor.id).updateCurrentMessages(listOf(
                UIMessage.user(RAW), UIMessage.assistant("好哦"), UIMessage.user("嗯嗯")))
            archive.insertConversation(mainChat); originals += mainChat
            val dreamer = actor.withDreamWindow(window,true)
            assertTrue("same readiness check as UI",dreamMissingRequirements(store.awaitLoaded(),actor).isEmpty())
            store.update { it.copy(assistants = it.assistants.map { a -> if (a.id == actor.id) dreamer else a }) }
            k.get<DreamMaintenance>().setEnabled(lib,true)
            val now = LocalTime.now().withSecond(0).withNano(0)
            NightDreamSchedule.setWindow(ctx,window,NightDreamSchedule.Window(now.minusMinutes(5),now.plusMinutes(25)))
            val evening = requireNotNull(NightDreamSchedule.openEvening(ctx,window))
            // Simulate the UI pause-after-paid-page control while the first real
            // provider response is in flight. Its local receipt must commit before
            // no more drift requests are made.
            s.afterFirstDrift = {
                runBlocking { AtomQueue.lock.withLock {
                    val cursor = AtomQueue.read(ctx,dreamer,window)
                    check(cursor.idleBatch?.driftInFlight == true)
                    AtomQueue.save(ctx,dreamer,window,cursor.copy(pauseRequested=true))
                } }
            }
            // Exactly the UI's initial call (no forced test-driver or direct doWork).
            AtomQueue.enqueueTracked(ctx,main,true,"idle_main",follow=false).await()
            observe({ AtomQueue.read(ctx,dreamer,window).let {
                it.paused && it.idleBatch?.driftPending?.isNotEmpty() == true && !it.idleBatch!!.driftInFlight
            } }, 230_000)
            val paused = AtomQueue.read(ctx,dreamer,window)
            val completedFirstPage = s.driftRows.toSet()
            assertTrue(completedFirstPage.isNotEmpty() && completedFirstPage.size < 324)
            assertTrue(paused.idleBatch!!.driftPending!!.keys.none { it in completedFirstPage })
            assertEquals(1, s.posts.count { it == "dream_drift" })
            challenges["nightDriftConfirmedBeforePause"] = completedFirstPage.size
            // Exactly the UI's Continue action. It requeues the existing nightly
            // checkpoint, not a new full drift selection or extraction.
            AtomQueue.lock.withLock {
                val saved = AtomQueue.read(ctx,dreamer,window)
                AtomQueue.save(ctx,dreamer,window,saved.copy(paused=false,pauseRequested=false,status="等待开始"))
            }
            AtomQueue.enqueueTracked(ctx,main,true,"",follow=false).await()
            observe({ NightDreamSchedule.completed(ctx,window) == evening.toString() }, 120_000)
            val result = AtomQueue.read(ctx,dreamer,window)
            assertTrue(result.paused && result.idleBatch == null && result.extractionDispatch == null)
            assertEquals(3,result.position); assertTrue(result.pending.isEmpty())
            val saved = atoms.getAtoms(lib).filter { it.state != MemoryAtomState.TOMBSTONED }
            val fact = saved.single { it.statement == FACT }
            assertEquals("约定",fact.topic)
            assertEquals(326,saved.size)
            assertTrue(saved.none { it.statement == RAW })
            val source = AtomicMemoryRepository.chatSourceRef(window,mainChat.currentMessages.first().id.toString())
            assertTrue("original evidence link intact",("CHAT" to source) in atoms.revision(lib,fact.id).sources)
            assertTrue(galaxyIds.last() in groups.observeAll(lib).first().filter { fact.id in it.atomIds }.map { it.id })
            assertTrue("decision really includes newly distilled fact",requireNotNull(files.getFile(lib,MEMORY_DECISION_PATH)).content.contains(FACT))
            assertEquals(1,s.posts.count { it == "extraction" }); assertEquals(1,s.posts.count { it == "verification" })
            assertTrue("entire old backlog participates in this actual scheduled night",
                s.driftRows.toSet() == legacyDrifters + fact.id)
            assertEquals("no paid duplicate disposition", 324, s.driftRows.size)
            assertEquals(legacyDrifters, result.nightDriftStamps.orEmpty().keys)
            assertTrue("all explicit keeps remain unassigned", groups.observeAll(lib).first()
                .flatMap { it.atomIds }.none { it in legacyDrifters })
            assertTrue("compact explicit drift path", s.posts.count { it == "dream_drift" } > 0)
            assertEquals(0,s.posts.count { it == "dream_assignment" || it == "dream_ack" })
        }
        suspend fun freshChatAndReuse() {
            mark("next_chat"); audit("before_read")
            // Empty history in a different ordinary window prevents a false pass from chat transcript echo.
            val chat = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                .updateCurrentMessages(listOf(UIMessage.user(CUE)))
            archive.insertConversation(chat); originals += chat
            val turn = factory.createContext(store.awaitLoaded(),chat)
            val (req,hooks) = factory.createAgent(turn,chat.currentMessages,MutableStateFlow<String?>(null))
            val reply = runAgent(req,hooks).filterIsInstance<AgentEvent.Finished>().single()
            assertEquals(ANSWER,reply.message.toText().trim())
            chatContainsFact = s.chatSawFact
            assertTrue("fact present in actual outgoing chat HTTP body",chatContainsFact)
            audit("after_read")
            val before = proofAudit.getValue("before_read"); val after = proofAudit.getValue("after_read")
            assertEquals(before.keys, after.keys)
            assertTrue("ordinary chat actually cooled old facts",snapshots.all { row ->
                before.getValue(row.atom.id).jsonObject["state"] != after.getValue(row.atom.id).jsonObject["state"]
            })
            for (id in before.keys) {
                assertEquals("unchanged evidence",before.getValue(id).jsonObject["ref"],after.getValue(id).jsonObject["ref"])
                assertEquals("unchanged ledger proof",before.getValue(id).jsonObject["ledger"],after.getValue(id).jsonObject["ledger"])
            }
            val count = s.posts.size
            val observation = MemoryStepObservation()
            withContext(observation) { scheduler.decideMemory(lib,actor.id) }
            assertEquals(count,s.posts.size)
            AtomQueue.enqueueTracked(ctx,main,true,"idle_main",follow=false).await()
            // Check WorkManager's persisted due time, not a one-second "nothing happened" guess.
            val scheduled = wmgr.getWorkInfosForUniqueWorkFlow("idle-atoms/$window").first { rows ->
                rows.any { !it.state.isFinished && it.nextScheduleTimeMillis != Long.MAX_VALUE &&
                    it.nextScheduleTimeMillis > System.currentTimeMillis() + 6*3600_000L }
            }
            queuedForLater = scheduled.any { !it.state.isFinished && it.nextScheduleTimeMillis < Long.MAX_VALUE &&
                it.nextScheduleTimeMillis > System.currentTimeMillis() + 6*3600_000L }
            assertTrue("next idle worker is not due again tonight",queuedForLater)
            assertEquals("closed evening remains closed locally",null,NightDreamSchedule.openEvening(ctx,window))
            assertEquals(count,s.posts.size)
            // In this disposable fixture only: simulate next eligible evening by
            // seeding the previous completion day. Exercise the real WorkManager
            // worker; no direct calls to a fake night function.
            val currentEvening = requireNotNull(NightDreamSchedule.evening(java.time.ZonedDateTime.now(),
                NightDreamSchedule.window(ctx,window)))
            wmgr.cancelUniqueWork("idle-atoms/$window").await()
            NightDreamSchedule.close(ctx,window,currentEvening.minusDays(1))
            AtomQueue.enqueueTracked(ctx,main,true,"idle_main",follow=true).await()
            observe({ NightDreamSchedule.completed(ctx,window) == currentEvening.toString() }, 45_000)
            assertEquals("unchanged explicit keeps do not bill again on the following night",count,s.posts.size)
            assertEquals(324,s.driftRows.size)
            challenges["nextNightAdditionalPosts"] = s.posts.size - count
        }
        suspend fun verifyPreservationAndAccounting() {
            for (x in originals) assertEquals(x.currentMessages,requireNotNull(archive.getConversationById(x.id)).currentMessages)
            for ((index,original) in snapshots.withIndex()) {
                val live = atoms.revision(lib, original.atom.id)
                assertEquals(original.atom.statement, live.atom.statement); assertEquals(original.sources,live.sources)
                assertTrue(original.atom.id in groups.observeAll(lib).first().single { it.id == galaxyIds[index] }.atomIds)
            }
            assertEquals(1,s.posts.count { it == "chat" })
            val charges = meter.load().charges.filter { it.roundId == round }
            assertEquals("one receipt per real memory POST, chat billed separately",s.posts.size-1,charges.size)
            assertTrue(charges.all { !it.unresolved && it.input == 300 && it.output == 40 && it.hits == 20 })
            assertTrue(charges.all { it.estimate == 370L })
            assertTrue(charges.sumOf { it.counted ?: error("Missing estimate") } in 1..1_000_000L)
            assertTrue("bounded non-drift requests for this particular two-scope/one-new-fact case",
                s.posts.count { it != "dream_drift" } <= 16)
            s.errors.peek()?.let { throw AssertionError("Unexpected provider request",it) }
        }
        suspend fun challengeInterruptedConfiguration() {
            suspend fun setCap(cap: Int) {
                store.update { it.withTaskModelProfile(actor.id,TaskModelKey.MEMORY_DECISION,
                    TaskModelProfile(maxOutputTokens=cap)) }
            }
            setCap(3072)
            s.afterNextTotal = { runBlocking { setCap(4096) } }
            val before = s.posts.size
            val interrupted = runCatching { scheduler.decideMemory(lib,actor.id) }.exceptionOrNull()
            assertNotNull("changing configuration during a paid page cannot bless that page",interrupted)
            assertEquals(listOf("ledger/长期记忆总账本"),s.posts.drop(before))
            val paid = s.posts.size
            val held = runCatching { scheduler.decideMemory(lib,actor.id) }.exceptionOrNull()
            assertTrue("old paid page must not be overwritten under a different model configuration: $held",
                held is LedgerDispatchUnconfirmed)
            assertEquals("a held paid page must not dispatch again",paid,s.posts.size)
            challenges["midflight_changed_configuration_block"] = s.posts.size-paid
            setCap(3072)
            scheduler.decideMemory(lib,actor.id)
            assertEquals("the acknowledged total is reused; only the unfinished injection is requested",
                listOf("ledger/记忆注入"),s.posts.drop(paid))
            assertEquals(3072,s.ledgerCaps.last())
            challenges["restored_configuration_unfinished_step"] = s.posts.size-paid
        }
        suspend fun challengeChangedInputs() {
            journeyPosts = s.posts.size
            mark("separate_config_and_revocation_challenges")
            suspend fun decisionText(): String {
                val d = files.getFile(lib,MEMORY_DECISION_PATH)
                return liveDecision(d,atoms,lib,RecallIntent(""),total=files.getFile(lib,MEMORY_TOTAL_PATH),
                    context=ctx,actor=actor)
            }
            // Install a pre-upgrade page and encrypted ordered index from the real legacy algorithms
            // and actual strict source proofs. Its old ACTIVE/COOLING fingerprint differs from the new key.
            val cfg = store.awaitLoaded()
            val row = requireNotNull(atoms.getAtom(lib,snapshots.first().atom.id))
            val edges = atoms.ledgerSourceEdges(lib,setOf(row.id))
            val verifier = GalaxyReviews(ctx,actor.id,lib,"ledger-source-proof")
            val strict = verifier.liveSources(listOf(row),edges).getValue(row.id)
            val stable = verifier.liveLedgerSources(listOf(row),edges,true).getValue(row.id)
            assertNotEquals(strict,stable)
            val oldFact = requireNotNull(row.ledgerFact(edges[row.id].orEmpty())).copy(sourceProof=strict)
            val galaxy = groups.observeAll(lib).first().single { it.id == galaxyIds.first() }
            val path = galaxyLedgerPath(galaxy.id); val title = galaxy.name+" · 长期账本"
            val identity = memoryStamp(me.rerere.rikkahub.data.ai.prompts.TaskPrompt.LEDGER.text(actor,cfg)+"\n"+
                me.rerere.rikkahub.data.ai.prompts.TaskPrompt.DECISION.text(actor,cfg)+"\n"+actor.systemPrompt+"\n"+
                cfg.modeInjections.filter { it.isActiveFor(actor.modeInjectionIds) }.sortedByDescending { it.priority }.joinToString("\n") { it.content })
            val material = oldFact.ref + oldFact.context + "\u0000" + strict
            val oldBasis = memoryStamp("v2\n$identity\n$title\n$material")
            val oldPolicy = memoryStamp("delta-v1/$identity/$title/3700")
            val previous = requireNotNull(files.getFile(lib,path))
            assertTrue(files.writeFile(lib,path,ledgerDocument(title,oldBasis,listOf(oldFact)),previous.version) is MemoryWriteResult.Success)
            val repo = LedgerSnapshots(File(ctx.noBackupFilesDir,"memory-ledger-cursors"))
            repo.save("completed/$lib/${actor.id}/$path",LedgerCursor("$oldPolicy/$oldBasis",1,listOf(memoryStamp(material))))
            val oldCount=s.posts.size
            scheduler.decideMemory(lib,actor.id)
            assertEquals("verified old cooling selection upgraded without a provider call",oldCount,s.posts.size)
            val migrated = requireNotNull(me.rerere.rikkahub.data.ai.parseLedger(files.getFile(lib,path)?.content))
            assertNotNull(migrated.configuration); assertNotEquals(oldBasis,migrated.basis); assertEquals(listOf(oldFact.ref),migrated.refs)
            challenges["verified_legacy_cooling_upgrade"] = s.posts.size-oldCount
            // Changing only the FINAL selection's actual governed output limit must not repay sibling galaxies.
            val start = s.posts.size
            store.update { it.withTaskModelProfile(actor.id,TaskModelKey.MEMORY_DECISION,
                TaskModelProfile(maxOutputTokens=2048)) }
            scheduler.decideMemory(lib,actor.id)
            assertEquals(listOf("ledger/长期记忆总账本","ledger/记忆注入"),s.posts.drop(start))
            assertEquals(listOf(2048,2048),s.ledgerCaps.toList().takeLast(2))
            challenges["changed_final_model_configuration"] = s.posts.size - start
            val completedConfig = s.posts.size
            scheduler.decideMemory(lib,actor.id)
            assertEquals(completedConfig,s.posts.size)
            challenges["unchanged_new_configuration"] = s.posts.size - completedConfig
            challengeInterruptedConfiguration()
            val afterConfig = s.posts.size
            val source = originals.first()
            val oldText = snapshots.first().atom.statement
            assertTrue(decisionText().contains(oldText))
            // Temporarily revoke the owner's real permission. The stored file remains but cannot disclose/schedule.
            val enabled = store.awaitLoaded().assistants.single { it.id == actor.id }
            try {
                store.update { st -> st.copy(assistants=st.assistants.map {
                    if (it.id == actor.id) it.copy(enableMemory=false) else it }) }
                assertTrue(decisionText().isBlank())
                val failure = runCatching { scheduler.decideMemory(lib,actor.id) }.exceptionOrNull()
                assertTrue(failure is IllegalStateException)
                assertEquals(afterConfig,s.posts.size)
                challenges["disabled_owner"] = s.posts.size-afterConfig
            } finally {
                store.update { st -> st.copy(assistants=st.assistants.map { if (it.id == actor.id) enabled else it }) }
            }
            // Keep message ID and atom text intact; change the true Room source only.
            try {
                archive.updateConversation(source.updateCurrentMessages(source.currentMessages.map {
                    it.copy(parts=listOf(UIMessagePart.Text("这不是我的读书偏好。"))) }))
                val text = decisionText()
                assertFalse(text.contains(oldText)); assertTrue(text.contains(FACT))
                scheduler.decideMemory(lib,actor.id)
                val fresh = requireNotNull(files.getFile(lib,MEMORY_DECISION_PATH))
                assertFalse(fresh.content.contains(oldText)); assertTrue(fresh.content.contains(FACT))
                challenges["changed_original_refresh"] = s.posts.size-afterConfig
            } finally {
                archive.updateConversation(source)
            }
            val old = requireNotNull(atoms.getAtom(lib,snapshots.last().atom.id))
            val beforeTombstone = s.posts.size
            try {
                atoms.upsert(old.copy(state=MemoryAtomState.TOMBSTONED))
                val text = decisionText()
                assertFalse(text.contains(old.statement)); assertTrue(text.contains(FACT))
                assertEquals(beforeTombstone,s.posts.size)
                challenges["tombstone_disclosure"] = s.posts.size-beforeTombstone
            } finally { atoms.upsert(old) }
            for (x in originals) assertEquals(x.currentMessages,requireNotNull(archive.getConversationById(x.id)).currentMessages)
            val charges = meter.load().charges.filter { it.roundId == round }
            assertEquals(s.posts.size-1,charges.size)
            assertTrue(charges.all { !it.unresolved && it.counted == 370L })
        }
        try {
            // Install the locked transport before selecting its synthetic account in real settings.
            manager.registerProvider("openai", OpenAIProvider(s.client,ctx))
            scopedReviewsAndDecision(); driveNight(); freshChatAndReuse(); verifyPreservationAndAccounting()
            challengeChangedInputs()
            passed = true; mark("completed")
        } finally {
            try {
                val charges = meter.load().charges.filter { it.roundId == round }
                val cursor = AtomQueue.read(ctx,actor,window)
                val roomRows = atoms.getAtoms(lib)
                val out = buildJsonObject {
                    put("journeyPosts",journeyPosts); put("nextIdleWorkerDeferred",queuedForLater)
                    put("independentChallengePosts",buildJsonObject { challenges.forEach { (label,count) -> put(label,count) } })
                    put("proofAudit", JsonObject(proofAudit)); put("passed",passed); put("phase",phase); put("wirePosts",s.posts.size)
                    put("postOrder",JsonArray(s.posts.map(::JsonPrimitive)))
                    put("phaseStartPostCounts",buildJsonObject { phasePosts.forEach { (k,v) -> put(k,v) } })
                    put("cursorStatus",cursor.status); put("sourcePosition",cursor.position)
                    put("nightClosed",NightDreamSchedule.completed(ctx,window) != null)
                    put("roomStatements",JsonArray(roomRows.map { JsonPrimitive(it.statement) }))
                    put("nightDriftRows",s.driftRows.size); put("nightDriftDistinctRows",s.driftRows.toSet().size)
                    put("nightDriftKeptReceipts",cursor.nightDriftStamps.orEmpty().size)
                    put("providerSawFactInFreshChat",chatContainsFact)
                    put("memoryReceipts",charges.size); put("estimatedMicroCny",charges.sumOf { it.counted ?: 0L })
                    put("priceMeaning","synthetic configured price, not a real bill")
                    put("receiptStages",JsonArray(charges.map { JsonPrimitive(it.stage + ":" + it.status) }))
                    put("serverError",s.errors.peek()?.message.orEmpty())
                }
                evidence.writeText(out.toString()); println(out)
                wmgr.cancelUniqueWork("idle-atoms/$window").await()
                for (r in reviews) wmgr.cancelUniqueWork(r.name).await()
            } finally {
                try { store.update { prior }; meter.configure { limits } } finally {
                    manager.registerProvider("openai", previousOpenAI); s.close()
                }
            }
        }
    }
}

/** Loopback distinguishes the actual outbound request shape; unknown requests fail the test. */
private class NightServer : AutoCloseable {
    private val listener = ServerSocket(0,16,InetAddress.getByName("127.0.0.1"))
    val model = Model(modelId="nightly-synthetic-" + UUID.randomUUID(),contextLength=65536,
        maxOutputTokens=16384, abilities=listOf(ModelAbility.TOOL))
    // The production hard-cap gate recognizes known contracts only. Exercise its actual
    // DeepSeek chat-completions serializer, NOT a production exemption for localhost.
    // No upstream access: every socket destination is the local listener, and the
    // independent local server below rejects missing or excessive memory response caps.
    val provider = ProviderSetting.OpenAI(name="Simulated DeepSeek contract (loopback)",models=listOf(model),
        apiKey="synthetic",baseUrl="https://api.deepseek.com/v1")
    val client = OkHttpClient.Builder()
        .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .dns(Dns { host ->
            if (host != "127.0.0.1") throw java.net.UnknownHostException("No external DNS allowed in fixture")
            listOf(InetAddress.getByName("127.0.0.1"))
        }).addInterceptor { chain ->
            val req=chain.request()
            require(req.method=="POST" && req.url.toString()=="https://api.deepseek.com/v1/chat/completions" &&
                req.header("Authorization")=="Bearer synthetic") { "Unexpected fixture route" }
            chain.proceed(req.newBuilder().url("http://127.0.0.1:" + listener.localPort + "/v1/chat/completions").build())
        }.build()
    val posts = ConcurrentLinkedQueue<String>()
    val driftRows = ConcurrentLinkedQueue<String>()
    val ledgerCaps = ConcurrentLinkedQueue<Int>()
    val errors = ConcurrentLinkedQueue<Throwable>()
    val reviewGate = CountDownLatch(2)
    @Volatile var chatSawFact = false
    @Volatile var afterNextTotal: (() -> Unit)? = null
    @Volatile var afterFirstDrift: (() -> Unit)? = null
    private fun readLine(input: java.io.BufferedInputStream) = buildString {
        while (true) { val c=input.read(); require(c>=0 && length<8192); if(c==10) break; if(c!=13) append(c.toChar()) }
    }
    private fun one(socket:java.net.Socket) {
        socket.soTimeout=20_000
        val input=socket.getInputStream().buffered()
        check(readLine(input).startsWith("POST /v1/chat/completions "))
        val headers=generateSequence { readLine(input).takeIf { it.isNotEmpty() } }
            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val bytes=ByteArray(headers.getValue("content-length").toInt().also { require(it in 1..4_000_000) })
        DataInputStream(input).readFully(bytes)
        val body=Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        val messages=body.getValue("messages").jsonArray.map { it.jsonObject }
        val user=messages.last { it["role"]?.jsonPrimitive?.content=="user" }.getValue("content")
        val text=if(user is JsonPrimitive) user.content else user.jsonArray.joinToString("\n") { it.jsonObject["text"]?.jsonPrimitive?.content.orEmpty() }
        val json=runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        var call: JsonObject?=null
        val answer: String = when {
            json?.containsKey("stars")==true -> {
                posts.add("scoped_review"); reviewGate.countDown()
                check(reviewGate.await(45,TimeUnit.SECONDS)) { "Disjoint review did not overlap at HTTP boundary" }
                val stars=json.getValue("stars").jsonArray
                buildJsonObject {
                    put("changes",JsonArray(emptyList()))
                    put("ledger",JsonArray(stars.map { it.jsonObject.getValue("n") }))
                    put("kept",buildJsonArray { stars.forEach { row -> add(buildJsonObject {
                        put("n",row.jsonObject.getValue("n")); put("reason","independent")
                    }) } })
                }.toString()
            }
            json?.containsKey("entries")==true -> {
                val name=json["name"]?.jsonPrimitive?.content
                posts.add("ledger/" + name); ledgerCaps.add(body.getValue("max_tokens").jsonPrimitive.int)
                if (name == "长期记忆总账本") {
                    val callback = afterNextTotal; afterNextTotal = null; callback?.invoke()
                }
                buildJsonObject { put("keep",JsonArray(json.getValue("entries").jsonArray.map { it.jsonObject.getValue("n") })) }.toString()
            }
            json?.containsKey("checks")==true -> {
                posts.add("verification")
                buildJsonObject { put("checks",buildJsonArray { json.getValue("checks").jsonArray.forEach { c ->
                    add(buildJsonObject { put("id",c.jsonObject.getValue("id"))
                        for (key in listOf("supported","subject","polarity","time","conditions","independent")) put(key,true) })
                } }) }.toString()
            }
            json?.containsKey("messages")==true -> {
                posts.add("extraction")
                val line=json.getValue("messages").jsonArray.map { it.jsonObject }.single { it["text"]?.jsonPrimitive?.content == RAW }
                buildJsonObject {
                    put("summary",""); put("quotes",buildJsonArray { add(buildJsonObject {
                        put("n",line.getValue("n")); put("quote",RAW); put("interpretation",FACT)
                        put("topic","约定"); put("confidence",0.99)
                    }) })
                }.toString()
            }
            text.contains("只返回紧凑 JSON") -> {
                posts.add("dream_drift")
                check((body["tools"] as? JsonArray)?.isNotEmpty() != true)
                val rows = Regex("""(?m)^([a-f0-9-]{36}) galaxy=[^\n]*? n=(\d+) [^\n]*""").findAll(text).toList()
                check(rows.isNotEmpty())
                val target = Regex("""(?m)^g=(\d+) [a-f0-9-]{36} 日常约定(?: |$)""").find(text)
                    ?.groupValues?.get(1)?.toInt() ?: error("Missing nightly target")
                val dispositions = rows.map { row ->
                    driftRows.add(row.groupValues[1])
                    JsonArray(listOf(JsonPrimitive(row.groupValues[2].toInt()),
                        JsonPrimitive(if (row.value.contains(FACT)) target else 0)))
                }
                val callback = afterFirstDrift; afterFirstDrift = null; callback?.invoke()
                buildJsonObject { put("a", JsonArray(dispositions)) }.toString()
            }
            text.contains("空闲做梦") && messages.any { it["role"]?.jsonPrimitive?.content=="tool" } -> {
                posts.add("dream_ack"); "本轮只归类了见面约定。"
            }
            text.contains("空闲做梦") -> {
                posts.add("dream_assignment")
                val atom=text.lineSequence().single { it.contains("drifting=true") && it.contains(FACT) }.substringBefore(" ").trim()
                val target=text.lineSequence().first { it.trim().split(Regex("\\s+")).getOrNull(1) == "日常约定" }.trim().substringBefore(" ")
                check(body["tools"]?.jsonArray?.any { it.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content=="memory_galaxy_assign" }==true)
                val args=buildJsonObject { put("atom_id",atom); put("mode","add")
                    put("galaxy_ids",JsonArray(listOf(JsonPrimitive(target)))); put("reason","Explicit fixture meeting agreement") }
                call=buildJsonObject { put("type","function"); put("id","call_1")
                    put("function",buildJsonObject { put("name","memory_galaxy_assign"); put("arguments",args.toString()) }) }
                ""
            }
            text.contains(CUE) -> {
                posts.add("chat")
                chatSawFact=messages.any { it["content"].toString().contains(FACT) }
                if(chatSawFact) ANSWER else "缺少地点约定"
            }
            else -> { posts.add("unexpected"); error("Unexpected local HTTP shape: " + text.take(240)) }
        }
        val wire=buildJsonObject {
            put("id","fixture-" + UUID.randomUUID()); put("object","chat.completion"); put("created",1)
            put("model",model.modelId)
            put("choices",buildJsonArray { add(buildJsonObject {
                put("index",0); put("message",buildJsonObject {
                    put("role","assistant"); put("content",answer); call?.let { put("tool_calls",JsonArray(listOf(it))) }
                }); put("finish_reason",if(call!=null) "tool_calls" else "stop")
            }) })
            put("usage",buildJsonObject { put("prompt_tokens",300); put("completion_tokens",40); put("total_tokens",340)
                put("prompt_tokens_details",buildJsonObject { put("cached_tokens",20) }) })
        }.toString().toByteArray()
        if (!text.contains(CUE)) {
            val cap = requireNotNull(body["max_tokens"]?.jsonPrimitive?.intOrNull) { "Memory request omitted max_tokens" }
            val responseContentBytes = (answer + (call?.toString() ?: "")).toByteArray().size
            // Byte-length upper bound is deliberately conservative for this fixed fixture.
            require(cap in 1..16384 && maxOf(40,responseContentBytes) <= cap) { "Response exceeds caller cap: $cap" }
        }
        socket.getOutputStream().apply {
            write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + wire.size +
                "\r\nConnection: close\r\n\r\n").toByteArray()); write(wire); flush()
        }
    }
    private val acceptor=thread(isDaemon=true,name="first-night-loopback") {
        try { while(!listener.isClosed) { val sock=listener.accept()
            thread(isDaemon=true) { try { sock.use { one(it) } } catch(t:Throwable) { if(!listener.isClosed) errors.add(t) } }
        } } catch(t:java.io.IOException) { if(!listener.isClosed) errors.add(t) }
    }
    override fun close() { listener.close(); acceptor.join(1000) }
}
