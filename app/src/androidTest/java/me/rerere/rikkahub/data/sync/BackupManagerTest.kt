package me.rerere.rikkahub.data.sync

import kotlinx.coroutines.cancel
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.opening.OpeningEnvironment
import me.rerere.rikkahub.data.opening.OpeningChoice
import me.rerere.rikkahub.data.opening.OpeningMode
import me.rerere.rikkahub.data.opening.OpeningPreferences
import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.AppLocalSearchState
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.db.entity.MAILBOX_DRAFT_SOURCE
import me.rerere.rikkahub.data.db.entity.MailboxEnvelopeMetadata
import me.rerere.rikkahub.data.db.entity.MailboxLetterLifecycle
import me.rerere.rikkahub.data.db.entity.MailboxSourceDescriptor
import me.rerere.rikkahub.data.db.entity.mailboxEnvelope
import me.rerere.rikkahub.data.db.entity.mailboxLifecycle
import me.rerere.rikkahub.data.db.entity.mailboxSentAt
import me.rerere.rikkahub.data.db.entity.mailboxSourceRef
import me.rerere.rikkahub.data.db.entity.ActivityJournalEntity
import me.rerere.rikkahub.data.db.entity.ActorCapabilityGrantEntity
import me.rerere.rikkahub.data.db.entity.CrossAppConfirmationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationAttemptEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationResultEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.MessageReaction
import me.rerere.rikkahub.data.repository.decodeMessageNodePayload
import me.rerere.rikkahub.data.repository.encodeMessageNodePayload
import me.rerere.rikkahub.data.repository.NavigationOriginRepository
import me.rerere.rikkahub.data.repository.NavigationSourceState
import me.rerere.rikkahub.data.repository.NavigationTarget
import me.rerere.rikkahub.data.repository.RecoveryReconcileReason
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.data.db.entity.HomeMaintenanceIncidentEntity
import me.rerere.rikkahub.data.db.entity.SharedStateEventEntity
import me.rerere.rikkahub.data.db.entity.SharedStateKinds
import me.rerere.rikkahub.data.model.MemoryAccessMode
import me.rerere.rikkahub.ui.pages.chat.ExportOptions
import me.rerere.rikkahub.ui.pages.chat.writeMarkdownExport
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.web.dto.toDto
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class BackupManagerTest {
    private lateinit var directory: File
    private lateinit var context: Context
    private lateinit var liveDatabase: AppDatabase
    private lateinit var manager: BackupManager

    @Before fun setUp() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        directory = Files.createTempDirectory(app.cacheDir.toPath(), "backup-manager-test-").toFile()
        context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getDataDir(): File = directory
            override fun getCodeCacheDir(): File = File(directory, "code-cache").apply { mkdirs() }
            override fun getExternalFilesDirs(type: String?): Array<File> = emptyArray()
            override fun getExternalMediaDirs(): Array<File> = emptyArray()
            override fun getFilesDir() = File(directory, "files").apply { mkdirs() }
            override fun getCacheDir() = File(directory, "cache").apply { mkdirs() }
            override fun getNoBackupFilesDir() = File(directory, "no-backup").apply { mkdirs() }
            override fun getDatabasePath(name: String): File = if (File(name).isAbsolute) File(name)
                else File(directory, "databases/$name").also { it.parentFile!!.mkdirs() }
        }
        BackupRecoveryKeyStore(context).save(BackupRecoveryCode.generate())
        liveDatabase = AppDatabaseFactory.create(context)
        liveDatabase.openHelper.writableDatabase.execSQL("CREATE TABLE backup_probe (text TEXT)")
        liveDatabase.openHelper.writableDatabase.execSQL("INSERT INTO backup_probe VALUES ('live')")
        manager = BackupManager(context, liveDatabase, GlobalContext.get().get<SettingsStore>(), JsonInstant)
    }

    @After fun tearDown() {
        liveDatabase.close()
        directory.deleteRecursively()
    }

    @Test fun preparationUsesRealBackupManagerAndNeverMislabelsInventoryAsComplete() = runBlocking {
        val scope = AppScope()
        try {
            val disk = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = scope) {
                File(directory, "preparation.preferences_pb")
            }
            val localSettings = SettingsStore(disk, scope)
            val backup = BackupManager(context, liveDatabase, localSettings, JsonInstant)
            val attachment = File(context.filesDir, "upload/synthetic-unexported.txt")
            attachment.parentFile!!.mkdirs()
            attachment.writeText("retained-but-not-yet-captured")
            val phases = mutableListOf<String>()
            val start = android.os.SystemClock.elapsedRealtime()
            val result = afterSyntheticStartupIdle { backup.createMigrationPreparation { phases.add(it) } }
            try {
                assertTrue(result.archive.isFile && result.archive.length() > 0)
                assertTrue(result.blockers > 0)
                ProtectedBackupArchive.read(result.archive, context.cacheDir,
                    { BackupRecoveryKeyStore(context).read() }, requireProtected = true) { zip ->
                    val manifest = JsonInstant.decodeFromString<MigrationPreparationManifest>(
                        zip.getInputStream(zip.getEntry(MigrationPreparationManifest.ENTRY)).bufferedReader().use { it.readText() })
                    assertFalse(manifest.migrationReady)
                    assertEquals(result.blockers, manifest.blockers.size)
                    assertTrue(manifest.inventory.map { it.domain }.containsAll(
                        MigrationPreparationCollector.expectedTables.map { "room/$it" }))
                    assertNull(zip.getEntry(DatabaseBackup.ARCHIVE_DATABASE))
                    assertEquals(setOf("mailbox/copy-inventory", "cutoff/count-only"), manifest.parts.map { it.domain }.toSet())
                    val proofPart = manifest.parts.first { it.domain == "cutoff/count-only" }
                    val proof = JsonInstant.decodeFromString<MigrationCutoffReceipt>(
                        zip.getInputStream(zip.getEntry(proofPart.entry)).bufferedReader().use { it.readText() })
                    assertEquals(manifest.generation, proof.generation)
                    assertFalse(proof.allWritersProven)
                    assertTrue(proof.localInputs.databaseSnapshotStaged)
                    assertTrue(proof.localInputs.declaredRawInputs > 0)
                    assertTrue(proof.localInputs.missingRequiredRawInputs > 0)
                    assertFalse(proof.localInputs.scopeComplete)
                    for (receipt in manifest.parts) {
                        val bytes = zip.getInputStream(zip.getEntry(receipt.entry)).use { it.readBytes() }
                        assertEquals(receipt.bytes, bytes.size.toLong())
                        assertEquals(receipt.sha256, java.security.MessageDigest.getInstance("SHA-256")
                            .digest(bytes).joinToString("") { "%02x".format(it) })
                    }
                }
                assertTrue(runCatching { backup.stageRestore(result.archive, BackupSelection.all()) }.isFailure)
                assertFalse(phases.isEmpty())
                liveDatabase.openHelper.readableDatabase.query("SELECT text FROM backup_probe").use {
                    assertTrue(it.moveToFirst()); assertEquals("live", it.getString(0))
                }
                println("MIGRATION_PREPARATION_SYNTHETIC_EMPTY_MS=" + (android.os.SystemClock.elapsedRealtime() - start))
            } finally {
                result.archive.delete()
            }
        } finally { scope.cancel() }
    }

    @Test fun preparationNeverPublishesUnclassifiedOrdinaryMaterialWhenMailExists() = runBlocking {
        val scope = AppScope()
        val marker = "SYNTHETIC_UNOPENED_PRIVATE_MAIL_BODY"
        liveDatabase.mailboxLetterDao().insert(mailboxLetter("fixture-sealed", marker).copy(
            unlockAt = System.currentTimeMillis() + 24 * 60 * 60 * 1000L,
        ))
        val fakePrivate = File(context.noBackupFilesDir,
            "private-journal-v1/${java.util.UUID.randomUUID()}/${java.util.UUID.randomUUID()}.a1")
        fakePrivate.parentFile!!.mkdirs()
        fakePrivate.writeText("SYNTHETIC_PRIVATE_JOURNAL_MARKER_DO_NOT_READ")
        try {
            val disk = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = scope) {
                File(directory, "sealed-preparation.preferences_pb")
            }
            val localSettings = SettingsStore(disk, scope)
            val backup = BackupManager(context, liveDatabase, localSettings, JsonInstant)
            val result = afterSyntheticStartupIdle { backup.createMigrationPreparation {} }
            try {
                ProtectedBackupArchive.read(result.archive, context.cacheDir,
                    { BackupRecoveryKeyStore(context).read() }, requireProtected = true) { zip ->
                    val manifest = JsonInstant.decodeFromString<MigrationPreparationManifest>(
                        zip.getInputStream(zip.getEntry(MigrationPreparationManifest.ENTRY)).bufferedReader().use { it.readText() })
                    assertFalse(manifest.migrationReady)
                    assertTrue("SEALED_MAIL_AND_SOURCE_PARTITION_NOT_VERIFIED" in manifest.blockers)
                    assertTrue("PRIVATE_JOURNAL_ACTOR_CONSENT_AND_DESTINATION_REQUIRED" in manifest.blockers)
                    assertFalse(manifest.parts.any { it.domain.startsWith("journals/") || it.domain in setOf("settings/portable", "settings/origin-metadata", "preferences/historical-only") })
                    for (entry in zip.entries().toList()) {
                        val bytes = zip.getInputStream(entry).use { it.readBytes() }.decodeToString()
                        assertFalse(bytes.contains(marker))
                        assertFalse(bytes.contains("SYNTHETIC_PRIVATE_JOURNAL_MARKER_DO_NOT_READ"))
                    }
                }
                assertTrue(liveDatabase.openHelper.readableDatabase.query("SELECT body FROM mailbox_letters WHERE id='fixture-sealed'").use {
                    it.moveToFirst() && it.getString(0) == marker
                })
            } finally { result.archive.delete() }
        } finally { scope.cancel() }
    }

    @Test(timeout = 480_000) fun fullBackupTwentyThousandSyntheticNodesAndCompressedMediaMeasuresActualPath() = runBlocking {
        val conversationId = Uuid.random().toString()
        liveDatabase.conversationDao().insert(ConversationEntity(
            id = conversationId, assistantId = Uuid.random().toString(), title = "Synthetic workload",
            nodes = "[]", createAt = 1, updateAt = 1, chatSuggestions = "[]", isPinned = false,
        ))
        val db = liveDatabase.openHelper.writableDatabase
        val plainText = "synthetic-history-" + "日常记录".repeat(45)
        val marker = "private-vault-synthetic-guard"
        db.beginTransaction()
        try {
            for (i in 0 until 20_000) {
                val message = UIMessage.assistant(plainText + i)
                val projected = if (i % 5 != 0) message else message.copy(parts = listOf(
                    UIMessagePart.Text(plainText), UIMessagePart.Tool("private", "infoset_vault_read",
                        marker, listOf(UIMessagePart.Text(marker)))))
                val raw = JsonInstant.encodeToString(listOf(projected))
                db.execSQL("INSERT INTO message_node (rowid,id,conversation_id,node_index,messages,select_index) VALUES (?,?,?,?,?,0)",
                    arrayOf<Any>(i - 1L, Uuid.random().toString(), conversationId, i, raw))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        val media = File(context.filesDir, "upload/synthetic.jpg")
        media.parentFile!!.mkdirs()
        val fixture = ByteArray(8 * 1024 * 1024).also { java.util.Random(1253L).nextBytes(it) }
        media.writeBytes(fixture)
        val started = android.os.SystemClock.elapsedRealtime()
        val file = manager.createBackup(BackupSelection.all())
        val archiveMs = android.os.SystemClock.elapsedRealtime() - started
        try {
            readBackup<Unit>(file) { zip ->
                val payload = zip.getInputStream(requireNotNull(zip.getEntry(DatabaseBackup.ARCHIVE_DATABASE))).use { it.readBytes() }
                assertFalse(payload.toString(Charsets.ISO_8859_1).contains(marker))
                val copy = File(directory, "perf-restored.db").apply { writeBytes(payload) }
                withRoom(copy) { restored -> assertEquals(20_000, rowCount(restored, "message_node")) }
                assertArrayEquals(fixture, zip.getInputStream(requireNotNull(zip.getEntry("upload/synthetic.jpg"))).use { it.readBytes() })
            }
            val verifyStart = android.os.SystemClock.elapsedRealtime()
            val target = File(directory, "verified-perf.zip")
            BackupDocumentWriter.writeVerified(file, { target.outputStream() }, { target.inputStream() })
            val verifyMs = android.os.SystemClock.elapsedRealtime() - verifyStart
            File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
                "v1253-backup-performance.json").writeText(
                """{"nodes":20000,"fixtureMediaBytes":${fixture.size},"archiveMs":$archiveMs,"verifiedSaveMs":$verifyMs,"archiveBytes":${file.length()}}""")
            println("MIGRATION_PERF_SYNTHETIC_20000_NODES_8MIB archiveMs=$archiveMs verifyMs=$verifyMs bytes=${file.length()}")
        } finally { file.delete() }
    }

    @Test fun oldSideDraftPreservesTypedCellsAndRejectsAnUnknownTable() = runBlocking {
        val db = liveDatabase.openHelper.writableDatabase
        val blob = byteArrayOf(0, 1, -1, 42)
        // Fixture includes NULL vs empty, UTF-8 text containing U+0000, BLOB,
        // i64 beyond JavaScript precision and an exact floating point value.
        db.execSQL("INSERT INTO memory_atom (id,memory_id,statement,importance,occurred_at,created_at,updated_at) VALUES (?,?,?,?,?,?,?)",
            arrayOf<Any>("fixture-atom", "", "海豹\u0000星光", 0.125, 9007199254740993L, 0L, -5L))
        db.execSQL("INSERT INTO source_document_version (object_id,document_version,source_binding_id,source_repo,source_path,git_commit,blob_sha,content_sha256,source_kind,target_kind,bytes,byte_count,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
            arrayOf<Any>("fixture-source", 1, "none", "fixture", "fixture.txt", "", "", "", "test", "test", blob, 4L, 0L))
        val invalid = File(context.cacheDir, "unknown-draft.db")
        val valid = File(context.cacheDir, "supported-draft.db")
        DatabaseBackup.createSnapshot(db, invalid)
        val generation = java.util.UUID.randomUUID().toString()
        assertTrue(runCatching { MigrationLegacyRowDraft.withGroups(context, invalid, generation) { _, _ -> Unit } }.isFailure)
        // Test probe is synthetic only. The production draft rejects unknown
        // tables and never deletes them; remove it only in this test fixture.
        db.execSQL("DROP TABLE backup_probe")
        DatabaseBackup.createSnapshot(db, valid)
        MigrationLegacyRowDraft.withGroups(context, valid, generation) { groups, counts ->
            assertEquals(70, counts.size)
            assertEquals(1L, counts["memory_atom"])
            assertEquals(1L, counts["source_document_version"])
            var decoded = 0
            for (group in groups) {
                val output = java.io.ByteArrayOutputStream()
                group(java.io.DataOutputStream(output))
                java.io.DataInputStream(output.toByteArray().inputStream()).use { input ->
                    assertEquals(MigrationLegacyRowDraft.FORMAT, input.readUTF())
                    assertEquals(generation, input.readUTF())
                    assertEquals(64, input.readInt())
                    val table = input.readUTF()
                    assertTrue(input.readUTF() in setOf("HISTORICAL_NO_REPLAY", "SOURCE_FACT_NOT_ACTIVATABLE"))
                    val columns = List(input.readInt()) { input.readUTF() }
                    val rows = input.readInt()
                    if (table != "memory_atom" && table != "source_document_version") return@use
                    assertEquals(1, rows)
                    input.readLong() // Rowid is evidence, not product identity.
                    val cells = columns.associateWith {
                        when (input.readUnsignedByte()) {
                            0 -> null
                            1 -> input.readLong()
                            2 -> java.lang.Double.longBitsToDouble(input.readLong())
                            3, 4 -> ByteArray(input.readInt()).also(input::readFully)
                            else -> error("Unknown typed draft cell")
                        }
                    }
                    if (table == "memory_atom") {
                        assertArrayEquals("海豹\u0000星光".toByteArray(), cells["statement"] as ByteArray)
                        assertArrayEquals(byteArrayOf(), cells["memory_id"] as ByteArray)
                        assertNull(cells["place"])
                        assertEquals(0.125, cells["importance"])
                        assertEquals(9007199254740993L, cells["occurred_at"])
                        assertEquals(-5L, cells["updated_at"])
                    } else assertArrayEquals(blob, cells["bytes"] as ByteArray)
                    assertEquals(-1, input.read())
                    decoded++
                }
            }
            assertEquals(2, decoded)
        }
    }

    @Test fun skillsRoundTripAndPruneMissingNames() = runBlocking {
        val scope = AppScope()
        try {
            val disk = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = scope) {
                File(directory, "isolated.preferences_pb")
            }
            val store = SettingsStore(disk, scope)
            val actor = store.awaitLoaded().assistants.first()
            val skills = me.rerere.rikkahub.data.skills.SkillManager(context, store)
            val draft = me.rerere.rikkahub.data.skills.SkillValidator.composeDraft(
                "sample", "summary", "instructions [read](references/one.md)",
            )
            assertTrue(skills.createSkill("sample", draft) != null)
            assertTrue(skills.createSkill("sample", draft) == null)
            assertFalse(skills.saveSkillFile("sample", "SKILL.md", draft.replace("sample", "other")))
            assertTrue(skills.saveSkillFile("sample", "references/one.md", "one"))
            assertTrue(skills.saveSkillFile("sample", "scripts/sub/example.txt", "two"))
            assertTrue(skills.saveSkillFile("sample", "assets/color.txt", "three"))
            assertTrue(skills.findSkill("skill-creator")?.builtin == true)
            store.update { it.copy(assistants = listOf(actor.copy(enabledSkills = setOf("sample", "missing")))) }
            skills.pruneOrphanedEnabledSkills()
            val backup = BackupManager(context, liveDatabase, store, JsonInstant)
            val archive = backup.createBackup(BackupSelection.all())
            assertTrue(skills.deleteSkill(requireNotNull(skills.findSkill("sample"))))
            assertTrue(store.awaitLoaded().assistants.first().enabledSkills.isEmpty())
            backup.stageRestore(archive, BackupSelection.all())
            val staged = File(context.noBackupFilesDir, "backup-restore/pending/settings.json")
            val restored = JsonInstant.decodeFromString<Settings>(staged.readText())
            assertEquals(setOf("sample"), restored.assistants.first().enabledSkills)
            // Keep the instrumentation process's real preferences untouched.
            assertTrue(staged.delete())
            liveDatabase.close()
            assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
            liveDatabase = AppDatabaseFactory.create(context)
            store.update { restored }
            val sample = skills.pruneOrphanedEnabledSkills().single { it.name == "sample" }
            assertEquals(draft, sample.skillFile.readText())
            assertEquals("one", sample.skillDir.resolve("references/one.md").readText())
            assertEquals("two", sample.skillDir.resolve("scripts/sub/example.txt").readText())
            assertEquals("three", sample.skillDir.resolve("assets/color.txt").readText())
            assertEquals(setOf("sample"), store.awaitLoaded().assistants.first().enabledSkills)
        } finally {
            scope.cancel()
        }
    }

    @Test fun oldArchiveIgnoresShmAndLeavesLiveDatabaseUntouchedUntilStartup() = runBlocking {
        val source = File(directory, "source")
        val archive = File(directory, "legacy.zip")
        withRoom(source) { room ->
            val db = room.openHelper.writableDatabase
            db.execSQL("CREATE TABLE backup_probe (text TEXT)")
            DatabaseBackup.checkpoint(db)
            db.query("PRAGMA wal_autocheckpoint=0").use { assertTrue(it.moveToFirst()) }
            db.execSQL("INSERT INTO backup_probe VALUES ('archived')")
            ZipOutputStream(archive.outputStream()).use { zip ->
                addFile(zip, DatabaseBackup.ARCHIVE_DATABASE, source)
                addFile(zip, DatabaseBackup.WAL, File(source.path + "-wal"))
                zip.putNextEntry(ZipEntry(DatabaseBackup.SHM))
                zip.write("deliberately invalid SHM".toByteArray())
                zip.closeEntry()
            }
        }
        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        assertEquals("live", probe(liveDatabase))
        val staged = File(context.noBackupFilesDir, "backup-restore/pending/payload/database/rikka_hub")
        assertTrue(staged.isFile)
        assertFalse(File(staged.path + "-wal").exists())
        assertFalse(File(staged.path + "-shm").exists())
        liveDatabase.close()
        BackupManager.applyPendingRestore(context, JsonInstant)
        liveDatabase = AppDatabaseFactory.create(context)
        assertEquals("archived", probe(liveDatabase))
        readBackup(archive) { assertTrue(it.getEntry(DatabaseBackup.SHM) != null) }
    }

    @Test fun newArchiveContainsStandaloneDatabaseAndNoWalOrShm() = runBlocking {
        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        readBackup(archive) { zip ->
            assertTrue(zip.getEntry("settings.json") != null)
            assertTrue(zip.getEntry(DatabaseBackup.ARCHIVE_DATABASE) != null)
            assertEquals(null, zip.getEntry(DatabaseBackup.WAL))
            assertEquals(null, zip.getEntry(DatabaseBackup.SHM))
        }
        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        assertEquals("live", probe(liveDatabase))
    }

    @Test(timeout = 120_000) fun chatGptArchiveOriginSurvivesWholeHouseBackupRestore() = runBlocking {
        val conversationId = Uuid.random().toString()
        val nodeId = Uuid.random().toString()
        val message = UIMessage.user("chatgptbackupprobe").copy(
            annotations = listOf(
                UIMessageAnnotation.ArchiveOrigin(
                    source = "chatgpt",
                    sourceConversationId = "source-conversation-1",
                    sourceConversationTitle = "Original window",
                    sourceNodeId = "source-node-1",
                    sourceMessageId = "source-message-1",
                    sourceParentNodeId = "source-parent-1",
                    sourceChildNodeIds = listOf("source-child-1"),
                    sourceBranchIds = listOf("source-branch-1"),
                    selectedBranch = true,
                    sourceOrder = 17,
                    sourceTime = "2026-12-03T07:00:00Z",
                    sourceTimeEpochMillis = 1_764_742_800_000L,
                    sourceTimePrecision = ArchiveTimePrecision.EXACT,
                    frontend = "ChatGPT",
                )
            ),
        )
        liveDatabase.conversationDao().insert(
            ConversationEntity(
                id = conversationId,
                assistantId = Uuid.random().toString(),
                title = "Original window",
                nodes = "[]",
                createAt = 1,
                updateAt = 1,
                chatSuggestions = "[]",
                isPinned = false,
            )
        )
        liveDatabase.messageNodeDao().insert(
            MessageNodeEntity(
                id = nodeId,
                conversationId = conversationId,
                nodeIndex = 0,
                messages = JsonInstant.encodeToString(listOf(message)),
                selectIndex = 0,
            )
        )

        val archive = manager.createBackup(includeDatabase = true, includeFiles = true)
        liveDatabase.conversationDao().deleteAll()
        assertTrue(liveDatabase.messageNodeDao().getNodesOfConversation(conversationId).isEmpty())
        manager.stageRestore(archive, includeDatabase = true, includeFiles = true)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restoredRow = liveDatabase.messageNodeDao().getNodesOfConversation(conversationId).single()
        val restored = JsonInstant.decodeFromString<List<UIMessage>>(restoredRow.messages).single()
        val origin = restored.annotations.filterIsInstance<UIMessageAnnotation.ArchiveOrigin>().single()
        assertEquals("chatgptbackupprobe", restored.toText())
        assertEquals("source-conversation-1", origin.sourceConversationId)
        assertEquals("source-node-1", origin.sourceNodeId)
        assertEquals("source-message-1", origin.sourceMessageId)
        assertEquals(listOf("source-branch-1"), origin.sourceBranchIds)
        assertEquals(ArchiveTimePrecision.EXACT, origin.sourceTimePrecision)
    }

    @Test(timeout = 120_000)
    fun d17_memoryGalaxyChangeAndUndoSurviveWholeHouseBackupRestore() = runBlocking {
        val library = "test:backup-memory-universe"
        val service = MemoryGalaxyService(liveDatabase)
        service.create(
            library = library,
            actor = UniverseActor.User,
            name = "Before backup",
            id = "backup-galaxy",
        )
        val rename =
            service.rename(
                library = library,
                actor = UniverseActor.User,
                galaxyId = "backup-galaxy",
                name = "After rename",
                expectedRevision = 1,
            )
        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        service.rename(
            library = library,
            actor = UniverseActor.User,
            galaxyId = "backup-galaxy",
            name = "Changed after backup",
            expectedRevision = 2,
        )
        assertEquals("Changed after backup", liveDatabase.memoryGalaxyDao().getGalaxy("backup-galaxy")?.name)

        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        assertEquals("After rename", liveDatabase.memoryGalaxyDao().getGalaxy("backup-galaxy")?.name)
        assertEquals(rename.changeId, liveDatabase.memoryUniverseDao().change(rename.changeId)?.id)
        val restoredService = MemoryGalaxyService(liveDatabase)
        restoredService.undo(
            library = library,
            actor = UniverseActor.User,
            changeId = rename.changeId,
        )
        assertEquals("Before backup", liveDatabase.memoryGalaxyDao().getGalaxy("backup-galaxy")?.name)
        assertTrue(liveDatabase.memoryUniverseDao().change(rename.changeId)?.undoneByChangeId != null)
    }

    @Test fun openingSettingsRoundTripThroughSettingsOnlyArchive() = runBlocking {
        val store = GlobalContext.get().get<SettingsStore>()
        val original = store.awaitLoaded()
        val launchCount = store.launchCountFlow.first()
        val readerScope = AppScope()
        val chosen = OpeningPreferences(OpeningChoice("train", OpeningMode.FIXED),
            OpeningEnvironment.SNOW_NIGHT, OpeningMode.REAL_WEATHER)
        try {
            store.update { it.copy(infoOsSettings = it.infoOsSettings.copy(opening = chosen)) }
            val selection = BackupSelection(categories = listOf(BackupCategory.SETTINGS))
            val archive = manager.createBackup(selection)
            val legacy = File(directory, "legacy-opening.zip")
            ZipOutputStream(legacy.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("settings.json"))
                zip.write("""{"infoOsSettings":{"boldText":true,"opening":{"weather":{"id":"snowdawn","mode":"FIXED"},"trace":{"id":"scraps","mode":"AI"}}}}""".toByteArray())
                zip.closeEntry()
            }
            manager.stageRestore(legacy, selection)
            assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
            val restored = SettingsStore(context, readerScope).awaitLoaded().infoOsSettings
            assertEquals(OpeningEnvironment.SNOW_DAY, restored.opening.environment)
            assertEquals(OpeningMode.FIXED, restored.opening.environmentMode)
            assertTrue(restored.boldText)
            store.update { it.copy(infoOsSettings = it.infoOsSettings.copy(opening = OpeningPreferences())) }
            manager.stageRestore(archive, selection)
            val staged = File(context.noBackupFilesDir, "backup-restore/pending/settings.json")
            assertEquals(chosen, JsonInstant.decodeFromString<Settings>(staged.readText()).infoOsSettings.opening)
            assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
            val reopened = SettingsStore(context, readerScope)
            assertEquals(chosen, reopened.awaitLoaded().infoOsSettings.opening)
        } finally {
            readerScope.cancel()
            store.update { it.copy(infoOsSettings = it.infoOsSettings.copy(opening = original.infoOsSettings.opening)) }
            SettingsStore.restoreBeforeInitialization(context, original, launchCount)
        }
    }

    @Test fun settingsBackupStagesAppLocalSearchNavigationStateWithoutResults() = runBlocking {
        val settingsStore = GlobalContext.get().get<SettingsStore>()
        val originalInfoOs = settingsStore.awaitLoaded().infoOsSettings
        try {
            settingsStore.update { settings ->
                settings.copy(
                    infoOsSettings = settings.infoOsSettings.copy(
                        appLocalSearchStates = listOf(
                            AppLocalSearchState(
                                actorId = "human:user",
                                appId = "infoset.chat",
                                query = "nest",
                                mode = "TEXT:CURRENT_ASSISTANT:RELEVANCE",
                                anchorKey = "message-7",
                                updatedAt = 7L,
                            )
                        )
                    )
                )
            }
            val selection = BackupSelection(categories = listOf(BackupCategory.SETTINGS))
            val archive = manager.createBackup(selection)
            readBackup(archive) { zip ->
                val restored = JsonInstant.decodeFromString<Settings>(
                    zip.getInputStream(zip.getEntry("settings.json")).readBytes().decodeToString()
                )
                assertEquals("nest", restored.infoOsSettings.appLocalSearchStates.single().query)
                assertEquals("message-7", restored.infoOsSettings.appLocalSearchStates.single().anchorKey)
            }

            manager.stageRestore(archive, selection)
            val staged = File(context.noBackupFilesDir, "backup-restore/pending/settings.json")
            val restored = JsonInstant.decodeFromString<Settings>(staged.readText())
            assertEquals("infoset.chat", restored.infoOsSettings.appLocalSearchStates.single().appId)
            assertFalse(staged.readText().contains("search_results"))
        } finally {
            settingsStore.update { it.copy(infoOsSettings = originalInfoOs) }
        }
    }

    @Test(timeout = 120_000)
    fun mailboxDraftAndSentLifecycleSurviveSelectiveRestore() = runBlocking {
        val draftMeta = MailboxEnvelopeMetadata(
            lifecycle = MailboxLetterLifecycle.DRAFT,
            authorId = "assistant:aire",
            recipientId = "user:self",
            updatedAt = 2_000,
            sourceDescriptor = MailboxSourceDescriptor(
                sourceType = "github",
                externalId = "fixture-draft",
                contentHash = "hash-fixture-draft",
                sourcePath = "old/place/fixture.md",
            ),
        )
        val sentMeta = draftMeta.copy(
            lifecycle = MailboxLetterLifecycle.SENT,
            updatedAt = 3_000,
            sentAt = 3_000,
        )
        liveDatabase.mailboxLetterDao().insert(
            MailboxLetterEntity(
                id = "backup-draft",
                title = "待寄出",
                summary = null,
                salutation = null,
                body = "draft backup body",
                signature = null,
                unlockAt = 0,
                writtenAt = 1_000,
                openedAt = null,
                source = MAILBOX_DRAFT_SOURCE,
                sourceRef = mailboxSourceRef(draftMeta),
            )
        )
        liveDatabase.mailboxLetterDao().insert(
            MailboxLetterEntity(
                id = "backup-sent",
                title = "已寄出",
                summary = null,
                salutation = null,
                body = "sent backup body",
                signature = null,
                unlockAt = 8_000,
                writtenAt = 1_000,
                openedAt = null,
                source = "assistant_sent",
                sourceRef = mailboxSourceRef(sentMeta),
            )
        )
        val selection = BackupSelection(
            categories = listOf(BackupCategory.APP_DATA),
            appIds = listOf(InfoSetBackupApp.MAILBOX.appId),
        )
        val archive = manager.createBackup(selection)
        liveDatabase.openHelper.writableDatabase.execSQL(
            "DELETE FROM mailbox_letters WHERE id IN ('backup-draft','backup-sent')"
        )

        manager.stageRestore(archive, selection)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restoredDraft = liveDatabase.mailboxLetterDao().getLetter("backup-draft")!!
        val restoredSent = liveDatabase.mailboxLetterDao().getLetter("backup-sent")!!
        assertEquals(MailboxLetterLifecycle.DRAFT, restoredDraft.mailboxLifecycle())
        assertEquals("draft backup body", restoredDraft.body)
        assertEquals("old/place/fixture.md", restoredDraft.mailboxEnvelope()!!.sourceDescriptor!!.sourcePath)
        assertEquals(MailboxLetterLifecycle.SENT, restoredSent.mailboxLifecycle())
        assertEquals(3_000L, restoredSent.mailboxSentAt())
        assertEquals(8_000L, restoredSent.unlockAt)
        assertEquals("sent backup body", restoredSent.body)
    }

    @Test(timeout = 120_000) fun logicalSingleAppFingerprintIgnoresSQLiteHeaderAndDetectsRowChanges() = runBlocking {
        liveDatabase.mailboxLetterDao().insert(mailboxLetter("fingerprint-letter", "first"))
        val appId = InfoSetBackupApp.MAILBOX.appId
        val archive = manager.createBackup(BackupSelection(listOf(BackupCategory.APP_DATA), listOf(appId)))
        try {
            val first = File(directory, "fingerprint-first.db")
            val second = File(directory, "fingerprint-second.db")
            readBackup(archive) { zip ->
                zip.getInputStream(requireNotNull(zip.getEntry(DatabaseBackup.ARCHIVE_DATABASE))).use { input ->
                    first.outputStream().use { input.copyTo(it) }
                }
            }
            first.copyTo(second)
            withRoom(second) { room ->
                room.openHelper.writableDatabase.execSQL("PRAGMA application_id=1234")
            }
            assertFalse(first.readBytes().contentEquals(second.readBytes()))
            val baseline = SelectiveDatabaseRestore.fingerprint(context, first, appId)
            assertEquals(baseline, SelectiveDatabaseRestore.fingerprint(context, second, appId))
            withRoom(second) { room ->
                room.openHelper.writableDatabase.execSQL(
                    "UPDATE mailbox_letters SET body = ? WHERE id = ?", arrayOf("second", "fingerprint-letter"))
            }
            assertNotEquals(baseline, SelectiveDatabaseRestore.fingerprint(context, second, appId))
        } finally {
            archive.delete()
        }
    }

    @Test(timeout = 120_000) fun singleAppExportContainsOnlyCanonicalAppRows() = runBlocking {
        liveDatabase.mailboxLetterDao().insert(mailboxLetter("mailbox-export", "mailbox-secret"))
        liveDatabase.dynamicPostDao().insertPost(
            DynamicPostEntity(
                id = "now-private",
                authorId = "assistant:aire",
                authorLabel = "Aire",
                body = "must not enter mailbox export",
                status = DynamicPostStatuses.PUBLISHED,
                publishedAt = 2,
                sourceKind = "TEST",
                createdAt = 2,
                updatedAt = 2,
            )
        )
        liveDatabase.openHelper.writableDatabase.execSQL(
            """
            INSERT INTO message_fts(text, node_id, message_id, conversation_id, title, update_at)
            VALUES ('chat-secret', 'node', 'message', 'conversation', '', 0)
            """.trimIndent()
        )
        liveDatabase.objectReferenceDao().insertEdge(
            ObjectReferenceEdgeEntity(
                id = "mailbox-stable-ref",
                ownerActorId = "user:self",
                ownerAppId = "infoset.mailbox",
                ownerObjectType = "letter",
                ownerObjectId = "mailbox-export",
                slotKey = "attachment",
                sourceAppId = "infoset.media",
                sourceObjectType = "photo",
                sourceObjectId = "photo-stable-id",
                createdByActorId = "user:self",
                createdAt = 3,
            )
        )
        liveDatabase.objectReferenceDao().insertEdge(
            ObjectReferenceEdgeEntity(
                id = "now-private-ref",
                ownerActorId = "user:self",
                ownerAppId = "infoset.now",
                ownerObjectType = "post",
                ownerObjectId = "now-private",
                slotKey = "attachment",
                sourceAppId = "infoset.media",
                sourceObjectType = "photo",
                sourceObjectId = "private-photo",
                createdByActorId = "user:self",
                createdAt = 4,
            )
        )

        val snapshots = DomainSnapshots(File(directory, "domain-receipts"), manager)
        val actor = kotlin.uuid.Uuid.random()
        val receipt = snapshots.create(actor, InfoSetBackupApp.MAILBOX.appId)
        assertEquals(receipt, snapshots.inspect(actor, receipt.id))
        val unchanged = snapshots.compareCurrent(actor, receipt.id)
        assertEquals(InfoSetBackupApp.MAILBOX.appId, unchanged.appId)
        assertFalse(unchanged.changed)
        liveDatabase.mailboxLetterDao().insert(mailboxLetter("mailbox-compare-change", "changed-after-snapshot"))
        val changed = snapshots.compareCurrent(actor, receipt.id)
        assertTrue(changed.changed)
        assertEquals(listOf(receipt), snapshots.list(actor))
        assertTrue(runCatching { snapshots.inspect(kotlin.uuid.Uuid.random(), receipt.id) }.isFailure)
        val exported = snapshots.exportFile(actor, receipt.id)
        val target = kotlin.uuid.Uuid.random()
        assertEquals(receipt.sha256, snapshots.receive(target, exported, null).sha256)
        assertTrue(snapshots.list(target).isEmpty())
        assertTrue(runCatching { snapshots.receive(target, exported, "stale-hash") }.isFailure)
        val received = snapshots.receive(target, exported, receipt.sha256)
        assertEquals(received, snapshots.receive(target, exported, receipt.sha256))
        assertEquals(listOf(received), snapshots.list(target))
        assertTrue(runCatching { snapshots.moveToArchive(target, received.id, "stale", false) }.isFailure)
        snapshots.moveToArchive(target, received.id, received.sha256, false)
        assertTrue(snapshots.list(target).isEmpty())
        assertEquals(listOf(received), snapshots.archived(target))
        snapshots.moveToArchive(target, received.id, received.sha256, true)
        assertEquals(received, snapshots.inspect(target, received.id))
        File(File(File(directory, "domain-receipts"), actor.toString()), "${receipt.id}/backup").appendBytes(byteArrayOf(1))
        assertTrue(runCatching { snapshots.inspect(actor, receipt.id) }.isFailure)
        val archive = manager.createBackup(
            BackupSelection(
                categories = listOf(BackupCategory.APP_DATA),
                appIds = listOf(InfoSetBackupApp.MAILBOX.appId),
            )
        )
        readBackup(archive) { zip ->
            assertEquals(null, zip.getEntry("settings.json"))
            val manifest = JsonInstant.decodeFromString<InfoSetBackupManifest>(
                zip.getInputStream(zip.getEntry(InfoSetBackupManifest.ARCHIVE_PATH))
                    .readBytes().decodeToString()
            )
            assertEquals(listOf("infoset.mailbox"), manifest.selection.appIds)
            val snapshot = File(directory, "mailbox-export.db")
            zip.getInputStream(zip.getEntry(DatabaseBackup.ARCHIVE_DATABASE)).use { input ->
                snapshot.outputStream().use(input::copyTo)
            }
            withRoom(snapshot) { room ->
                val mailboxIds = room.openHelper.readableDatabase.query(
                    "SELECT id FROM mailbox_letters ORDER BY id"
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) add(cursor.getString(0))
                    }
                }
                assertEquals(listOf("mailbox-compare-change", "mailbox-export"), mailboxIds)
                assertEquals(0, rowCount(room, "dynamic_post"))
                assertEquals(0, rowCount(room, "navigation_origin"))
                assertEquals(0, rowCount(room, "message_fts"))
                assertEquals(1, rowCount(room, "object_reference_edge"))
                val sourceId = room.openHelper.readableDatabase.query(
                    "SELECT source_object_id FROM object_reference_edge"
                ).use {
                    check(it.moveToFirst())
                    it.getString(0)
                }
                assertEquals("photo-stable-id", sourceId)
            }
        }
    }

    @Test(timeout = 120_000) fun vaultBodyAbsentFromMarkdownWebAndUnzippedChatDatabase() = runBlocking {
        val secret = "vaultfixtureexportquartz"
        val mailSecret = "mailfixturesealedquartz"
        val publicWord = "ordinaryorchardreply"
        val mixed = UIMessage.assistant(publicWord).copy(parts = listOf(
            UIMessagePart.Text(publicWord),
            UIMessagePart.Tool("mail", "mailbox_write_letter", """{"unlock_at":1,"body":"$mailSecret"}""", listOf(UIMessagePart.Text(mailSecret))),
            UIMessagePart.Tool("call", "infoset_vault_read", secret, listOf(UIMessagePart.Text(secret))),
        ), translation = secret)
        val legacy = UIMessage(role = MessageRole.TOOL, parts = listOf(UIMessagePart.Text(secret)))
        val reaction = MessageReaction(
            messageId = mixed.id, actorId = "fixture", actorLabel = "Fixture", emoji = "👍",
        )
        val node = MessageNode(messages = listOf(mixed, legacy), selectIndex = 1, reactions = listOf(reaction))
        val conversation = Conversation(assistantId = Uuid.random(), title = "Fixture", messageNodes = listOf(node))
        for (includeTools in listOf(false, true)) {
            val markdown = writeMarkdownExport(
                context, conversation, node.messages,
                ExportOptions(includeReasoning = true, includeToolCalls = includeTools),
            )
            try {
                val body = markdown.readText()
                assertTrue(body.contains(publicWord))
                assertFalse(body.contains(secret))
                assertFalse(body.contains(mailSecret))
                assertEquals(includeTools, body.contains("未来信 · 请前往信箱查看"))
            } finally {
                markdown.delete()
            }
        }
        val dto = JsonInstant.encodeToString(node.messages.map { it.toDto() })
        assertTrue(dto.contains(publicWord))
        assertFalse(dto.contains(secret))
        assertFalse(dto.contains(mailSecret))

        val messages = encodeMessageNodePayload(node.messages, node.reactions)
        val conversationId = conversation.id.toString()
        liveDatabase.conversationDao().insert(ConversationEntity(
            id = conversationId, assistantId = conversation.assistantId.toString(), title = "Fixture",
            nodes = JsonInstant.encodeToString(listOf(node)), createAt = 1, updateAt = 1,
            chatSuggestions = "[]", isPinned = false,
        ))
        liveDatabase.messageNodeDao().insert(MessageNodeEntity(node.id.toString(), conversationId, 0, messages, 1))
        val db = liveDatabase.openHelper.writableDatabase
        db.execSQL("INSERT INTO backup_probe VALUES (?)", arrayOf(secret))
        db.execSQL("INSERT INTO message_fts(text, node_id, message_id, conversation_id) VALUES (?, 'n', 'm', ?)",
            arrayOf(secret, conversationId))
        val selection = BackupSelection(listOf(BackupCategory.APP_DATA), listOf(InfoSetBackupApp.CHAT.appId))
        val archive = manager.createBackup(selection)
        readBackup(archive) { zip ->
            val snapshot = File(directory, "chat-export.db")
            for (entry in zip.entries().asSequence()) {
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                assertFalse(entry.name, bytes.toString(Charsets.ISO_8859_1).contains(secret))
                assertFalse(entry.name, bytes.toString(Charsets.ISO_8859_1).contains(mailSecret))
                if (entry.name == DatabaseBackup.ARCHIVE_DATABASE) snapshot.writeBytes(bytes)
            }
            withRoom(snapshot) { exported ->
                val restored = exported.messageNodeDao().getNodesOfConversation(conversationId).single()
                assertEquals(node.id.toString(), restored.id)
                assertEquals(1, restored.selectIndex)
                val exportedPayload = decodeMessageNodePayload(restored.messages)
                assertEquals(node.messages.map { it.id }, exportedPayload.messages.map { it.id })
                assertEquals(node.reactions, exportedPayload.reactions)
                assertTrue(restored.messages.contains(publicWord))
                assertTrue(exported.conversationDao().getConversationById(conversationId)!!.nodes.contains(publicWord))
            }
        }
        assertEquals(messages, liveDatabase.messageNodeDao().getNodesOfConversation(conversationId).single().messages)
    }

    @Test(timeout = 120_000) fun fullBackupSealsLegacyVaultAndDropsDerivedIndexWithoutChangingLiveRows() = runBlocking {
        val secret = "vaultfullbackupsyntheticquartz"
        val publicWord = "publicfullbackupfixture"
        val message = UIMessage.assistant(publicWord).copy(parts = listOf(
            UIMessagePart.Text(publicWord),
            UIMessagePart.Tool("private", "infoset_vault_read", secret, listOf(UIMessagePart.Text(secret))),
        ))
        val node = MessageNode(messages = listOf(message))
        val conversationId = Uuid.random().toString()
        liveDatabase.conversationDao().insert(ConversationEntity(
            id = conversationId, assistantId = Uuid.random().toString(), title = "Fixture",
            nodes = JsonInstant.encodeToString(listOf(node)), createAt = 1, updateAt = 1,
            chatSuggestions = "[]", isPinned = false,
        ))
        val raw = encodeMessageNodePayload(node.messages, node.reactions)
        liveDatabase.messageNodeDao().insert(MessageNodeEntity(node.id.toString(), conversationId, 0, raw, 0))
        liveDatabase.openHelper.writableDatabase.execSQL(
            "INSERT INTO message_fts(text, node_id, message_id, conversation_id) VALUES (?, 'n', 'm', ?)",
            arrayOf(secret, conversationId),
        )
        liveDatabase.mailboxLetterDao().insert(mailboxLetter("full-backup-letter", "canonical letter"))
        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        try {
            readBackup(archive) { zip ->
                val snapshot = File(directory, "full-export-test.db")
                val bytes = zip.getInputStream(requireNotNull(zip.getEntry(DatabaseBackup.ARCHIVE_DATABASE))).use { it.readBytes() }
                assertFalse(bytes.toString(Charsets.ISO_8859_1).contains(secret))
                snapshot.writeBytes(bytes)
                withRoom(snapshot) { restored ->
                    val row = restored.messageNodeDao().getNodesOfConversation(conversationId).single()
                    assertTrue(row.messages.contains(publicWord))
                    assertEquals(message.id, decodeMessageNodePayload(row.messages).messages.single().id)
                    assertEquals(1, rowCount(restored, "mailbox_letters"))
                    assertEquals(0, rowCount(restored, "message_fts"))
                }
            }
            assertEquals(raw, liveDatabase.messageNodeDao().getNodesOfConversation(conversationId).single().messages)
        } finally {
            archive.delete()
        }
    }

    @Test(timeout = 120_000) fun unreadableExportHasSafeErrorAndLeavesNoPartialZip() = runBlocking {
        val secret = "privateinvalidfixture"
        val id = Uuid.random().toString()
        liveDatabase.conversationDao().insert(ConversationEntity(id, Uuid.random().toString(), "title", "[]", 1, 1, "[]", false))
        liveDatabase.messageNodeDao().insert(MessageNodeEntity(Uuid.random().toString(), id, 0, secret, 0))
        val selection = BackupSelection(listOf(BackupCategory.APP_DATA), listOf(InfoSetBackupApp.CHAT.appId))
        val error = runCatching { manager.createBackup(selection) }.exceptionOrNull()
        assertEquals("Could not export selected app data", error?.message)
        assertEquals(null, error?.cause)
        assertFalse(context.cacheDir.listFiles().orEmpty().any { it.extension == "zip" })
    }

    @Test(timeout = 120_000) fun selectiveRestoreChangesOnlyChosenApps() = runBlocking {
        liveDatabase.mailboxLetterDao().insert(mailboxLetter("mailbox-selected", "from-backup"))
        liveDatabase.dynamicPostDao().insertPost(
            DynamicPostEntity(
                id = "now-kept",
                authorId = "assistant:aire",
                authorLabel = "Aire",
                body = "before-backup",
                status = DynamicPostStatuses.PUBLISHED,
                publishedAt = 2,
                sourceKind = "TEST",
                createdAt = 2,
                updatedAt = 2,
            )
        )
        val selection = BackupSelection(
            categories = listOf(BackupCategory.APP_DATA),
            appIds = listOf(InfoSetBackupApp.MAILBOX.appId),
        )
        val archive = manager.createBackup(selection)

        liveDatabase.openHelper.writableDatabase.execSQL("DELETE FROM mailbox_letters")
        liveDatabase.mailboxLetterDao().insert(mailboxLetter("mailbox-local", "replace-me"))
        liveDatabase.openHelper.writableDatabase.execSQL(
            "UPDATE dynamic_post SET body = 'after-backup' WHERE id = 'now-kept'"
        )

        manager.stageRestore(archive, BackupSelection.all())
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        assertEquals("from-backup", liveDatabase.mailboxLetterDao()
            .open("mailbox-selected", Long.MAX_VALUE)!!.body)
        assertEquals(null, liveDatabase.mailboxLetterDao()
            .getReferenceAvailability("mailbox-local"))
        assertEquals(
            "after-backup",
            liveDatabase.dynamicPostDao().getPost("now-kept")!!.body,
        )
    }

    @Test(timeout = 120_000) fun repeatedWholeRestoreKeepsPublishedOccurrenceLedger() = runBlocking {
        assertRepeatedRestoreKeepsOccurrence(InfoSetBackupApp.allIds)
    }

    @Test(timeout = 120_000) fun repeatedSelectiveRestoreKeepsPublishedOccurrenceLedger() = runBlocking {
        assertRepeatedRestoreKeepsOccurrence(listOf(InfoSetBackupApp.ACTIVITY.appId, InfoSetBackupApp.NOW.appId))
    }

    private suspend fun assertRepeatedRestoreKeepsOccurrence(appIds: List<String>) {
        liveDatabase.dynamicPostDao().insertPost(
            DynamicPostEntity(
                id = "repeat-restore-post",
                authorId = "assistant:aire",
                authorLabel = "Aire",
                body = "只补发一次",
                status = DynamicPostStatuses.SCHEDULED,
                scheduledAt = 200,
                originalTimeZoneId = "Asia/Shanghai",
                sourceKind = "TEST",
                createdAt = 100,
                updatedAt = 100,
            )
        )
        val selection = BackupSelection(
            categories = listOf(BackupCategory.APP_DATA),
            appIds = appIds,
        )
        val archive = manager.createBackup(selection)

        manager.stageRestore(archive, selection)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)
        RecoverySchedulerRepository(
            database = liveDatabase,
            dao = liveDatabase.recoveryScheduleDao(),
            dynamicPostDao = liveDatabase.dynamicPostDao(),
        ).reconcile(RecoveryReconcileReason.RESTORE, now = 600)
        assertEquals(600L, liveDatabase.dynamicPostDao().getPost("repeat-restore-post")?.publishedAt)

        manager = BackupManager(
            context,
            liveDatabase,
            GlobalContext.get().get<SettingsStore>(),
            JsonInstant,
        )
        manager.stageRestore(archive, selection)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)
        val second = RecoverySchedulerRepository(
            database = liveDatabase,
            dao = liveDatabase.recoveryScheduleDao(),
            dynamicPostDao = liveDatabase.dynamicPostDao(),
        ).reconcile(RecoveryReconcileReason.RESTORE, now = 900)

        assertEquals(0, second.published)
        assertEquals(600L, liveDatabase.dynamicPostDao().getPost("repeat-restore-post")?.publishedAt)
    }

    @Test fun launchCountStaysInSettingsJsonThroughBackupAndStaging() = runBlocking {
        val archive = manager.createBackup(includeDatabase = false, includeFiles = false)
        val archived = readBackup(archive) { zip ->
            launchCountOf(zip.getInputStream(zip.getEntry("settings.json")).readBytes().decodeToString())
        }
        assertTrue(archived != null)
        manager.stageRestore(archive, includeDatabase = false, includeFiles = false)
        val staged = File(context.noBackupFilesDir, "backup-restore/pending/settings.json").readText()
        assertEquals(archived, launchCountOf(staged))
    }

    @Test fun monthlyLifeLetterStaysLockedAndSurvivesBackupRestore() = runBlocking {
        val unlockAt = LocalDate.parse("2027-03-05")
            .atStartOfDay(ZoneId.of("Asia/Shanghai"))
            .toInstant()
            .toEpochMilli()
        val letter = MailboxLetterEntity(
            id = "monthly-life-letter-backup-probe",
            title = "锁定标题",
            summary = "锁定摘要",
            salutation = null,
            body = "完整且不可覆盖的生活信正文。",
            signature = null,
            unlockAt = unlockAt,
            writtenAt = 1L,
            openedAt = null,
            source = "monthly_life_letters",
            sourceRef = "{\"kind\":\"MONTHLY_LIFE_LETTER\"}",
        )
        val dao = liveDatabase.mailboxLetterDao()
        dao.insert(letter)
        val upcoming = dao.observeUpcoming(unlockAt - 1).first().single()
        assertEquals(letter.id, upcoming.id)
        assertEquals(null, dao.getOpened(letter.id, unlockAt - 1))

        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        val keys = BackupRecoveryKeyStore(context)
        val savedCode = keys.read()
        keys.save(BackupRecoveryCode.generate())
        assertTrue(runCatching {
            manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        }.isFailure)
        assertFalse(File(context.noBackupFilesDir, "backup-restore/pending").exists())
        assertNull(dao.getOpened(letter.id, unlockAt - 1))
        assertEquals(letter.id, dao.observeUpcoming(unlockAt - 1).first().single().id)
        keys.save(savedCode)
        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restoredDao = liveDatabase.mailboxLetterDao()
        assertEquals(null, restoredDao.getOpened(letter.id, unlockAt - 1))
        assertEquals(null, restoredDao.getOpened(letter.id, unlockAt))
        assertEquals(letter.id, restoredDao.observeReady(unlockAt).first().single().id)
        val restored = restoredDao.open(letter.id, unlockAt)!!
        assertEquals(unlockAt, restoredDao.open(letter.id, unlockAt + 100)?.openedAt)
        restoredDao.sendFromUser("寄件人的合成原文", unlockAt + 10, "synthetic-recipient", now = unlockAt)
        val sent = restoredDao.observeSentByUser().first().single()
        val original = requireNotNull(restoredDao.getSentByUser(sent.id))
        assertTrue(runCatching { restoredDao.insert(original.copy(body = "替换", unlockAt = unlockAt - 1)) }.isFailure)
        assertEquals(original, restoredDao.getSentByUser(sent.id, "synthetic-recipient"))
        assertEquals(null, restoredDao.getSentByUser(sent.id, "synthetic-other"))
        assertEquals("寄件人的合成原文", original.body)
        assertEquals(null, restoredDao.open(sent.id, unlockAt + 11))
        assertEquals(null, restoredDao.open(sent.id, unlockAt + 11, "synthetic-other"))
        assertEquals(null, restoredDao.open(sent.id, unlockAt + 9, "synthetic-recipient"))
        assertEquals("寄件人的合成原文", restoredDao.open(sent.id, unlockAt + 10, "synthetic-recipient")?.body)
        assertEquals(null, restoredDao.getSentByUser(letter.id))
        assertEquals("monthly_life_letters", restored.source)
        assertEquals("完整且不可覆盖的生活信正文。", restored.body)
        assertEquals(letter.sourceRef, restored.sourceRef)
    }

    @Test fun atomicMemoryKeepsStableIdentityAndNullableEventTimeThroughRestore() = runBlocking {
        val atom = MemoryAtomEntity(
            id = "memory-stable-across-restore",
            memoryId = "assistant",
            statement = "A sparse memory survives a whole-house move",
            occurredAt = null,
            importedAt = 1234,
            surfaceCount = 2,
            lastSurfacedAt = 1500,
            sourceKind = "MARKDOWN",
            sourceRef = "/profile.md",
            createdAt = 1234,
            updatedAt = 1234,
        )
        val trace = MemoryRecallTraceEntity(
            id = "trace-stable-across-restore",
            memoryId = atom.memoryId,
            conversationId = "conversation",
            query = "whole-house move",
            createdAt = 2000,
            tokenBudget = 128,
            injectedContent = atom.statement,
            injectedTokens = 12,
            destination = "ACTIVE_RECALL",
            mode = MemoryAccessMode.ACTIVE_RECALL.name,
            feedback = "HELPFUL",
        )
        val candidate = MemoryRecallCandidateEntity(
            traceId = trace.id,
            atomId = atom.id,
            rank = 1,
            statement = atom.statement,
            sourceSummary = atom.sourceRef,
            totalScore = 0.9,
            lexicalScore = 0.8,
            activationScore = 1.0,
            importanceScore = 0.5,
            injected = true,
            tokenCost = 12,
        )
        val memoryDao = liveDatabase.memoryAtomDao()
        memoryDao.upsertAtom(atom)
        memoryDao.recordRecall(trace, listOf(candidate), listOf(atom.id))

        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restoredDao = liveDatabase.memoryAtomDao()
        val restored = restoredDao.getAtom(atom.id)!!
        assertEquals(atom.id, restored.id)
        assertEquals(atom.statement, restored.statement)
        assertEquals(atom.importedAt, restored.importedAt)
        assertEquals(null, restored.occurredAt)
        assertEquals(1, restored.recallCount)
        assertEquals(2, restored.surfaceCount)
        assertEquals(1500L, restored.lastSurfacedAt)
        assertEquals(trace.id, restoredDao.observeRecentTraces(atom.memoryId).first().single().id)
        assertEquals(MemoryAccessMode.ACTIVE_RECALL.name, restoredDao.getTrace(trace.id)!!.mode)
        assertEquals(candidate.atomId, restoredDao.getCandidates(trace.id).single().atomId)
    }

    @Test fun daddyGrantAndSparseActivitySurviveWholeHouseRestore() = runBlocking {
        val dao = liveDatabase.daddyHomeDao()
        val grant = ActorCapabilityGrantEntity(
            id = "grant-across-restore",
            actorId = "daddy",
            capability = "MEMORY_READ",
            scopeType = "GLOBAL",
            scopeValue = "*",
            grantedBy = "user:hidden",
            executionSource = "INFOSET_UI",
            createdAt = 1_000,
        )
        val activity = ActivityJournalEntity(
            id = "activity-across-restore",
            actorId = "daddy",
            category = "MEMORY",
            title = "Replay a private recall chain",
            executionSource = "INFOSET",
            executionOrganizationRef = null,
            billingSource = null,
            startedAt = 2_000,
            endedAt = 2_500,
            activeDurationMs = 100,
            waitingDurationMs = 400,
            result = "SUCCEEDED",
            createdAt = 2_000,
            updatedAt = 2_500,
        )
        dao.upsertGrant(grant)
        dao.upsertActivity(activity)

        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restoredDao = liveDatabase.daddyHomeDao()
        val restoredGrant = restoredDao.observeGrants("daddy").first().single()
        val restoredActivity = restoredDao.observeActivities("daddy", 0, 10_000).first().single()
        assertEquals(grant.id, restoredGrant.id)
        assertEquals(null, restoredGrant.expiresAt)
        assertEquals(activity.id, restoredActivity.id)
        assertEquals(100L, restoredActivity.activeDurationMs)
        assertEquals(400L, restoredActivity.waitingDurationMs)
        assertEquals(null, restoredActivity.executionOrganizationRef)
        assertEquals(null, restoredActivity.outputRefsJson)
    }

    @Test fun crossAppOperationEvidenceSurvivesWholeHouseRestore() = runBlocking {
        val dao = liveDatabase.crossAppOperationDao()
        val operation = CrossAppOperationEntity(
            id = "operation-across-restore",
            actorId = "assistant:aire",
            originAppId = "infoset.shopping",
            originObjectType = "cart",
            originObjectId = "cart-1",
            actionKey = "checkout",
            payloadJson = "{\"cart_id\":\"cart-1\"}",
            title = "购物结算",
            status = "FAILED",
            riskLevel = "REVERSIBLE_LOW",
            maxAttempts = 2,
            attemptCount = 2,
            failureReason = "wallet unavailable",
            createdAt = 1_000,
            updatedAt = 2_000,
            completedAt = 2_000,
        )
        dao.createOperation(
            operation,
            listOf(
                CrossAppConfirmationEntity(
                    operationId = operation.id,
                    stepKey = "remove_cart_item",
                    targetAppId = "infoset.shopping",
                    riskLevel = "REVERSIBLE_HIGH",
                    status = "APPROVED",
                    requestedAt = 1_000,
                    decidedAt = 1_100,
                    decidedByActorId = "user:self",
                )
            ),
        )
        dao.upsertAttempt(
            CrossAppOperationAttemptEntity(
                operationId = operation.id,
                attemptNumber = 2,
                status = "FAILED",
                failureReason = operation.failureReason,
                startedAt = 1_900,
                finishedAt = 2_000,
            )
        )
        dao.upsertResult(
            CrossAppOperationResultEntity(
                operationId = operation.id,
                originAppId = operation.originAppId,
                originObjectType = operation.originObjectType,
                originObjectId = operation.originObjectId,
                outcome = "FAILED",
                message = "已进入维修队列",
                createdAt = 2_000,
            )
        )
        dao.insertIncident(
            HomeMaintenanceIncidentEntity(
                id = "incident-across-restore",
                operationId = operation.id,
                actorId = operation.actorId,
                originAppId = operation.originAppId,
                reasonCode = "wallet unavailable",
                status = "OPEN",
                createdAt = 2_000,
                updatedAt = 2_000,
            )
        )

        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restoredDao = liveDatabase.crossAppOperationDao()
        val restored = restoredDao.getOperation(operation.id)!!
        assertEquals(operation.id, restored.id)
        assertEquals(2, restored.attemptCount)
        assertEquals("cart-1", restored.originObjectId)
        assertEquals(1, restoredDao.getAttempts(operation.id).size)
        assertEquals("APPROVED", restoredDao.getConfirmations(operation.id).single().status)
        assertEquals("FAILED", restoredDao.getResult(operation.id)!!.outcome)
        assertEquals("incident-across-restore", restoredDao.getIncident(operation.id)!!.id)
    }

    @Test(timeout = 120_000)
    fun activityOnlyBackupRestoresIncidentAttemptRollbackAndDiagnosticEvidence() = runBlocking {
        val dao = liveDatabase.crossAppOperationDao()
        val operation = CrossAppOperationEntity(
            id = "operation-activity-backup",
            actorId = "assistant:aire",
            originAppId = "infoset.calendar",
            actionKey = "repair_calendar",
            payloadJson = "{}",
            title = "修复日历",
            status = "FAILED",
            riskLevel = "REVERSIBLE_LOW",
            maxAttempts = 2,
            attemptCount = 2,
            failureReason = "calendar unavailable",
            createdAt = 1_000,
            updatedAt = 2_000,
            completedAt = 2_000,
        )
        dao.createOperation(operation, emptyList())
        dao.upsertAttempt(
            CrossAppOperationAttemptEntity(
                operationId = operation.id,
                attemptNumber = 2,
                status = "FAILED",
                trigger = "INITIAL",
                failureReason = operation.failureReason,
                rollbackStatus = "ROLLED_BACK",
                rollbackDetail = "transaction rollback",
                startedAt = 1_900,
                finishedAt = 2_000,
            )
        )
        dao.insertIncident(
            HomeMaintenanceIncidentEntity(
                id = "incident-activity-backup",
                operationId = operation.id,
                actorId = operation.actorId,
                originAppId = operation.originAppId,
                reasonCode = "calendar unavailable",
                status = "OPEN",
                diagnosticStatus = "STILL_PRESENT",
                diagnosticReason = "confirmed after restore",
                diagnosedAt = 2_100,
                recoveryAttemptCount = 1,
                recoveryAttemptedAt = 2_200,
                createdAt = 2_000,
                updatedAt = 2_200,
            )
        )
        val selection = BackupSelection(
            categories = listOf(BackupCategory.APP_DATA),
            appIds = listOf(InfoSetBackupApp.ACTIVITY.appId),
        )
        val archive = manager.createBackup(selection)
        val sql = liveDatabase.openHelper.writableDatabase
        sql.execSQL("DELETE FROM home_maintenance_incident")
        sql.execSQL("DELETE FROM cross_app_operation_attempt")
        sql.execSQL("DELETE FROM cross_app_operation")

        manager.stageRestore(archive, selection)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restoredDao = liveDatabase.crossAppOperationDao()
        val attempt = restoredDao.getAttempts(operation.id).single()
        val incident = requireNotNull(restoredDao.getIncident(operation.id))
        assertEquals("ROLLED_BACK", attempt.rollbackStatus)
        assertEquals("transaction rollback", attempt.rollbackDetail)
        assertEquals("STILL_PRESENT", incident.diagnosticStatus)
        assertEquals("confirmed after restore", incident.diagnosticReason)
        assertEquals(1, incident.recoveryAttemptCount)
    }

    @Test fun sharedStateHistoryAndVisibilitySurviveWholeHouseRestore() = runBlocking {
        val mood = SharedStateEventEntity(
            id = "mood-across-restore",
            actorId = "user:self",
            actorLabel = "隐",
            kind = SharedStateKinds.MOOD,
            value = "困困的",
            presetKey = "sleepy",
            intensity = 0.7,
            emoji = "🌙",
            startedAt = 1_000,
            durationMs = 8_000,
            expectedEndAt = 9_000,
            visibleToPartner = true,
            affectsContext = false,
            source = "USER_UI",
            sourceRef = "test",
            createdAt = 1_000,
            updatedAt = 1_000,
        )
        val moment = SharedStateEventEntity(
            id = "moment-across-restore",
            actorId = "user:self",
            actorLabel = "隐",
            kind = SharedStateKinds.MOMENT,
            value = "在床上窝着",
            startedAt = 1_000,
            durationMs = 8_000,
            expectedEndAt = 9_000,
            visibleToPartner = true,
            affectsContext = true,
            source = "USER_UI",
            sourceRef = "test",
            createdAt = 1_000,
            updatedAt = 1_000,
        )
        val dao = liveDatabase.sharedStateDao()
        dao.insert(mood)
        dao.insert(moment)

        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restoredDao = liveDatabase.sharedStateDao()
        val restoredMood = restoredDao.getActive(mood.actorId, SharedStateKinds.MOOD, 2_000)!!
        val restoredMoment = restoredDao.getActive(moment.actorId, SharedStateKinds.MOMENT, 2_000)!!
        assertEquals(mood.id, restoredMood.id)
        assertEquals("困困的", restoredMood.value)
        assertEquals("sleepy", restoredMood.presetKey)
        assertEquals(0.7, restoredMood.intensity!!, 0.0)
        assertEquals("🌙", restoredMood.emoji)
        assertTrue(restoredMood.visibleToPartner)
        assertFalse(restoredMood.affectsContext)
        assertEquals(8_000L, restoredMood.durationMs)
        assertEquals(9_000L, restoredMood.expectedEndAt)
        assertEquals(moment.id, restoredMoment.id)
        assertEquals("在床上窝着", restoredMoment.value)
        assertTrue(restoredMoment.affectsContext)
    }

    @Test fun dynamicPostsAndThreadsSurviveWholeHouseRestore() = runBlocking {
        val dao = liveDatabase.dynamicPostDao()
        val post = DynamicPostEntity(
            id = "post-across-restore",
            authorId = "assistant:aire",
            authorLabel = "Aire",
            body = "给未来的动态",
            status = DynamicPostStatuses.PUBLISHED,
            scheduledAt = 9_000,
            publishedAt = 10_000,
            sourceKind = "ASSISTANT_TOOL",
            sourceRef = "conversation:test",
            createdAt = 1_000,
            updatedAt = 1_000,
        )
        val objectRef = DynamicPostObjectEntity(
            id = "post-object-across-restore",
            postId = post.id,
            kind = "PHOTO",
            ref = "media:stable",
            label = "一张照片",
            position = 0,
            createdAt = 1_000,
        )
        val comment = DynamicPostInteractionEntity(
            id = "post-comment-across-restore",
            postId = post.id,
            actorId = "user:self",
            actorLabel = "隐",
            type = DynamicPostInteractionTypes.COMMENT,
            value = "等你发出来。",
            source = "USER_UI",
            createdAt = 1_100,
            updatedAt = 1_100,
        )
        dao.insertPostWithObjects(post, listOf(objectRef))
        dao.insertInteraction(comment)

        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restoredDao = liveDatabase.dynamicPostDao()
        val restoredPost = restoredDao.getPost(post.id)!!
        val restoredObject = restoredDao.observeObjects(post.id).first().single()
        val restoredComment = restoredDao.observeInteractions(post.id).first().single()
        assertEquals(post.id, restoredPost.id)
        assertEquals(DynamicPostStatuses.PUBLISHED, restoredPost.status)
        assertEquals(9_000L, restoredPost.scheduledAt)
        assertEquals(10_000L, restoredPost.publishedAt)
        assertEquals("media:stable", restoredObject.ref)
        assertEquals(comment.id, restoredComment.id)
        assertEquals("等你发出来。", restoredComment.value)
    }

    @Test fun navigationPathStateSurvivesWholeHouseRestore() = runBlocking {
        val repository = NavigationOriginRepository(liveDatabase.navigationOriginDao(), JsonInstant)
        val origin = repository.create(
            actorId = "user:self",
            source = NavigationTarget("infoset.settings", "object_references"),
            sourceState = NavigationSourceState(
                selectedTab = "references",
                filter = "AVAILABLE",
                scrollIndex = 12,
                scrollOffset = 27,
                anchor = "edge-backup",
            ),
            destination = NavigationTarget(
                "infoset.mailbox",
                "mailbox_letter",
                "letter",
                "letter-backup",
            ),
            requestingActorId = "user:self",
            now = 8_000,
        )

        val archive = manager.createBackup(includeDatabase = true, includeFiles = false)
        manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        liveDatabase.close()
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        liveDatabase = AppDatabaseFactory.create(context)

        val restored = NavigationOriginRepository(liveDatabase.navigationOriginDao(), JsonInstant)
            .get(origin.entity.id, "user:self")!!
        assertEquals("AVAILABLE", restored.sourceState.filter)
        assertEquals(12, restored.sourceState.scrollIndex)
        assertEquals(27, restored.sourceState.scrollOffset)
        assertEquals("edge-backup", restored.sourceState.anchor)
        assertEquals("letter-backup", restored.destination.objectId)
    }

    @Test fun githubCredentialNoBackupBlobNeverEntersWholeHouseArchive() = runBlocking {
        val credential = File(context.noBackupFilesDir, "github-account/credential.enc")
        credential.parentFile!!.mkdirs()
        credential.writeText("sealed-token-material")

        val archive = manager.createBackup(includeDatabase = true, includeFiles = true)

        readBackup(archive) { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            assertFalse(names.any { it.contains("github-account") || it.endsWith("credential.enc") })
            assertFalse(names.filterNot { zip.getEntry(it).isDirectory }.any { name ->
                zip.getInputStream(zip.getEntry(name)).use { input ->
                    input.readBytes().decodeToString().contains("sealed-token-material")
                }
            })
        }
    }

    @Test fun archiveWithoutLaunchCountRestoresItAsZero() = runBlocking {
        val current = manager.createBackup(includeDatabase = false, includeFiles = false)
        val settingsJson = readBackup(current) { zip ->
            zip.getInputStream(zip.getEntry("settings.json")).readBytes().decodeToString()
        }
        val archive = File(directory, "no-launch-count.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("settings.json"))
            zip.write(JsonObject(JsonInstant.parseToJsonElement(settingsJson).jsonObject - "launchCount").toString().toByteArray())
            zip.closeEntry()
        }
        manager.stageRestore(archive, includeDatabase = false, includeFiles = false)
        val staged = File(context.noBackupFilesDir, "backup-restore/pending/settings.json").readText()
        assertEquals(0, launchCountOf(staged))
    }

    private inline fun <T> readBackup(archive: File, block: (ZipFile) -> T): T =
        ProtectedBackupArchive.read(archive, directory, BackupRecoveryKeyStore(context)::read, block)

    private fun launchCountOf(settingsJson: String): Int? =
        JsonInstant.parseToJsonElement(settingsJson).jsonObject["launchCount"]?.jsonPrimitive?.int

    @Test fun mediaCreationFilesKeepTheirDirectoriesAndSkipUnfinishedDownloads() = runBlocking {
        val session = File(context.filesDir, "media_creation/session")
        File(session, "record").mkdirs()
        File(session, "draft").mkdirs()
        File(session, "record/out_0.png").writeText("image")
        File(session, "record/out_1.mp4.part").writeText("half a video")
        File(session, "draft/asset.jpg").writeText("asset")
        val archive = manager.createBackup(includeDatabase = false, includeFiles = true)
        readBackup(archive) { zip ->
            assertTrue(zip.getEntry("media_creation/session/record/out_0.png") != null)
            assertTrue(zip.getEntry("media_creation/session/draft/asset.jpg") != null)
            assertEquals(null, zip.getEntry("media_creation/session/record/out_1.mp4.part"))
        }
        session.deleteRecursively()
        manager.stageRestore(archive, includeDatabase = false, includeFiles = true)
        assertFalse(session.exists())
        // Applying the staged settings would write to the real settings store of the app under test.
        assertTrue(File(context.noBackupFilesDir, "backup-restore/pending/settings.json").delete())
        assertTrue(BackupManager.applyPendingRestore(context, JsonInstant))
        assertEquals("image", File(session, "record/out_0.png").readText())
        assertEquals("asset", File(session, "draft/asset.jpg").readText())
        assertFalse(File(session, "record/out_1.mp4.part").exists())
    }

    @Test fun unsupportedSchemaIsRejectedBeforePublishing() = runBlocking {
        val future = File(directory, "future")
        withRoom(future) {
            it.openHelper.writableDatabase.version = 9999
        }
        val archive = File(directory, "future.zip")
        ZipOutputStream(archive.outputStream()).use { addFile(it, DatabaseBackup.ARCHIVE_DATABASE, future) }
        var failed = false
        try {
            manager.stageRestore(archive, includeDatabase = true, includeFiles = false)
        } catch (_: Exception) {
            failed = true
        }
        assertTrue(failed)
        assertFalse(File(context.noBackupFilesDir, "backup-restore/pending").exists())
        assertEquals("live", probe(liveDatabase))
    }

    private fun probe(database: AppDatabase): String = database.openHelper.readableDatabase
        .query("SELECT text FROM backup_probe").use { check(it.moveToFirst()); it.getString(0) }

    private fun rowCount(database: AppDatabase, table: String): Int =
        database.openHelper.readableDatabase.query("""SELECT COUNT(*) FROM `$table`""").use {
            check(it.moveToFirst())
            it.getInt(0)
        }

    private fun mailboxLetter(id: String, body: String) = MailboxLetterEntity(
        id = id,
        title = id,
        summary = null,
        salutation = null,
        body = body,
        signature = null,
        unlockAt = 0,
        writtenAt = 1,
        openedAt = null,
        source = "test",
        sourceRef = null,
    )

    private fun addFile(zip: ZipOutputStream, name: String, file: File) {
        zip.putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    private inline fun <T> withRoom(file: File, block: (AppDatabase) -> T): T {
        val room = AppDatabaseFactory.create(context, file.path)
        return try {
            block(room)
        } finally {
            room.close()
        }
    }
}
