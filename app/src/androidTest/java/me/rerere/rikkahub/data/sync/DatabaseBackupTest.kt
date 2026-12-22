package me.rerere.rikkahub.data.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.Room
import androidx.room.RoomDatabase
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.asModelHistoryVersion
import me.rerere.ai.ui.partIdAt
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.intelligent.*
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.db.fts.MessageFtsManager
import me.rerere.rikkahub.data.db.fts.createMessageFtsTables
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FilesRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class DatabaseBackupTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var directory: File

    @Before fun setUp() {
        directory = Files.createTempDirectory(context.cacheDir.toPath(), "database-backup-test-").toFile()
    }

    @After fun tearDown() {
        directory.deleteRecursively()
    }

    private fun open(file: File): SQLiteDatabase = SQLiteDatabase.openDatabase(
        SQLiteConfiguration.configure(context, SQLiteDatabaseConfiguration(file.path, SQLiteDatabase.CREATE_IF_NECESSARY)),
        null,
        null,
    )

    private fun createWalDatabase(file: File): SQLiteDatabase = open(file).apply {
        enableWriteAheadLogging()
        query("PRAGMA wal_autocheckpoint=0").use { assertTrue(it.moveToFirst()) }
        execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY, text TEXT)")
        query("PRAGMA wal_checkpoint(TRUNCATE)").use { assertTrue(it.moveToFirst()) }
        execSQL("INSERT INTO messages(text) VALUES ('committed only in WAL')")
        assertTrue(File(file.path + "-wal").length() > 0)
    }

    @Test fun legacyWalIsMergedWithoutShmAndWithoutChangingOriginalArchiveFiles() {
        val source = File(directory, "source")
        val staged = File(directory, "rikka_hub")
        createWalDatabase(source).use {
            source.copyTo(staged)
            File(source.path + "-wal").copyTo(File(staged.path + "-wal"))
        }
        DatabaseBackup.normalize(context, staged)
        assertFalse(File(staged.path + "-wal").exists())
        assertFalse(File(staged.path + "-shm").exists())
        open(staged).use {
            assertEquals("committed only in WAL", it.stringForQuery("SELECT text FROM messages", null))
        }
    }

    @Test fun snapshotContainsWalCommitsAndFtsTablesAndNeedsNoSidecars() {
        val source = File(directory, "source")
        val snapshot = File(directory, "snapshot")
        createWalDatabase(source).use {
            it.execSQL("CREATE VIRTUAL TABLE search USING fts5(text, tokenize='simple')")
            it.execSQL("INSERT INTO search(text) VALUES ('hello backup')")
            DatabaseBackup.createSnapshot(it, snapshot)
            // Subsequent writes must not appear in the already-created snapshot.
            it.execSQL("INSERT INTO messages(text) VALUES ('after snapshot')")
        }
        assertFalse(File(snapshot.path + "-wal").exists())
        assertFalse(File(snapshot.path + "-shm").exists())
        DatabaseBackup.normalize(context, snapshot)
        open(snapshot).use {
            assertEquals(1L, it.longForQuery("SELECT count(*) FROM messages", null))
            assertEquals(1L, it.longForQuery("SELECT count(*) FROM search WHERE search MATCH 'hello'", null))
        }
    }

    @Test fun generatedUiRestoresTheSelectedMessageAndContinuesFromTheSnapshot() = runBlocking(Dispatchers.IO) {
        val scope = AppScope()
        suspend fun <T> withArchive(file: File, block: suspend (AppDatabase, ConversationRepository) -> T): T {
            val db = Room.databaseBuilder(context, AppDatabase::class.java, file.absolutePath)
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .openHelperFactory(SQLiteConfiguration.openHelperFactory(context))
                .build()
            try {
                createMessageFtsTables(db.openHelper.writableDatabase)
                val files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
                return block(db, ConversationRepository(db.conversationDao(), db.messageNodeDao(),
                    db.favoriteDao(), db, files, MessageFtsManager(db)))
            } finally {
                db.close()
            }
        }
        try {
            val raw = listOf(UI_FENCE,
                """{"id":"counter","state":{"n":2}}""",
                """{"type":"text","value":"=n*3"}""",
                """{"type":"button","label":"加一","set":{"n":"=n+1"}}""",
                "```").joinToString("\n")
            val selected = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text(raw)))
            val alternate = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("旧回答")))
            val node = MessageNode(messages = listOf(alternate, selected), selectIndex = 1)
            val window = Conversation(assistantId = Uuid.random(), messageNodes = listOf(node))
            val surface = UiStream().read(raw, false).single() as UiSurface
            val address = UiAddress(window.id, node.id, selected.id, requireNotNull(selected.partIdAt(0)),
                surface.id, surface.signature)
            val initial = surface.resolve(address, emptyMap(), emptyMap())
            val first = UiAction(address, initial, surface.press(surface.nodes.last(), initial.values))
            val touched = window.applyUiAction(first).updated
            val wire = Json.encodeToString(Conversation.serializer(), touched)
            val snapshot = File(directory, "ui-snapshot.db")
            withArchive(File(directory, "ui-source.db")) { db, archive ->
                archive.insertConversation(Json.decodeFromString(Conversation.serializer(), wire))
                DatabaseBackup.createSnapshot(db.openHelper.writableDatabase, snapshot)
                archive.updateConversation(window)
                assertTrue(requireNotNull(archive.getConversationById(window.id)).messageNodes.single()
                    .currentMessage.inlineUiState.isEmpty())
            }
            val restored = snapshot.copyTo(File(directory, "ui-restored.db"))
            DatabaseBackup.normalize(context, restored)
            assertFalse(File(restored.path + "-wal").exists())
            assertFalse(File(restored.path + "-shm").exists())
            withArchive(restored) { _, archive ->
                val recovered = requireNotNull(archive.getConversationById(window.id))
                val restoredNode = recovered.messageNodes.single()
                val message = restoredNode.currentMessage
                assertEquals(node.id, restoredNode.id)
                assertEquals(1, restoredNode.selectIndex)
                assertEquals(selected.id, message.id)
                assertEquals(address.part, message.partIdAt(0))
                assertTrue(restoredNode.messages.first().inlineUiState.isEmpty())
                assertTrue(message.asModelHistoryVersion().inlineUiState.isEmpty())
                val text = (message.parts.single() as UIMessagePart.Text).text
                val ui = UiStream().read(text, false).single() as UiSurface
                assertEquals(address.signature, ui.signature)
                val state = ui.resolve(address, message.inlineUiState, recovered.uiPatches())
                assertEquals(first.values, state.values)
                assertEquals("9", UiVars(state.values).text(ui.nodes.first().fields["value"]))
                assertTrue(runCatching { recovered.applyUiAction(first) }.isFailure)
                val next = UiAction(address, state, ui.press(ui.nodes.last(), state.values))
                archive.updateConversation(recovered.applyUiAction(next).updated)
                val again = requireNotNull(archive.getConversationById(window.id))
                val updated = ui.resolve(address, again.messageNodes.single().currentMessage.inlineUiState, again.uiPatches())
                assertEquals("12", UiVars(updated.values).text(ui.nodes.first().fields["value"]))
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun corruptDatabaseIsRejected() {
        val file = File(directory, "invalid")
        file.writeText("not a SQLite database")
        var failed = false
        try {
            DatabaseBackup.normalize(context, file)
        } catch (_: Exception) {
            failed = true
        }
        assertTrue("Corrupt backup must not be published", failed)
    }
}
