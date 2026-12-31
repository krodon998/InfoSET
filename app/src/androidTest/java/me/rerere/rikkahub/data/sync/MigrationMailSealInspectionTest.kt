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
    private lateinit var fixture: File
    private val now = System.currentTimeMillis()

    @Before fun setUp() {
        dir = Files.createTempDirectory(context.cacheDir.toPath(), "mail-seal-inspection-").toFile()
        snapshot = File(dir, "detached-fixture.sqlite")
        fixture = File(dir, "fixture-source.sqlite")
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
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private fun open() = SQLiteDatabase.openDatabase(
        SQLiteConfiguration.configure(context,
            SQLiteDatabaseConfiguration(fixture.path, SQLiteDatabase.CREATE_IF_NECESSARY)),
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
            arrayOf<Any?>(oid, hash, targetKind, content.size, content))
        if (targetKind == "mailbox") {
            mail(db, "source-mailbox:$oid", "import",
                """{"sourceObjectId":"$oid","documentVersion":1,"contentHash":"$hash"}""", now + 100_000, null)
        }
    }

    private fun stageFixture() {
        check(!snapshot.exists())
        // Real old migration creates a detached VACUUM INTO snapshot, not a regular
        // open/close DB whose journal header/sidecar may differ on Android.
        DatabaseBackup.createFileSnapshot(context, fixture, snapshot)
        assertTrue("Detached fixture missing", snapshot.isFile)
        assertTrue("Fixture path must be in app-private cache", snapshot.canonicalPath.startsWith(context.cacheDir.canonicalPath + File.separator))
        assertTrue("Fixture has a SQLite sidecar", listOf("-wal", "-shm", "-journal").none { File(snapshot.path + it).exists() })
        val config = SQLiteConfiguration.configure(context,
            SQLiteDatabaseConfiguration(snapshot.absolutePath, SQLiteDatabase.OPEN_READONLY))
        SQLiteDatabase.openDatabase(config, null, null).use { db ->
            assertTrue("Read-only quick check failed", db.query("PRAGMA quick_check").use { it.moveToFirst() && it.getString(0) == "ok" })
            assertTrue("Read-only schema query failed", db.query("PRAGMA user_version").use { it.moveToFirst() })
            assertTrue("Read-only fixture table query failed",
                db.query("SELECT count(*) FROM mailbox_letters").use { it.moveToFirst() })
        }
    }

    private fun inspect(expectUnsupportedSchema: Boolean = false): MigrationMailSealInspection {
        stageFixture()
        val before = MigrationMailSealCodec.fileDigest(snapshot)
        val status = MigrationMailSeal.analyze(context, snapshot)
        if (!expectUnsupportedSchema) {
            assertFalse("Detached fixture readiness gate rejected: $status", MigrationMailSealBlocker.SNAPSHOT_UNVERIFIABLE in status.blockedReasons)
        }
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
                arrayOf<Any?>("test-object", hash, old.size, old))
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

    @Test fun disconnectedAndUpdatedRegistryPreservePinnedLocalVersionsAndDeletedEvidence() {
        open().use { db ->
            linkMail(db, "offline", "retained disconnected bytes".toByteArray(), "infoset.mailbox/letter/source-mailbox:offline")
            db.execSQL("UPDATE source_object_registry SET state='SOURCE_UNAVAILABLE' WHERE object_id='offline'")
            linkMail(db, "updated", "retained prior bytes".toByteArray(), "infoset.mailbox/letter/source-mailbox:updated")
            val advertised = "f".repeat(64)
            db.execSQL("UPDATE source_object_registry SET state='UPDATE_AVAILABLE',content_sha256=? WHERE object_id='updated'", arrayOf(advertised))
            linkMail(db, "deleted", "retained deleted bytes".toByteArray(), "infoset.mailbox/letter/source-mailbox:deleted")
            db.execSQL("DELETE FROM mailbox_letters WHERE id='source-mailbox:deleted'")
            db.execSQL("INSERT INTO object_source_state VALUES('infoset.mailbox','letter','source-mailbox:deleted','DELETED')")
            linkMail(db, "unrestored", "retained unresolved bytes".toByteArray(), "infoset.mailbox/letter/source-mailbox:unrestored")
            db.execSQL("DELETE FROM mailbox_letters WHERE id='source-mailbox:unrestored'")
            db.execSQL("INSERT INTO object_source_state VALUES('infoset.mailbox','letter','source-mailbox:unrestored','UNRESTORED')")
        }
        val result = inspect()
        assertEquals(2, result.protectedLetters)
        assertEquals(4, result.sealedSources)
        assertEquals(4, result.sourceVersions)
        assertEquals(2, result.tombstoneRecords)
        assertEquals(setOf(MigrationMailSealBlocker.DESTINATION_PAIRING_REQUIRED,
            MigrationMailSealBlocker.CROSS_DOMAIN_COPY_REVIEW_REQUIRED), result.blockedReasons)
        assertFalse(result.safeForOrdinarySnapshot)
    }

    @Test fun changedDigestMissingPinConflictAndRevokedTargetAreNotReconstructed() {
        open().use { db ->
            linkMail(db, "corrupt", "original fixed-size bytes".toByteArray(), "infoset.mailbox/letter/source-mailbox:corrupt")
            db.execSQL("UPDATE source_document_version SET bytes=? WHERE object_id='corrupt'", arrayOf("modified fixed-size bytes".toByteArray()))
            linkMail(db, "missing", "required local version".toByteArray(), "infoset.mailbox/letter/source-mailbox:missing")
            db.execSQL("UPDATE source_object_registry SET state='SOURCE_UNAVAILABLE' WHERE object_id='missing'")
            db.execSQL("DELETE FROM source_document_version WHERE object_id='missing'")
            linkMail(db, "conflict", "retained conflicting version".toByteArray(), "infoset.mailbox/letter/source-mailbox:conflict")
            db.execSQL("UPDATE source_object_registry SET state='CONFLICT',conflict_state='fixture' WHERE object_id='conflict'")
            linkMail(db, "revoked", "retained revoked version".toByteArray(), "infoset.mailbox/letter/source-mailbox:revoked")
            db.execSQL("INSERT INTO object_source_state VALUES('infoset.mailbox','letter','source-mailbox:revoked','DELETED')")
            linkMail(db, "wrong-pin", "older local bytes".toByteArray(), "infoset.mailbox/letter/source-mailbox:wrong-pin")
            db.execSQL("UPDATE source_object_registry SET state='UPDATE_AVAILABLE',content_sha256=? WHERE object_id='wrong-pin'", arrayOf("e".repeat(64)))
            db.execSQL("UPDATE mailbox_letters SET source_ref=? WHERE id='source-mailbox:wrong-pin'",
                arrayOf("""{"sourceObjectId":"wrong-pin","documentVersion":1,"contentHash":"${"e".repeat(64)}"}"""))
        }
        val result = inspect()
        assertTrue(MigrationMailSealBlocker.SOURCE_VERSION_CORRUPT in result.blockedReasons)
        assertTrue(MigrationMailSealBlocker.SOURCE_VERSION_MISSING in result.blockedReasons)
        assertTrue(MigrationMailSealBlocker.UNLINKED_SOURCE in result.blockedReasons)
        assertTrue(MigrationMailSealBlocker.AMBIGUOUS_SOURCE in result.blockedReasons)
        assertFalse(result.safeForOrdinarySnapshot)
    }

    @Test fun copyInventoryFindsChatJsonMemoryAndFileCopiesButNeverAuthorisesPayload() {
        val protected = "synthetic protected letter body long enough for embedded matching"
        val reference = "source-mailbox:fixture-reference-0123456789"
        open().use { db ->
            mail(db, reference, "assistant_sent", """{"senderId":"A"}""", now + 100000, null)
            db.execSQL("UPDATE mailbox_letters SET body=? WHERE id=?", arrayOf(protected, reference))
            db.execSQL("CREATE TABLE message_node(id TEXT, messages TEXT)")
            db.execSQL("INSERT INTO message_node VALUES('fixture', ?)",
                arrayOf("""{"content":"prefix $protected after","ref":"$reference"}"""))
            db.execSQL("CREATE TABLE memory_atom(id TEXT, statement TEXT)")
            db.execSQL("INSERT INTO memory_atom VALUES('fixture', ?)", arrayOf(protected))
            db.execSQL("CREATE TABLE message_fts(id TEXT, body TEXT)")
            db.execSQL("INSERT INTO message_fts VALUES('derived',?)", arrayOf(protected))
            db.execSQL("CREATE TABLE unknown_payload(id TEXT, value BLOB)")
            db.execSQL("INSERT INTO unknown_payload VALUES('unknown',?)", arrayOf(byteArrayOf(0, 7, 9)))
        }
        stageFixture()
        val detached = File(dir, "synthetic-file.txt").apply { writeText(protected) }
        val before = MigrationMailSealCodec.fileDigest(snapshot)
        val report = MigrationMailSeal.inspectCopies(context, snapshot, listOf(detached))
        assertEquals(before, MigrationMailSealCodec.fileDigest(snapshot))
        assertFalse(report.ordinaryPayloadAuthorised)
        assertTrue("Copy inventory failed: $report", report.protectedPayloadSignatures > 0)
        assertTrue(report.derivedTablesToOmitAndRebuild >= 1)
        val chat = report.surfaces.single { it.surface == MigrationMailCopySurface.CHAT }
        assertTrue(chat.containingProtectedTextMatches > 0)
        assertTrue(chat.protectedReferenceMentions > 0)
        val memory = report.surfaces.single { it.surface == MigrationMailCopySurface.MEMORY }
        assertTrue(memory.exactProtectedCellMatches > 0)
        val files = report.surfaces.single { it.surface == MigrationMailCopySurface.DETACHED_FILES }
        assertEquals(1L, files.exactProtectedCellMatches)
        assertTrue(MigrationMailCopyLimit.UNKNOWN_SCHEMA in report.limits)
        assertTrue(MigrationMailCopyLimit.CROSS_DOMAIN_AUTHORITY_NOT_PROVEN in report.limits)
        assertFalse(report.toString().contains(protected))
        assertFalse(report.toString().contains(reference))
        assertFalse(report.toString().contains(detached.name))
    }

    @Test fun oversizedFileAndOutsideStageNeverBecomeEvidenceOfAbsence() {
        open().use { db -> mail(db, "synthetic", "assistant_sent", """{"senderId":"A"}""", now + 1000, null) }
        stageFixture()
        val oversized = File(dir, "large-file").apply { writeBytes(ByteArray(256 * 1024 + 1)) }
        val large = MigrationMailSeal.inspectCopies(context, snapshot, listOf(oversized))
        assertTrue("Copy inventory failed: $large", MigrationMailCopyLimit.CELL_TOO_LARGE in large.limits)
        assertFalse(large.ordinaryPayloadAuthorised)
        val other = File.createTempFile("outside-mail-fixture-", ".txt", context.cacheDir)
        try {
            val denied = MigrationMailSeal.inspectCopies(context, snapshot, listOf(other))
            assertTrue(MigrationMailCopyLimit.SNAPSHOT_UNVERIFIABLE in denied.limits)
            assertFalse(denied.ordinaryPayloadAuthorised)
        } finally { other.delete() }
    }

    @Test fun unknownSnapshotSchemaOrSidecarCannotBeApproved() {
        open().use { it.execSQL("PRAGMA user_version=65") }
        val wrong = inspect(expectUnsupportedSchema = true)
        assertFalse(wrong.safeForOrdinarySnapshot)
        assertEquals(setOf(MigrationMailSealBlocker.SNAPSHOT_UNVERIFIABLE), wrong.blockedReasons)
        assertEquals(MigrationMailSnapshotFailureStage.SCHEMA_VERSION, wrong.snapshotFailureStage)
        val sidecar = File(snapshot.path + "-wal")
        sidecar.writeText("synthetic unexpected bytes")
        val sidecarStatus = MigrationMailSeal.analyze(context, snapshot)
        assertFalse(sidecarStatus.safeForOrdinarySnapshot)
        assertEquals(MigrationMailSnapshotFailureStage.SQLITE_SIDECAR, sidecarStatus.snapshotFailureStage)
    }
}
