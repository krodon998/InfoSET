package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.db.entity.SourceEnrichmentStates
import me.rerere.rikkahub.data.db.entity.SourceIdentityKinds
import me.rerere.rikkahub.data.db.entity.SourceObjectStates
import me.rerere.rikkahub.data.sync.DatabaseBackup
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceMigrationStoreTest {
    private lateinit var db: AppDatabase
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun input(
        objectId: String = "object-1",
        path: String = "old/note.md",
        bytes: ByteArray = "first".toByteArray(),
        commit: String = "commit-1",
        blob: String = "blob-1",
        expectedHash: String? = sourceSha256(bytes),
    ) = SourceSnapshotInput(
        objectId = objectId,
        sourceBindingId = "binding-1",
        sourceRepo = "owner/repo",
        sourcePath = path,
        gitCommit = commit,
        blobSha = blob,
        bytes = bytes,
        sourceKind = "markdown",
        targetKind = "document",
        identityKind = SourceIdentityKinds.FRONTMATTER,
        expectedContentSha256 = expectedHash,
    )

    @Test
    fun renameKeepsObjectIdAndVersionWhenBytesMatch() = runBlocking {
        val store = SourceMigrationStore(db)
        val bytes = "same bytes".toByteArray()
        val first = store.importSnapshot(input(bytes = bytes))
        val second = store.importSnapshot(
            input(path = "renamed/note.md", bytes = bytes, commit = "commit-2", blob = "blob-2"),
            allowRelocation = true,
        )

        assertTrue(first.inserted)
        assertFalse(second.inserted)
        assertEquals(first.objectId, second.objectId)
        assertEquals(1, second.documentVersion)
        val row = requireNotNull(db.sourceMigrationDao().getObject(first.objectId))
        assertEquals("renamed/note.md", row.currentPath)
        assertEquals(listOf("old/note.md"), previousSourcePaths(row.previousPathsJson))
        assertEquals(1, db.sourceMigrationDao().versionCount(first.objectId))
    }

    @Test
    fun movingFoldersKeepsExistingObjectReferenceRelationship() = runBlocking {
        val store = SourceMigrationStore(db)
        val bytes = "stable object".toByteArray()
        store.importSnapshot(input(bytes = bytes))
        db.objectReferenceDao().replaceOwnerSlot(
            ObjectReferenceEdgeEntity(
                id = "edge-1",
                ownerActorId = INFOSET_USER_ACTOR_ID,
                ownerAppId = "infoset.test",
                ownerObjectType = "fixture",
                ownerObjectId = "owner-1",
                slotKey = "source",
                sourceAppId = InfoSetObjectTypes.SOURCE_APP,
                sourceObjectType = InfoSetObjectTypes.SOURCE_DOCUMENT,
                sourceObjectId = "object-1",
                createdByActorId = INFOSET_USER_ACTOR_ID,
                createdAt = 1,
            )
        )

        store.importSnapshot(
            input(path = "another/folder/note.md", bytes = bytes, commit = "commit-2", blob = "blob-2"),
            allowRelocation = true,
        )

        val edge = requireNotNull(db.objectReferenceDao().getEdge("edge-1"))
        assertEquals("object-1", edge.sourceObjectId)
        assertEquals(InfoSetObjectTypes.SOURCE_APP, edge.sourceAppId)
        assertEquals("another/folder/note.md", db.sourceMigrationDao().getObject("object-1")?.currentPath)
    }

    @Test
    fun moveAndEditCreatesNewImmutableRevision() = runBlocking {
        val store = SourceMigrationStore(db)
        val v1 = "version one".toByteArray()
        val v2 = "version two".toByteArray()
        store.importSnapshot(input(bytes = v1))
        val result = store.importSnapshot(
            input(path = "moved/note.md", bytes = v2, commit = "commit-2", blob = "blob-2"),
            allowRelocation = true,
        )

        assertEquals(2, result.documentVersion)
        assertEquals(2, db.sourceMigrationDao().versionCount("object-1"))
        assertArrayEquals(v1, db.sourceMigrationDao().getVersion("object-1", 1)?.bytes)
        assertArrayEquals(v2, db.sourceMigrationDao().getVersion("object-1", 2)?.bytes)
    }

    @Test
    fun invalidStoredBytesAbortTheEntireCommit() = runBlocking {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""
            CREATE TRIGGER damage_new_version AFTER INSERT ON source_document_version BEGIN
                UPDATE source_document_version SET bytes = x'00'
                WHERE object_id = NEW.object_id AND document_version = NEW.document_version;
            END
        """.trimIndent())
        val source = input()
        val result = runCatching { SourceMigrationStore(db).importSnapshot(source) }
        assertEquals("Snapshot verification failed", result.exceptionOrNull()?.message)
        assertNull(db.sourceMigrationDao().getObject(source.objectId))
        assertEquals(0, db.sourceMigrationDao().versionCount(source.objectId))
        sql.query("SELECT COUNT(*) FROM source_import_receipt").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun repeatedImportIsIdempotent() = runBlocking {
        val store = SourceMigrationStore(db)
        val source = input(bytes = "unchanged".toByteArray())

        val first = store.importSnapshot(source)
        val second = store.importSnapshot(source)

        assertTrue(first.inserted)
        assertFalse(second.inserted)
        assertEquals(first.documentVersion, second.documentVersion)
        assertEquals(1, db.sourceMigrationDao().versionCount(source.objectId))
    }

    @Test
    fun explicitAdultMarkdownImportsExactBytesWithoutAnyModelDependency() = runBlocking {
        val raw = """
            ---
            infosetId: adult-note
            kind: document
            ---
            两个成年人自愿性爱：他把阴茎插进她的阴道，原文必须逐字节保存。
        """.trimIndent().toByteArray()
        val store = SourceMigrationStore(db)

        val result = store.importSnapshot(input(objectId = "adult-note", bytes = raw))

        assertTrue(result.inserted)
        val stored = requireNotNull(db.sourceMigrationDao().getVersion("adult-note", 1))
        assertArrayEquals(raw, stored.bytes)
        assertEquals(sourceSha256(raw), stored.contentSha256)
    }

    @Test
    fun enrichmentFailureLeavesRawImportedObjectFullyUsable() = runBlocking {
        val raw = "private original bytes".toByteArray()
        val store = SourceMigrationStore(db)
        store.importSnapshot(input(bytes = raw))

        store.markEnrichment("object-1", SourceEnrichmentStates.FAILED, "provider refused")

        val row = requireNotNull(db.sourceMigrationDao().getObject("object-1"))
        assertEquals(SourceObjectStates.IMPORTED, row.state)
        assertEquals(SourceEnrichmentStates.FAILED, row.enrichmentState)
        assertEquals("provider refused", row.enrichmentError)
        assertArrayEquals(raw, db.sourceMigrationDao().getVersion("object-1", 1)?.bytes)
    }

    @Test
    fun failureAfterVersionInsertRollsBackWholeTransaction() = runBlocking {
        val failing = SourceMigrationStore(db, faultAfterVersionInsert = { error("injected failure") })

        val failure = runCatching { failing.importSnapshot(input()) }.exceptionOrNull()

        assertNotNull(failure)
        assertNull(db.sourceMigrationDao().getObject("object-1"))
        assertEquals(0, db.sourceMigrationDao().versionCount("object-1"))
        assertNull(db.sourceMigrationDao().latestActiveReceipt("object-1"))
    }

    @Test
    fun backupRestoreKeepsObjectIdSourceRefVersionAndRawBytesStable() = runBlocking {
        db.close()
        val sourceName = "source-migration-backup-" + UUID.randomUUID()
        val restoredName = "source-migration-restored-" + UUID.randomUUID()
        val snapshot = File(context.cacheDir, sourceName + ".snapshot")
        context.deleteDatabase(sourceName)
        context.deleteDatabase(restoredName)
        try {
            val sourceDb = AppDatabaseFactory.create(context, sourceName)
            val raw = byteArrayOf(0, 1, 2, 3, -1, 127)
            val imported: SourceImportResult
            try {
                imported = SourceMigrationStore(sourceDb).importSnapshot(
                    input(
                        objectId = "backup-object",
                        path = "library/archive.bin",
                        bytes = raw,
                        commit = "pinned-commit",
                        blob = "pinned-blob",
                    ).copy(sourceKind = "blob")
                )
                DatabaseBackup.createSnapshot(sourceDb.openHelper.writableDatabase, snapshot)
            } finally {
                sourceDb.close()
            }

            val targetFile = context.getDatabasePath(restoredName)
            targetFile.parentFile?.mkdirs()
            snapshot.copyTo(targetFile, overwrite = true)
            val restored = AppDatabaseFactory.create(context, restoredName)
            try {
                val row = requireNotNull(restored.sourceMigrationDao().getObject("backup-object"))
                val version = requireNotNull(restored.sourceMigrationDao().getVersion("backup-object", 1))
                assertEquals(imported.sourceRef, row.targetRef)
                assertEquals("backup-object", row.objectId)
                assertEquals(1, row.documentVersion)
                assertEquals("library/archive.bin", row.currentPath)
                assertEquals(sourceSha256(raw), row.contentSha256)
                assertArrayEquals(raw, version.bytes)
            } finally {
                restored.close()
            }
        } finally {
            context.deleteDatabase(sourceName)
            context.deleteDatabase(restoredName)
            snapshot.delete()
            db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        }
    }

    @Test
    fun hashMismatchAbortsWithoutLeavingAnyPartialObject() = runBlocking {
        val store = SourceMigrationStore(db)

        val failure = runCatching {
            store.importSnapshot(input(expectedHash = "deadbeef"))
        }.exceptionOrNull()

        assertNotNull(failure)
        assertNull(db.sourceMigrationDao().getObject("object-1"))
        assertEquals(0, db.sourceMigrationDao().versionCount("object-1"))
    }
}
