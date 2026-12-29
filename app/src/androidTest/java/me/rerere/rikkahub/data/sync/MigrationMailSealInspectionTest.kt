package me.rerere.rikkahub.data.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

/** Synthetic detached SQLite fixtures, no actual mailbox, tokens, provider or real user data. */
@RunWith(AndroidJUnit4::class)
class MigrationMailSealInspectionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dir: File
    private lateinit var snapshot: File
    private val now = System.currentTimeMillis()

    @Before fun setUp() {
        dir = Files.createTempDirectory(context.cacheDir.toPath(), "mail-seal-inspection-").toFile()
        snapshot = File(dir, "detached-fixture.sqlite")
        open().use {
            it.execSQL("PRAGMA user_version = 64")
            it.execSQL("""CREATE TABLE mailbox_letters(id TEXT PRIMARY KEY,title TEXT,summary TEXT,salutation TEXT,
                body TEXT,signature TEXT,unlock_at INTEGER,written_at INTEGER,opened_at INTEGER,source TEXT,source_ref TEXT)""")
            it.execSQL("""CREATE TABLE source_object_registry(object_id TEXT PRIMARY KEY,target_kind TEXT,target_ref TEXT,
                document_version INTEGER,content_sha256 TEXT,state TEXT,conflict_state TEXT)""")
            it.execSQL("""CREATE TABLE source_document_version(object_id TEXT,document_version INTEGER,content_sha256 TEXT,
                target_kind TEXT,byte_count INTEGER,bytes BLOB,PRIMARY KEY(object_id,document_version))""")
            it.execSQL("CREATE TABLE source_import_receipt(id TEXT PRIMARY KEY,object_id TEXT,prior_registry_json TEXT)")
            it.execSQL("""CREATE TABLE object_source_state(source_app_id TEXT,source_object_type TEXT,source_object_id TEXT,
                state TEXT,PRIMARY KEY(source_app_id,source_object_type,source_object_id))""")
            it.execSQL("""CREATE TABLE object_reference_edge(id TEXT PRIMARY KEY,owner_app_id TEXT,owner_object_type TEXT,
                owner_object_id TEXT,source_app_id TEXT,source_object_type TEXT,source_object_id TEXT)""")
        }
        DatabaseBackup.removeSidecars(snapshot)
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private fun open() = SQLiteDatabase.openDatabase(
        SQLiteConfiguration.configure(context,
            SQLiteDatabaseConfiguration(snapshot.path, SQLiteDatabase.CREATE_IF_NECESSARY)),
        null, null,
    )

    private fun mail(db: SQLiteDatabase, id: String, source: String, ref: String?, unlock: Long, opened: Long?) {
        db.execSQL("INSERT INTO mailbox_letters VALUES(?, ?, NULL, NULL, ?, NULL, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(id, "synthetic sealed title", "fixture body only", unlock, now - 10_000, opened, source, ref))
    }

    private fun linkMail(db: SQLiteDatabase, oid: String, content: ByteArray, target: String, targetKind: String = "mailbox") {
        val hash = MigrationMailSealCodec.digest(content).joinToString("") { "%02x".format(it.toInt() and 255) }
        db.execSQL("INSERT INTO source_object_registry VALUES(?,?,?,1,?,'IMPORTED',NULL)", arrayOf(oid, targetKind, target, hash))
        db.execSQL("INSERT INTO source_document_version VALUES(?,1,?,?,?,?)",
            arrayOf(oid, hash, targetKind, content.size, content))
        if (targetKind == "mailbox") {
            mail(db, "source-mailbox:$oid", "import",
                """{"sourceObjectId":"$oid","documentVersion":1,"contentHash":"$hash"}""", now + 100_000, null)
        }
    }

    private fun inspect(): MigrationMailSealInspection {
        DatabaseBackup.removeSidecars(snapshot)
        val before = MigrationMailSealCodec.fileDigest(snapshot)
        val status = MigrationMailSeal.analyze(context, snapshot)
        // No plaintext row changed, no SQLite sidecar exported.
        assertEquals(before, MigrationMailSealCodec.fileDigest(snapshot))
        return status
    }

    @Test fun emptyMailSnapshotDoesNotInventMigrationBlockers() {
        val result = inspect()
        assertTrue(result.safeForOrdinarySnapshot)
        assertFalse(result.requiresDestinationPairing)
        assertEquals(0, result.protectedLetters)
        assertTrue(result.blockedReasons.isEmpty())
    }

    @Test fun nativeUnopenedOpenedTimeLockedAndDeletedAreProtected() {
        open().use { db ->
            mail(db, "incoming", "assistant_sent", """{"senderId":"A"}""", now - 5000, null)
            mail(db, "future", "user_sent", "A", now + 999999, null)
            mail(db, "opened", "assistant_sent", """{"senderId":"B"}""", now - 5000, now - 1000)
            mail(db, "old-legacy", "historical_letter", """{"author":"legacy name"}""", now + 999999, null)
            db.execSQL("INSERT INTO object_source_state VALUES('infoset.mailbox','letter','gone','DELETED')")
        }
        val result = inspect()
        assertEquals(3, result.sealedLetters)
        assertEquals(4, result.protectedLetters)
        assertEquals(1, result.tombstoneRecords)
        assertTrue(result.requiresDestinationPairing)
        assertFalse(result.safeForOrdinarySnapshot)
        assertEquals(setOf(MigrationMailSealBlocker.DESTINATION_PAIRING_REQUIRED,
            MigrationMailSealBlocker.CROSS_DOMAIN_COPY_REVIEW_REQUIRED), result.blockedReasons)
    }

    @Test fun linkedImportKeepsExactIdentityHistoryAndOrdinaryPlaneRemainsBlocked() {
        open().use { db ->
            val content = "synthetic source bytes".toByteArray()
            linkMail(db, "test-object", content, "infoset.mailbox/letter/source-mailbox:test-object")
            val old = "historical source bytes".toByteArray()
            val hash = MigrationMailSealCodec.digest(old).joinToString("") { "%02x".format(it.toInt() and 255) }
            db.execSQL("INSERT INTO source_document_version VALUES(?,0,?,'mailbox',?,?)",
                arrayOf("test-object", hash, old.size, old))
            db.execSQL("INSERT INTO object_reference_edge VALUES('e','infoset.mailbox','letter','source-mailbox:test-object','infoset.source','document','test-object')")
            db.execSQL("INSERT INTO object_source_state VALUES('infoset.source','document','test-object','UNRESTORED')")
        }
        val result = inspect()
        assertEquals(1, result.sealedSources)
        assertEquals(2, result.sourceVersions)
        assertEquals(1, result.tombstoneRecords)
        assertFalse(result.safeForOrdinarySnapshot)
        assertFalse(MigrationMailSealBlocker.UNLINKED_SOURCE in result.blockedReasons)
        assertFalse(MigrationMailSealBlocker.AMBIGUOUS_SOURCE in result.blockedReasons)
    }

    @Test fun copiedSourceWrongAliasAndWrongRecipientFailClosed() {
        open().use { db ->
            val content = "duplicate protected source".toByteArray()
            linkMail(db, "original", content, "infoset.mailbox/letter/source-mailbox:original")
            linkMail(db, "other", content, "infoset.reading/book/other", "reading")
            mail(db, "source-mailbox:missing", "import",
                """{"sourceObjectId":"unlinked","documentVersion":1}""", now + 5000, null)
            mail(db, "invalid-user", "user_sent", "user:self", now + 5000, null)
            mail(db, "invalid-unlock", "assistant_sent", """{"senderId":"A"}""", now + 5000, now - 100)
            db.execSQL("INSERT INTO object_reference_edge VALUES('bad-edge','infoset.mailbox','letter','source-mailbox:missing','infoset.source','document','original')")
        }
        val result = inspect()
        assertFalse(result.safeForOrdinarySnapshot)
        assertTrue(MigrationMailSealBlocker.DUPLICATE_SOURCE_BYTES in result.blockedReasons)
        assertTrue(MigrationMailSealBlocker.UNLINKED_SOURCE in result.blockedReasons)
        assertTrue(MigrationMailSealBlocker.AMBIGUOUS_SOURCE in result.blockedReasons)
        assertTrue(MigrationMailSealBlocker.UNKNOWN_LETTER_AUTHORITY in result.blockedReasons)
        assertTrue(MigrationMailSealBlocker.INVALID_OPEN_STATE in result.blockedReasons)
    }

    @Test fun unknownSnapshotSchemaOrSidecarCannotBeApproved() {
        open().use { it.execSQL("PRAGMA user_version=65") }
        val wrong = inspect()
        assertFalse(wrong.safeForOrdinarySnapshot)
        assertEquals(setOf(MigrationMailSealBlocker.SNAPSHOT_UNVERIFIABLE), wrong.blockedReasons)
        val sidecar = File(snapshot.path + "-wal")
        sidecar.writeText("synthetic unexpected bytes")
        assertFalse(MigrationMailSeal.analyze(context, snapshot).safeForOrdinarySnapshot)
    }
}
