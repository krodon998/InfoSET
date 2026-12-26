package me.rerere.rikkahub.data.repository

import androidx.room.Room
import androidx.room.withTransaction
import me.rerere.rikkahub.data.gifts.DelayedBoxArchiveParser
import me.rerere.rikkahub.data.gifts.HistoricalLetters
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.gifts.MonthlyLifeLettersArchiveParser
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MonthlyLetterTransactionTest {
    private lateinit var db: AppDatabase
    private lateinit var dir: File
    private lateinit var service: HistoricalImportService
    private val actor = UUID.randomUUID().toString()
    private val pin = """{"revision":"abc","blob":"fixture","path":"moved/manifest.json"}"""

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dir = File(context.noBackupFilesDir, "monthly-" + UUID.randomUUID())
        service = HistoricalImportService(db, dir)
    }

    @After
    fun tearDown() {
        db.close()
        dir.deleteRecursively()
    }

    @Test
    fun mixedNativeBatchKeepsSealsVersionsAndSeriesAndRollsBackOnlyOnce() = runBlocking {
        val reading = ReadingRepository(InstrumentationRegistry.getInstrumentation().targetContext, db)
        val letters = HistoricalLetters("fixture", (1..5).map {
            HistoricalLetters.Letter("letter-$it", "fixture/$it", "fixture", "title-$it", "body-$it",
                1700000000000L, if (it <= 3) 1700000000000L else 4070908800000L)
        }).toLetters()
        val boxes = (1..41).map {
            val date = java.time.LocalDate.of(2099, 1, 1).plusDays(it.toLong())
            checkNotNull(DelayedBoxArchiveParser.parseBoundEntry("moved/$date.md", "# Box $it\n\ntext".toByteArray()))
        }
        val books = (1..6).map { n ->
            val bytes = "# 第${n}章\n\nPart $n".toByteArray()
            SourceInspection("b", "fixture/test", "rev", "series/第${n}章.md", "blob-$n",
                sourceSha256(bytes), bytes.size.toLong(), "markdown", null, bytes)
        }
        suspend fun submit() = db.withTransaction {
            val writer = NativeLifeWriter(db, reading, books.associate { it.path to it.blobSha })
            for (book in books) writer.add(book, classifyLife(book.path, book.bytes.decodeToString(), null))
            val result = service.apply(actor, emptyList(), letters + boxes, life = writer.receipt("fixture", 52))
            service.verifyLife(actor, result.operationId)
            result.operationId
        }
        val first = submit()
        val second = submit()
        assertEquals(46, db.mailboxLetterDao().getUnopenedReceived().size)
        val items = db.readingDao().allItems()
        assertEquals(6, items.size)
        assertEquals(1, items.map { it.seriesId }.distinct().size)
        assertEquals((1..6).toList(), items.mapNotNull { it.seriesOrder }.sorted())
        assertTrue(runCatching { service.verifyLife("another", first) }.isFailure)
        assertEquals(0, service.rollback(actor, second))
        assertEquals(52, service.rollback(actor, first))
        assertEquals(0, service.rollback(actor, first))
        assertTrue(db.readingDao().allItems().isEmpty())
        assertTrue(db.mailboxLetterDao().getUnopenedReceived().isEmpty())
    }

    private suspend fun batch(changed: Boolean = false, root: String = "moved/") =
        MonthlyLifeLettersArchiveParser.parseManifest(
            "${root}manifest.json",
            """{"schema_version":1,"source":"monthly_life_letters","timezone":"Asia/Shanghai",
                "kind":"MONTHLY_LIFE_LETTER","import_root":"obsolete/",
                "entries":[${(1..12).joinToString(",") {
                    """{"path":"$it.md","unlock_date":"2099-${it.toString().padStart(2,'0')}-01"}"""
                }}]}"""
        ) { path ->
            val index = path.removePrefix(root).removeSuffix(".md").toInt()
            val body = if (changed && index == 7) "replacement" else "sealed body"
            "# secret title $index\n\n$body $index\n".toByteArray()
        }

    @Test
    fun insertRepeatChangeVerifyAndRollbackOnlyNewVersions() = runBlocking {
        val original = batch()
        assertEquals(0, service.countExistingMonthly(original))
        val first = service.apply(actor, emptyList(), original, monthlyPin = pin)
        assertEquals(12, first.inserted)
        assertEquals(12, first.monthlyReceipt?.verified)
        assertEquals(true, first.monthlyReceipt?.rollbackAvailable)
        assertEquals(service.verifyMonthly(actor, first.operationId), first.monthlyReceipt)
        assertEquals(0, first.duplicates)
        assertEquals(12, service.countExistingMonthly(batch(root = "renamed/")))
        val repeated = service.apply(actor, emptyList(), batch(), monthlyPin = pin)
        assertEquals(0, repeated.inserted)
        assertEquals(12, repeated.duplicates)
        assertEquals(12, repeated.monthlyReceipt?.verified)
        assertEquals(false, repeated.monthlyReceipt?.rollbackAvailable)
        assertFalse(service.verifyMonthly(actor, repeated.operationId).rollbackAvailable)
        val changed = batch(changed = true)
        assertEquals(11, service.countExistingMonthly(changed))
        val result = service.apply(actor, emptyList(), changed, monthlyPin = pin)
        assertEquals(1, result.inserted)
        assertEquals(11, result.duplicates)
        assertEquals(13, db.mailboxLetterDao().getUnopenedReceived().size)
        val receipt = service.verifyMonthly(actor, result.operationId)
        assertEquals(12, receipt.verified)
        assertEquals(1, receipt.inserted)
        assertEquals(pin, receipt.pin)
        assertTrue(receipt.rollbackAvailable)
        assertFalse(receipt.toString().contains("secret title"))
        assertFalse(receipt.toString().contains("sealed body"))
        assertTrue(runCatching { service.verifyMonthly("other", result.operationId) }.isFailure)
        assertTrue(runCatching { service.rollback("other", result.operationId) }.isFailure)
        assertEquals(1, service.rollback(actor, result.operationId))
        assertEquals(0, service.rollback(actor, result.operationId))
        val undone = service.verifyMonthly(actor, result.operationId)
        assertTrue(undone.rolledBack)
        assertEquals(11, undone.verified)
        assertFalse(undone.rollbackAvailable)
        assertEquals(12, service.verifyMonthly(actor, first.operationId).verified)
        assertEquals(12, service.rollback(actor, first.operationId))
        assertTrue(db.mailboxLetterDao().getUnopenedReceived().isEmpty())
    }

    @Test
    fun lateInsertConflictCannotLeaveAPartialBatchAndLegacyZipRowsSurvive() = runBlocking {
        val dao = db.mailboxLetterDao()
        val letters = batch()
        val prior = letters.first().copy(id = "legacy/path-derived")
        dao.insert(prior)
        assertEquals(1, service.countExistingMonthly(letters))
        val broken = letters.dropLast(1) + letters.last().copy(id = letters[1].id)
        assertTrue(runCatching { service.apply(actor, emptyList(), broken, monthlyPin = pin) }.isFailure)
        assertEquals(listOf(prior.id), dao.getUnopenedReceived().map { it.id })
        val imported = service.apply(actor, emptyList(), letters, monthlyPin = pin)
        assertEquals(11, imported.inserted)
        assertEquals(1, imported.duplicates)
        assertEquals(11, service.rollback(actor, imported.operationId))
        assertEquals(listOf(prior.id), dao.getUnopenedReceived().map { it.id })
    }

    @Test
    fun failedReadBackRollsBackAllTwelveAndTheAuditRecord() = runBlocking {
        // Synthetic fault after Room reports successful inserts. No open() and no source mutation.
        val sqlite = db.openHelper.writableDatabase
        sqlite.execSQL(
            """CREATE TRIGGER damage_import AFTER INSERT ON mailbox_letters
                WHEN NEW.source = 'monthly_life_letters'
                BEGIN UPDATE mailbox_letters SET body = 'corrupted' WHERE id = NEW.id; END"""
        )
        val incoming = batch()
        assertTrue(runCatching { service.apply(actor, emptyList(), incoming, monthlyPin = pin) }.isFailure)
        assertTrue(db.mailboxLetterDao().getUnopenedReceived().isEmpty())
        sqlite.query("SELECT count(*) FROM actor_audit_event WHERE actor_id = '$actor'").use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
    }

    @Test
    fun mismatchedExistingBlobAtEndAbortsBatchAndPreservesOriginal() = runBlocking {
        val incoming = batch()
        val corrupt = incoming.last().copy(id = "legacy", body = "unrelated bytes")
        db.mailboxLetterDao().insert(corrupt)
        assertTrue(runCatching { service.countExistingMonthly(incoming) }.isFailure)
        assertTrue(runCatching { service.apply(actor, emptyList(), incoming, monthlyPin = pin) }.isFailure)
        assertEquals(listOf(corrupt.id), db.mailboxLetterDao().getUnopenedReceived().map { it.id })
    }

    @Test
    fun sealedRowsAreInvisibleToSearchExportAndEarlyOpen() = runBlocking {
        val letters = batch()
        service.apply(actor, emptyList(), letters, monthlyPin = pin)
        val now = letters.first().unlockAt - 1
        val dao = db.mailboxLetterDao()
        assertEquals(12, dao.observeUpcoming(now).first().size)
        assertTrue(dao.observeReady(now).first().isEmpty())
        assertTrue(dao.observeArchived(now).first().isEmpty())
        assertTrue(dao.queryActorMailboxStatus(actor, "inbox", now, "", 20,
            "sealed body", 0, Long.MAX_VALUE).isEmpty())
        assertTrue(dao.openedForExport(letters.map { it.id }, actor, now).isEmpty())
        assertNull(dao.open(letters.first().id, now))
        assertEquals(12, dao.getUnopenedReceived().size)
    }
}
