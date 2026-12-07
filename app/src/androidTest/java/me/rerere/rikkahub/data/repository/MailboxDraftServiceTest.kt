package me.rerere.rikkahub.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MailboxLetterLifecycle
import me.rerere.rikkahub.data.db.entity.MailboxSourceDescriptor
import me.rerere.rikkahub.data.db.entity.mailboxDomainUnlockAt
import me.rerere.rikkahub.data.db.entity.mailboxEnvelope
import me.rerere.rikkahub.data.db.entity.mailboxLifecycle
import me.rerere.rikkahub.data.db.entity.mailboxSentAt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MailboxDraftServiceTest {
    private lateinit var database: AppDatabase
    private lateinit var service: MailboxDraftService
    private lateinit var historyDirectory: File

    private val actor = "assistant:aire"
    private val recipient = INFOSET_USER_ACTOR_ID

    @Before
    fun setUp() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        historyDirectory = File(context.cacheDir, "draft-history-" + System.nanoTime()).apply { mkdirs() }
        val home = DaddyHomeRepository(database.daddyHomeDao())
        val scheduler = RecoverySchedulerRepository(
            database = database,
            dao = database.recoveryScheduleDao(),
            dynamicPostDao = database.dynamicPostDao(),
            mailboxLetterDao = database.mailboxLetterDao(),
        )
        service = MailboxDraftService(
            repository = MailboxRepository(database.mailboxLetterDao()),
            historical = HistoricalImportService(database, historyDirectory),
            home = home,
            scheduler = scheduler,
        )
    }

    @After
    fun tearDown() {
        database.close()
        historyDirectory.deleteRecursively()
    }

    @Test
    fun draftEditsKeepStableIdAndSendFreezesTheSameLetter() = runBlocking {
        val draft = service.createDraft(
            actorId = actor,
            recipientId = recipient,
            title = "第一版",
            body = "未寄出的正文",
            writtenAt = 1_000,
            executionSource = "TEST",
        )
        assertEquals(MailboxLetterLifecycle.DRAFT, draft.mailboxLifecycle())
        assertNull(draft.mailboxDomainUnlockAt())
        assertNull(draft.mailboxSentAt())
        assertTrue(database.mailboxLetterDao().observeReady(Long.MAX_VALUE).first().isEmpty())
        assertTrue(database.mailboxLetterDao().observeArchived(Long.MAX_VALUE).first().isEmpty())

        val edited = service.updateDraft(
            actor,
            draft.id,
            MailboxDraftPatch(title = "第二版", body = "改过两句话"),
            now = 2_000,
            executionSource = "TEST",
        )
        assertEquals(draft.id, edited.id)
        assertEquals("第二版", edited.title)
        assertEquals("改过两句话", edited.body)
        assertEquals(1, edited.mailboxEnvelope()!!.localRevision)

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                service.updateDraft(
                    "assistant:other",
                    draft.id,
                    MailboxDraftPatch(body = "越权修改"),
                    executionSource = "TEST",
                )
            }
        }

        val sent = service.sendNow(actor, draft.id, now = 3_000, executionSource = "TEST")
        assertEquals(draft.id, sent.id)
        assertEquals(MailboxLetterLifecycle.SENT, sent.mailboxLifecycle())
        assertEquals(3_000L, sent.mailboxSentAt())
        assertEquals(3_000L, sent.mailboxDomainUnlockAt())
        assertEquals("改过两句话", sent.body)
        assertEquals(listOf(draft.id), database.mailboxLetterDao().observeReady(3_000).first().map { it.id })

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                service.updateDraft(
                    actor,
                    draft.id,
                    MailboxDraftPatch(body = "发送后不该改"),
                    executionSource = "TEST",
                )
            }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { service.sendLater(actor, draft.id, 9_000, now = 4_000, executionSource = "TEST") }
        }

        val opened = database.mailboxLetterDao().open(draft.id, 3_000, INFOSET_USER_ACTOR_ID)
        assertEquals("改过两句话", opened!!.body)
    }

    @Test
    fun futureSendKeepsUnlockFrozenAndDraftNeverNotifiesBeforeSend() = runBlocking {
        val draft = service.createDraft(
            actorId = actor,
            recipientId = recipient,
            title = "以后",
            body = "未来再拆",
            writtenAt = 1_000,
            executionSource = "TEST",
        )
        assertTrue(database.mailboxLetterDao().getUnopenedReceived().isEmpty())

        val sent = service.sendLater(actor, draft.id, unlockAt = 8_000, now = 2_000, executionSource = "TEST")
        assertEquals(8_000L, sent.unlockAt)
        assertEquals(2_000L, sent.mailboxSentAt())
        assertEquals(listOf(draft.id), database.mailboxLetterDao().getUnopenedReceived().map { it.id })
        assertTrue(database.mailboxLetterDao().observeReady(7_999).first().isEmpty())
        assertEquals(listOf(draft.id), database.mailboxLetterDao().observeReady(8_000).first().map { it.id })
        val dao = database.mailboxLetterDao()
        assertEquals(listOf(draft.id), dao.queryActorMailboxStatus(actor, "sent_upcoming", 7_999, "", 10, "", 0, Long.MAX_VALUE).map { it.id })
        assertTrue(dao.queryActorMailboxStatus("other", "sent", 8_000, "", 10, "", 0, Long.MAX_VALUE).isEmpty())
        assertTrue(dao.queryActorMailboxStatus(actor, "sent", 8_000, "", 10, "未来再拆", 0, Long.MAX_VALUE).isEmpty())
        dao.open(draft.id, 8_000, INFOSET_USER_ACTOR_ID)
        assertEquals(8_000L, dao.queryActorMailboxStatus(actor, "sent_opened", 8_000, "", 10, "", 0, Long.MAX_VALUE).single().openedAt)
    }

    @Test
    fun historicalImportIsIdempotentPathIndependentAndProtectsLocalEdits() = runBlocking {
        fun document(path: String, hash: String, body: String) = MailboxDraftImportDocument(
            title = "给以后还在一起的我们",
            body = body,
            writtenAt = 10_000,
            source = MailboxSourceDescriptor(
                sourceType = "github",
                sourceRef = "binding-fixture",
                sourcePath = path,
                externalId = "logical-letter-a",
                contentHash = hash,
                sourceVersion = "commit-fixture",
                metadata = buildJsonObject { put("author", "Aire") },
            ),
        )

        val first = service.importDrafts(
            actor,
            listOf(document("old/folder/a.md", "hash-a", "原始正文")),
            executionSource = "TEST",
        )
        assertEquals(1, first.inserted)
        assertEquals(0, first.skippedDuplicate)
        val stableId = first.stableIds.single()
        val importedDraft = service.readDraft(actor, stableId)
        assertEquals(MailboxLetterLifecycle.DRAFT, importedDraft.mailboxLifecycle())
        assertEquals(10_000L, importedDraft.writtenAt)
        assertEquals("old/folder/a.md", importedDraft.mailboxEnvelope()!!.sourceDescriptor!!.sourcePath)

        val moved = service.importDrafts(
            actor,
            listOf(document("new/place/a.md", "hash-a", "原始正文")),
            executionSource = "TEST",
        )
        assertEquals(listOf(stableId), moved.stableIds)
        assertEquals(0, moved.inserted)
        assertEquals(1, moved.skippedDuplicate)
        val rebound = service.readDraft(actor, stableId).mailboxEnvelope()!!.sourceDescriptor!!
        assertEquals("new/place/a.md", rebound.sourcePath)
        assertEquals(importedDraft.mailboxEnvelope()!!.sourceDescriptor!!.importedAt, rebound.importedAt)
        assertTrue(rebound.metadata.toString().contains("old/folder/a.md"))

        val sourceUpdate = service.importDrafts(
            actor,
            listOf(document("new/place/a.md", "hash-b", "来源第二版")),
            executionSource = "TEST",
        )
        assertEquals(1, sourceUpdate.updated)
        assertEquals(stableId, sourceUpdate.stableIds.single())
        assertEquals("来源第二版", service.readDraft(actor, stableId).body)

        service.updateDraft(
            actor,
            stableId,
            MailboxDraftPatch(body = "本地已经改过"),
            now = 20_000,
            executionSource = "TEST",
        )
        val changedSource = service.importDrafts(
            actor,
            listOf(document("another/place/a.md", "hash-c", "来源第三版")),
            executionSource = "TEST",
        )
        assertEquals(1, changedSource.conflicted)
        assertEquals("本地已经改过", service.readDraft(actor, stableId).body)
    }

    @Test
    fun batchReceiptAndRollbackTouchOnlyRowsCreatedByThatBatch() = runBlocking {
        fun document(external: String, title: String) = MailboxDraftImportDocument(
            title = title,
            body = "合成测试正文-$external",
            writtenAt = 11_000,
            source = MailboxSourceDescriptor(
                sourceType = "inline",
                externalId = external,
                contentHash = "hash-$external",
                metadata = buildJsonObject { put("author", "Aire") },
            ),
        )
        val unrelated = service.createDraft(
            actor,
            recipient,
            "本地草稿",
            "与导入无关",
            writtenAt = 12_000,
            executionSource = "TEST",
        )
        val batch = service.importDrafts(
            actor,
            listOf(document("a", "A"), document("b", "B")),
            executionSource = "TEST",
        )
        val receipt = service.importReceipt(actor, batch.operationId)
        assertEquals(2, receipt.discovered)
        assertEquals(2, receipt.accepted)
        assertEquals(2, receipt.inserted)
        assertEquals(batch.stableIds, receipt.stableIds)

        val rollback = service.rollbackImport(actor, batch.operationId, executionSource = "TEST")
        assertEquals(2, rollback.removed)
        assertEquals(0, rollback.conflicted)
        assertNull(database.mailboxLetterDao().getLetter(batch.stableIds[0]))
        assertNull(database.mailboxLetterDao().getLetter(batch.stableIds[1]))
        assertEquals(unrelated.id, service.readDraft(actor, unrelated.id).id)
    }

    @Test
    fun oldFormalLettersRemainSentWithoutSchemaRewrite() = runBlocking {
        val legacy = me.rerere.rikkahub.data.db.entity.MailboxLetterEntity(
            id = "legacy",
            title = "旧未来信",
            summary = null,
            salutation = null,
            body = "旧正文",
            signature = null,
            unlockAt = 50_000,
            writtenAt = 40_000,
            openedAt = 60_000,
            source = "monthly_life_letters",
            sourceRef = "legacy-locator",
        )
        database.mailboxLetterDao().insert(legacy)
        val restored = database.mailboxLetterDao().getLetter("legacy")!!
        assertEquals(MailboxLetterLifecycle.SENT, restored.mailboxLifecycle())
        assertEquals(50_000L, restored.mailboxDomainUnlockAt())
        assertNull(restored.mailboxSentAt())
        assertEquals(60_000L, restored.openedAt)
    }
}
