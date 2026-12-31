package me.rerere.rikkahub.data.memory

import android.database.Cursor
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.buildMemoryConsolidationAtomTools
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.data.memory.universe.events.EventWatermarkStore
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP6Test {
    private lateinit var db: AppDatabase
    private lateinit var atoms: AtomicMemoryRepository
    private lateinit var galaxyService: MemoryGalaxyService
    private lateinit var watermarks: FakeWatermarks
    private lateinit var runner: EventRunner
    private var now = NOW
    private val library = "test:universe-p6"

    @Before
    fun setUp() {
        db =
            Room.inMemoryDatabaseBuilder(
                InstrumentationRegistry.getInstrumentation().targetContext,
                AppDatabase::class.java,
            ).allowMainThreadQueries().build()
        atoms = AtomicMemoryRepository(db.memoryAtomDao(), db.objectReferenceDao()) { now }
        galaxyService = MemoryGalaxyService(db, clock = { now })
        watermarks = FakeWatermarks()
        runner =
            EventRunner(
                database = db,
                atoms = atoms,
                galaxyService = galaxyService,
                watermarks = watermarks,
                clock = { now },
            )
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun p6_runnerPersistsOnceAdvancesWatermarkAndOnlyAddsLaterSources() = runBlocking<Unit> {
        val first =
            atom(
                id = "p6-first",
                createdAt = now - 1_000L,
                updatedAt = now - 1_000L,
                statement = "first event source",
            )
        atoms.upsert(first)

        val firstRun = runner.run(library)
        assertEquals(1, eventIds(UniverseEventKind.IGNITE).size)
        assertEquals("ignite:p6-first", eventIds(UniverseEventKind.IGNITE).single())
        assertEquals(first.createdAt, firstRun.watermarkAfter)

        val secondRun = runner.run(library)
        assertEquals(0, secondRun.inserted)
        assertEquals(1, eventIds(UniverseEventKind.IGNITE).size)
        assertEquals(firstRun.watermarkAfter, secondRun.watermarkAfter)

        now += 2_000L
        val later =
            atom(
                id = "p6-later",
                createdAt = now,
                updatedAt = now,
                statement = "later event source",
            )
        atoms.upsert(later)
        val thirdRun = runner.run(library)

        assertEquals(1, thirdRun.inserted)
        assertEquals(
            setOf("ignite:p6-first", "ignite:p6-later"),
            eventIds(UniverseEventKind.IGNITE).toSet(),
        )
        assertEquals(later.createdAt, thirdRun.watermarkAfter)
        assertEquals(later.createdAt, watermarks.values[library])
    }

    @Test
    fun p6_rebuildOnlyTouchesEventTableAndWatermarkAndMarksEveryEventSeen() = runBlocking<Unit> {
        val atom =
            atom(
                id = "p6-isolation-atom",
                createdAt = now - DAY_MS,
                updatedAt = now - DAY_MS,
                statement = "rebuild isolation atom",
            )
        atoms.upsert(atom)
        galaxyService.create(
            library = library,
            actor = UniverseActor.User,
            name = "Isolation galaxy",
            atomIds = listOf(atom.id),
            reason = "p6 fixture",
            id = "p6-isolation-galaxy",
        )
        db.memoryUniverseDao().upsertProposal(
            MemoryGalaxyProposalEntity(
                id = "p6-proposal",
                memoryId = library,
                kind = "CAPTURE",
                status = "PENDING",
                fingerprint = "p6-isolation",
                payloadJson = "{}",
                basisJson = "{}",
                score = 0.8,
                runsObserved = 1,
                firstSeenAt = now - DAY_MS,
                lastSeenAt = now - DAY_MS,
                createdAt = now - DAY_MS,
                updatedAt = now - DAY_MS,
            )
        )
        db.memoryAtomDao().insertTrace(
            MemoryRecallTraceEntity(
                id = "p6-isolation-trace",
                memoryId = library,
                query = "isolation",
                createdAt = now - 500L,
                tokenBudget = 1_000,
                injectedContent = "",
                injectedTokens = 0,
                destination = "CHAT",
                mode = "ACTIVE_RECALL",
            )
        )
        db.memoryAtomDao().insertCandidates(
            listOf(
                candidate(
                    traceId = "p6-isolation-trace",
                    atomId = atom.id,
                    state = "ACTIVE",
                    lexical = 1.0,
                    relation = 0.0,
                )
            )
        )

        runner.run(library)
        assertTrue(allEvents().isNotEmpty())

        val protected =
            listOf(
                "memory_atom",
                "memory_galaxy",
                "memory_galaxy_membership",
                "memory_galaxy_proposal",
                "memory_recall_trace",
                "memory_recall_candidate",
                "memory_galaxy_change",
            ).associateWith(::snapshotTable)

        runner.rebuild(library)

        protected.forEach { (table, before) ->
            assertEquals("rebuild changed protected table $table", before, snapshotTable(table))
        }
        val rebuilt = allEvents()
        assertTrue(rebuilt.isNotEmpty())
        assertTrue(rebuilt.all { it.seenAt != null })
        assertNotNull(watermarks.values[library])
    }

    @Test
    fun p6_realActiveRecallWritesRecallFirstThenRunnerCreatesComet() = runBlocking<Unit> {
        val dormant =
            atom(
                id = "p6-comet",
                createdAt = now - 130L * DAY_MS,
                updatedAt = now - 130L * DAY_MS,
                statement = COMET_CUE,
                state = MemoryAtomState.DORMANT,
                activation = 0.45,
            )
        atoms.upsert(dormant)

        val recall =
            atoms.activeRecall(
                memoryId = library,
                query = COMET_CUE,
                tokenBudget = 4_000,
                destination = "P6_REAL_CHAT",
            )
        val selected = recall.candidates.single { it.atom.id == dormant.id }
        assertTrue(selected.injected)
        assertEquals(MemoryAtomState.DORMANT, selected.stateAtSelection)
        assertTrue(eventIds(UniverseEventKind.COMET).isEmpty())

        runner.run(library)

        assertEquals(
            listOf("comet:${recall.traceId}:${dormant.id}"),
            eventIds(UniverseEventKind.COMET),
        )
        val comet = allEvents().single { it.kind == UniverseEventKind.COMET.name }
        assertEquals("TRACE", comet.sourceKind)
        assertEquals(recall.traceId, comet.sourceId)
    }

    @Test
    fun p6_r9HistoricalInspectorRowsNeverProjectButEquivalentRealRecallDoes() = runBlocking<Unit> {
        val a =
            atom(
                id = "p6-r9-a",
                createdAt = now - 100L * DAY_MS,
                updatedAt = now - 100L * DAY_MS,
                statement = "relation-only target",
                relations = listOf("p6-r9-b"),
                state = MemoryAtomState.DORMANT,
            )
        val b =
            atom(
                id = "p6-r9-b",
                createdAt = now - 100L * DAY_MS,
                updatedAt = now - 100L * DAY_MS,
                statement = "direct anchor",
            )
        atoms.upsert(a)
        atoms.upsert(b)

        insertRecallFixture(
            prefix = "inspector",
            destination = "RECALL_INSPECTOR",
            atomA = a.id,
            atomB = b.id,
        )
        runner.run(library)
        assertEquals(
            0,
            allEvents().count {
                it.kind in
                    setOf(
                        UniverseEventKind.COMET.name,
                        UniverseEventKind.LENS.name,
                        UniverseEventKind.FLARE.name,
                    )
            },
        )

        insertRecallFixture(
            prefix = "real",
            destination = "CHAT",
            atomA = a.id,
            atomB = b.id,
        )
        runner.run(library)

        assertEquals(1, eventIds(UniverseEventKind.COMET).size)
        assertEquals(1, eventIds(UniverseEventKind.LENS).size)
        assertEquals(1, eventIds(UniverseEventKind.FLARE).size)
        assertTrue(
            allEvents()
                .filter {
                    it.kind in
                        setOf(
                            UniverseEventKind.COMET.name,
                            UniverseEventKind.LENS.name,
                            UniverseEventKind.FLARE.name,
                        )
                }
                .none { it.sourceId.startsWith("inspector") }
        )
    }

    @Test
    fun p6_backgroundConsolidationCreateAndUpdateWriteMinimalAssistantAudit() = runBlocking<Unit> {
        val createMessage = "message-create"
        val updateMessage = "message-update"
        val tools =
            buildMemoryConsolidationAtomTools(
                repository = atoms,
                memoryId = library,
                chatSourcesByMessageId =
                mapOf(
                    createMessage to AtomicMemoryRepository.chatSourceRef("conversation-p6", createMessage),
                    updateMessage to AtomicMemoryRepository.chatSourceRef("conversation-p6", updateMessage),
                ),
                actorByMessageId =
                mapOf(
                    createMessage to "assistant:p6",
                    updateMessage to "assistant:p6",
                ),
                database = db,
            )
        val write = tools.single { it.name == "memory_atom_consolidate" }
        val schema = write.parameters() as InputSchema.Obj
        val statementHelp = schema.properties.getValue("statement").jsonObject
            .getValue("description").jsonPrimitive.content
        assertTrue(statementHelp.contains("standalone durable fact"))
        assertTrue(statementHelp.contains("paraphrase unless exact wording itself matters"))
        assertTrue(statementHelp.contains("original evidence is linked separately"))

        val createdOutput =
            write.execute(
                buildJsonObject {
                    put("source_message_id", createMessage)
                    put("statement", "durable consolidation fact")
                }
            ).single() as UIMessagePart.Text
        val atomId =
            Json.parseToJsonElement(createdOutput.text)
                .jsonObject
                .getValue("atom_id")
                .jsonPrimitive
                .content

        write.execute(
            buildJsonObject {
                put("atom_id", atomId)
                put("source_message_id", updateMessage)
                put("statement", "updated durable consolidation fact")
            }
        )

        val audits =
            db.daddyHomeDao().atomEventAudits(
                memoryId = library,
                fromInclusive = 0L,
                throughInclusive = Long.MAX_VALUE,
                limit = 100,
                offset = 0,
            )
        val createAudit = audits.single { it.action == "memory_atom_consolidate_create" }
        val updateAudit = audits.single { it.action == "memory_atom_consolidate_update" }

        assertEquals("assistant:p6", createAudit.actorId)
        assertEquals("assistant:p6", updateAudit.actorId)
        assertEquals("BACKGROUND_CONSOLIDATION", createAudit.executionSource)
        assertEquals("BACKGROUND_CONSOLIDATION", updateAudit.executionSource)
        assertEquals(atomId, createAudit.targetRef)
        assertEquals(atomId, updateAudit.targetRef)
        assertTrue(requireNotNull(createAudit.detail).contains(createMessage))
        assertTrue(requireNotNull(updateAudit.detail).contains(updateMessage))
        assertTrue(requireNotNull(createAudit.detail).contains("conversation-p6"))
        assertTrue(!requireNotNull(createAudit.detail).contains("durable consolidation fact"))
        assertEquals("updated durable consolidation fact", requireNotNull(atoms.getAtom(library, atomId)).statement)
    }

    @Test
    fun consolidationBindsMultipleEvidenceTurnsAndRevocationScrubsDependentSummary() = runBlocking<Unit> {
        val primary = "turn-a"
        val context = "turn-b"
        val correction = "turn-c"
        val foreign = "other-actor"
        val ids = listOf(primary, context, correction, foreign)
        val refs = ids.associateWith { AtomicMemoryRepository.chatSourceRef("window", it) }
        val tool = buildMemoryConsolidationAtomTools(
            atoms, library, refs, ids.associateWith { if (it == foreign) "other" else "owner" }, db
        ).single { it.name == "memory_atom_consolidate" }
        val output = tool.execute(buildJsonObject {
            put("source_message_id", primary)
            put("source_message_ids", JsonArray(listOf(JsonPrimitive(context))))
            put("statement", "A plan described across two messages")
        }).single() as UIMessagePart.Text
        val id = Json.parseToJsonElement(output.text).jsonObject.getValue("atom_id").jsonPrimitive.content
        assertEquals(setOf(refs.getValue(primary), refs.getValue(context)),
            atoms.sourcesOf(library, id).map { it.second }.toSet())
        val before = atoms.getAtom(library, id)
        assertTrue(runCatching { tool.execute(buildJsonObject {
            put("atom_id", id)
            put("source_message_id", primary)
            put("source_message_ids", JsonArray(listOf(JsonPrimitive(foreign))))
            put("statement", "Invalid mixed actor")
        }) }.isFailure)
        assertEquals(before, atoms.getAtom(library, id))
        tool.execute(buildJsonObject {
            put("atom_id", id)
            put("source_message_id", correction)
            put("statement", "Updated plan across the evidence")
        })
        assertEquals(setOf(refs.getValue(primary), refs.getValue(context), refs.getValue(correction)),
            atoms.sourcesOf(library, id).map { it.second }.toSet())
        atoms.invalidateChatMessage("window", context)
        val revoked = requireNotNull(atoms.getAtom(library, id))
        assertEquals(MemoryAtomState.TOMBSTONED, revoked.state)
        assertTrue(!revoked.statement.contains("Updated plan"))
        assertEquals(setOf(refs.getValue(primary), refs.getValue(correction)),
            atoms.sourcesOf(library, id).map { it.second }.toSet())
    }

    @Test
    fun p6_eventRunnerLeavesP5ProposalAtomAndGalaxyFactsUnchanged() = runBlocking<Unit> {
        val atom =
            atom(
                id = "p6-p5-coexist",
                createdAt = now - HOUR_MS,
                updatedAt = now - HOUR_MS,
                statement = "p5 coexistence atom",
            )
        atoms.upsert(atom)
        galaxyService.create(
            library = library,
            actor = UniverseActor.User,
            name = "P5 coexistence",
            atomIds = listOf(atom.id),
            reason = "p6 coexistence fixture",
            id = "p6-p5-galaxy",
        )
        db.memoryUniverseDao().upsertProposal(
            MemoryGalaxyProposalEntity(
                id = "p6-p5-proposal",
                memoryId = library,
                kind = "BIRTH",
                status = "PENDING",
                fingerprint = "p6-p5-coexist",
                payloadJson = "{}",
                basisJson = "{}",
                score = 0.9,
                runsObserved = 2,
                firstSeenAt = now - DAY_MS,
                lastSeenAt = now - HOUR_MS,
                createdAt = now - DAY_MS,
                updatedAt = now - HOUR_MS,
            )
        )
        val beforeAtoms = snapshotTable("memory_atom")
        val beforeGalaxies = snapshotTable("memory_galaxy")
        val beforeMemberships = snapshotTable("memory_galaxy_membership")
        val beforeProposals = snapshotTable("memory_galaxy_proposal")

        runner.run(library)

        assertEquals(beforeAtoms, snapshotTable("memory_atom"))
        assertEquals(beforeGalaxies, snapshotTable("memory_galaxy"))
        assertEquals(beforeMemberships, snapshotTable("memory_galaxy_membership"))
        assertEquals(beforeProposals, snapshotTable("memory_galaxy_proposal"))
    }

    private suspend fun insertRecallFixture(
        prefix: String,
        destination: String,
        atomA: String,
        atomB: String,
    ) {
        repeat(4) { index ->
            val traceId = "$prefix-$index"
            db.memoryAtomDao().insertTrace(
                MemoryRecallTraceEntity(
                    id = traceId,
                    memoryId = library,
                    query = "direct anchor",
                    createdAt = now - index * HOUR_MS,
                    tokenBudget = 2_000,
                    injectedContent = "",
                    injectedTokens = 0,
                    destination = destination,
                    mode = "ACTIVE_RECALL",
                )
            )
            val rows =
                if (index == 0) {
                    listOf(
                        candidate(
                            traceId = traceId,
                            atomId = atomA,
                            state = "DORMANT",
                            lexical = 0.0,
                            relation = 0.85,
                        ),
                        candidate(
                            traceId = traceId,
                            atomId = atomB,
                            state = "ACTIVE",
                            lexical = 1.0,
                            relation = 0.0,
                        ),
                    )
                } else {
                    listOf(
                        candidate(
                            traceId = traceId,
                            atomId = atomB,
                            state = "ACTIVE",
                            lexical = 1.0,
                            relation = 0.0,
                        )
                    )
                }
            db.memoryAtomDao().insertCandidates(rows)
        }
    }

    private fun candidate(
        traceId: String,
        atomId: String,
        state: String,
        lexical: Double,
        relation: Double,
    ) =
        MemoryRecallCandidateEntity(
            traceId = traceId,
            atomId = atomId,
            rank = 0,
            statement = "fixture",
            totalScore = lexical + relation,
            lexicalScore = lexical,
            activationScore = 1.0,
            importanceScore = 0.0,
            injected = true,
            tokenCost = 1,
            stateAtSelection = state,
            relationScore = relation,
        )

    private fun atom(
        id: String,
        createdAt: Long,
        updatedAt: Long,
        statement: String,
        relations: List<String> = emptyList(),
        state: MemoryAtomState = MemoryAtomState.ACTIVE,
        activation: Double = 1.0,
    ) =
        MemoryAtom(
            id = id,
            memoryId = library,
            statement = statement,
            relations = relations,
            state = state,
            activation = activation,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )

    private suspend fun eventIds(kind: UniverseEventKind): List<String> =
        allEvents().filter { it.kind == kind.name }.map { it.id }.sorted()

    private suspend fun allEvents() =
        db.memoryUniverseDao().events(
            memoryId = library,
            through = Long.MAX_VALUE,
            limit = 1_000,
            offset = 0,
        )

    private fun snapshotTable(table: String): List<List<String>> =
        db.openHelper.writableDatabase
            .query("SELECT * FROM $table ORDER BY rowid")
            .use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            cursor.columnNames.indices.map { column ->
                                cursor.cell(column)
                            }
                        )
                    }
                }
            }

    private fun Cursor.cell(column: Int): String =
        when (getType(column)) {
            Cursor.FIELD_TYPE_NULL -> "<NULL>"
            Cursor.FIELD_TYPE_INTEGER -> getLong(column).toString()
            Cursor.FIELD_TYPE_FLOAT -> getDouble(column).toString()
            Cursor.FIELD_TYPE_BLOB -> getBlob(column).joinToString("") { "%02x".format(it) }
            else -> getString(column)
        }

    private class FakeWatermarks : EventWatermarkStore {
        val values = mutableMapOf<String, Long>()

        override suspend fun get(memoryId: String, defaultValue: Long): Long =
            values[memoryId] ?: defaultValue

        override suspend fun set(memoryId: String, value: Long) {
            values[memoryId] = value
        }
    }

    companion object {
        private const val HOUR_MS = 60L * 60 * 1000
        private const val DAY_MS = 24L * HOUR_MS
        private const val NOW = 1_800_000_000_000L
        private const val COMET_CUE = "dormant comet exact cue"
    }
}
