package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.buildSharedStateTools
import me.rerere.rikkahub.data.ai.tools.toolDirectoryTool
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import org.junit.Assert.assertFalse
import me.rerere.rikkahub.data.db.entity.SharedStateKinds
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.SharedStateRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedStateDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var dao: SharedStateDAO
    private lateinit var repository: SharedStateRepository
    private val aire = Assistant(name = "Aire")
    private val actor = aire.id.toString()
    private var bound: String? = actor

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = database.sharedStateDao()
        repository = SharedStateRepository(dao) { bound }
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun moodAndMomentStayIndependentButShareOneDuration() = runBlocking {
        val initial = repository.update(
            actorId = INFOSET_USER_ACTOR_ID,
            actorLabel = "隐",
            mood = "困困",
            moodPresetKey = "sleepy",
            moodIntensity = 0.7,
            moment = "窝在床上",
            durationMs = 60_000,
            source = "TEST",
            now = 1_000,
        )
        assertEquals("困困", initial.mood?.value)
        assertEquals("窝在床上", initial.moment?.value)
        assertEquals(61_000L, initial.mood?.expectedEndAt)
        assertEquals(61_000L, initial.moment?.expectedEndAt)

        val originalMomentId = initial.moment!!.id

        val changedMood = repository.update(
            actorId = INFOSET_USER_ACTOR_ID,
            actorLabel = "隐",
            mood = "开心",
            durationMs = 120_000,
            source = "TEST",
            now = 10_000,
        )
        assertEquals("开心", changedMood.mood?.value)
        assertEquals("窝在床上", changedMood.moment?.value)
        assertEquals(originalMomentId, changedMood.moment?.id)
        assertEquals(130_000L, changedMood.mood?.expectedEndAt)
        assertEquals(130_000L, changedMood.moment?.expectedEndAt)

        val history = dao.observeHistory(INFOSET_USER_ACTOR_ID).first()
        assertEquals(3, history.size)
        assertEquals(2, history.count { it.kind == SharedStateKinds.MOOD })
        assertEquals(1, history.count { it.kind == SharedStateKinds.MOMENT })
        assertEquals(10_000L, history.single { it.value == "困困" }.endedAt)
    }

    @Test
    fun deleteHistoryIsScopedToOwningActor() = runBlocking {
        repository.update(
            actorId = "assistant:aire",
            actorLabel = "Aire",
            mood = "专注",
            durationMs = 60_000,
            source = "TEST",
            now = 1_000,
        )
        repository.update(
            actorId = "assistant:other",
            actorLabel = "Other",
            mood = "安静",
            durationMs = 60_000,
            source = "TEST",
            now = 1_000,
        )

        val aireId = dao.observeHistory("assistant:aire").first().single().id
        val otherId = dao.observeHistory("assistant:other").first().single().id

        assertTrue(repository.deleteHistory("assistant:aire", aireId))
        assertTrue(dao.observeHistory("assistant:aire").first().isEmpty())
        assertTrue(runCatching { repository.deleteHistory("assistant:aire", otherId) }.isFailure)
        assertEquals(otherId, dao.observeHistory("assistant:other").first().single().id)
    }

    @Test
    fun previousDurationBecomesNextDefaultAndExpiryClearsCurrentView() = runBlocking {
        repository.update(
            actorId = "assistant:aire",
            actorLabel = "Aire",
            moment = "在整理房间",
            durationMs = 30_000,
            source = "TEST",
            now = 1_000,
        )

        val updated = repository.update(
            actorId = "assistant:aire",
            actorLabel = "Aire",
            mood = "专注",
            source = "TEST",
            now = 5_000,
        )
        assertEquals(30_000L, updated.defaultDurationMs)
        assertEquals(35_000L, updated.mood?.expectedEndAt)
        assertEquals(35_000L, updated.moment?.expectedEndAt)

        assertNull(repository.snapshot("assistant:aire", now = 35_001).mood)
        assertNull(repository.snapshot("assistant:aire", now = 35_001).moment)

        val history = dao.observeHistory("assistant:aire").first()
        assertTrue(history.all { it.expectedEndAt == 35_000L || it.endedAt == 5_000L })
    }

    @Test
    fun aSuccessfulReceiptOnlyConsumesTheValuesThatWereActuallySent() = runBlocking {
        val initial = repository.update(
            INFOSET_USER_ACTOR_ID, "隐", mood = "想摸鱼", moment = "(･∞･ﾐэ )Э豹豹豹豹豹…",
            source = "USER_UI", sourceRef = "private-ref", durationMs = 60_000, now = 1_000,
        )
        val attempted = repository.forAssistant(actor, 1_001)
        val batch = checkNotNull(attempted.delivery)
        assertTrue("想摸鱼" in attempted.context && "(･∞･ﾐэ )Э豹豹豹豹豹…" in attempted.context)
        assertFalse("private-ref" in attempted.context || "private-ref" in attempted.current)
        assertTrue(initial.mood!!.id in batch.ids)
        assertEquals(2, batch.ids.size)
        val reopened = SharedStateRepository(dao) { bound }
        val retry = checkNotNull(reopened.forAssistant(actor, 1_002).delivery)
        assertEquals(batch.ids, retry.ids)
        assertTrue(batch.batchId != retry.batchId)
        reopened.delivered(retry, 1_003)
        assertEquals("DELIVERED", dao.notice(initial.moment!!.id)?.status)
        reopened.acknowledge(batch, "wrong batch", 1_004)
        assertTrue(reopened.forAssistant(actor, 1_004).delivery != null)
        val next = reopened.update(
            INFOSET_USER_ACTOR_ID, "隐", mood = "专心", durationMs = 10_000, source = "USER_UI", now = 2_000,
        )
        reopened.acknowledge(retry, "accepted-response", 2_001)
        val pending = reopened.forAssistant(actor, 2_002)
        assertEquals(listOf(next.mood!!.id), pending.delivery?.ids)
        assertTrue("专心" in pending.context)
        assertFalse("想摸鱼" in pending.context || "豹" in pending.context)
        val moment = Json.parseToJsonElement(pending.current).jsonArray.single {
            it.jsonObject["kind"] == JsonPrimitive("MOMENT")
        }.jsonObject
        assertEquals(JsonPrimitive(1_000), moment["startedAt"])
        assertEquals(JsonPrimitive(12_000), moment["expectedEndAt"])
        val last = checkNotNull(pending.delivery)
        reopened.delivered(last, 2_003)
        reopened.acknowledge(last, "answer", 2_004)
        val seen = reopened.forAssistant(actor, 2_005)
        assertNull(seen.delivery)
        assertTrue(seen.context.isEmpty() && "豹" in seen.current && "专心" in seen.current)
        assertEquals("[]", reopened.forAssistant(actor, 12_000).current)
    }

    @Test
    fun foldedUpdatesKeepHistoryAndCannotTransferToAnotherAssistant() = runBlocking {
        repeat(3) { index ->
            repository.update(INFOSET_USER_ACTOR_ID, "隐", mood = "test-$index",
                source = "USER_UI", durationMs = 30_000, now = 1_000L + index)
        }
        val view = repository.forAssistant(actor, 1_010)
        assertTrue("test-2" in view.context && "test-1" !in view.context)
        assertEquals(3, dao.notice(checkNotNull(view.delivery).ids.single())?.changeCount)
        assertEquals(3, dao.observeHistory(INFOSET_USER_ACTOR_ID).first().size)
        bound = null
        assertEquals("[]", repository.forAssistant(actor, 1_011).current)
        bound = "someone-else"
        assertEquals("[]", repository.forAssistant(actor, 1_012).current)
        assertEquals("[]", repository.forAssistant("someone-else", 1_013).current)
        bound = actor
        repository.end(INFOSET_USER_ACTOR_ID, SharedStateKinds.MOOD, 1_020)
        assertNull(repository.forAssistant(actor, 1_021).delivery)
        assertEquals("[]", repository.forAssistant(actor, 1_021).current)
    }

    @Test
    fun hiddenOrExcludedStatesAreNeverReadOrReplayed() = runBlocking {
        repository.update(INFOSET_USER_ACTOR_ID, "隐", mood = "old", moment = "initial",
            source = "USER_UI", durationMs = 30_000, now = 1_000)
        val pending = checkNotNull(repository.forAssistant(actor, 1_001).delivery)
        repository.update(INFOSET_USER_ACTOR_ID, "隐", mood = "private", visibleToPartner = false,
            source = "USER_UI", now = 1_010)
        repository.update(INFOSET_USER_ACTOR_ID, "隐", moment = "excluded", affectsContext = false,
            source = "USER_UI", now = 1_020)
        repository.delivered(pending, 1_021)
        val hidden = repository.forAssistant(actor, 1_022)
        assertTrue(hidden.context.isEmpty())
        assertEquals("[]", hidden.current)
        pending.ids.forEach { assertEquals("RETRACTED", dao.notice(it)?.status) }
        assertEquals("private", repository.snapshot(INFOSET_USER_ACTOR_ID, 1_022).mood?.value)
    }

    @Test
    fun directoryDiscoversAndReadsOnlyTheBoundCurrentPartner() = runBlocking {
        val home = DaddyHomeRepository(database.daddyHomeDao())
        home.grant(DaddyCapability.TOOL_EXECUTE)
        val tool = buildSharedStateTools(aire, repository, home).single()
        val directory = toolDirectoryTool(listOf(tool), Model(modelId = "fixture"))
        suspend fun call(args: JsonObject): JsonElement {
            assertFalse(directory.needsApproval(args))
            return Json.parseToJsonElement((directory.execute(args).single() as UIMessagePart.Text).text)
        }
        val search = call(buildJsonObject { put("action", "search"); put("query", "伴侣心情") })
        assertTrue(tool.name in search.toString())
        val spec = call(buildJsonObject { put("action", "describe"); put("tool_name", tool.name) }).jsonObject
        assertTrue("read_partner" in spec.getValue("parameters").toString())
        suspend fun read(override: String? = null) = call(buildJsonObject {
            put("action", "execute")
            put("tool_name", tool.name)
            put("schema_version", spec.getValue("schema_version"))
            put("arguments", buildJsonObject {
                put("action", "read_partner")
                if (override != null) put(override, "another-actor")
            })
        })
        repository.update(INFOSET_USER_ACTOR_ID, "隐", mood = "想摸鱼", source = "USER_UI", durationMs = 60_000)
        assertEquals(JsonPrimitive("想摸鱼"), read().jsonArray.single().jsonObject["value"])
        for (key in listOf("actor_id", "actorId", "id", "target")) {
            assertEquals(JsonPrimitive("INVALID_ARGUMENT"), read(key).jsonObject["code"])
        }
        bound = null
        assertTrue(read().jsonArray.isEmpty())
        bound = actor
        repository.end(INFOSET_USER_ACTOR_ID)
        assertTrue(read().jsonArray.isEmpty())
    }
}
