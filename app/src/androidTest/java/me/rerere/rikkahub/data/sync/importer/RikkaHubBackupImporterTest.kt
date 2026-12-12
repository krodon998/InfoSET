package me.rerere.rikkahub.data.sync.importer

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.ZoneId
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class RikkaHubBackupImporterTest {
    @Test
    fun zipScanSelectionKeepsMessageTimeAndMatchesLegacyMarkdownWindow() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "rikkahub-import-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val sourceDb = File(root, "source.db")
            SQLiteDatabase.openOrCreateDatabase(sourceDb, null).use { db ->
                db.execSQL(
                    "CREATE TABLE ConversationEntity (" +
                        "id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, create_at INTEGER NOT NULL, " +
                        "update_at INTEGER NOT NULL, nodes TEXT NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE message_node (" +
                        "id TEXT PRIMARY KEY NOT NULL, conversation_id TEXT NOT NULL, node_index INTEGER NOT NULL, " +
                        "messages TEXT NOT NULL, select_index INTEGER NOT NULL)"
                )
                insertConversation(
                    db = db,
                    id = "a",
                    title = "Window A",
                    text = "A",
                    time = LocalDateTime(2026, 9, 25, 14, 20),
                )
                insertConversation(
                    db = db,
                    id = "b",
                    title = "Window B",
                    text = "B",
                    time = LocalDateTime(2026, 9, 25, 14, 27),
                )
            }

            val archive = File(root, "rikkahub.zip")
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("settings.json"))
                zip.write("""{"providers":[{"id":"must-not-import"}]}""".encodeToByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("rikka_hub.db"))
                sourceDb.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            val extracted = File(root, "extracted.db")
            RikkaHubBackupImporter.extractDatabase(archive, extracted)
            val scan = RikkaHubBackupImporter.scan(context, extracted)
            assertEquals(listOf("b", "a"), scan.windows.map { it.sourceConversationId })
            assertEquals(2, scan.conversations)
            assertEquals(2, scan.messages)

            val assistant = Uuid.random()
            val batch = RikkaHubBackupImporter.parse(
                context = context,
                archiveFile = archive,
                databaseFile = extracted,
                assistantId = assistant,
                selectedConversationIds = setOf("b"),
            )
            assertEquals(listOf("Window B"), batch.conversations.map { it.title })
            val imported = batch.conversations.single()
            val message = imported.currentMessages.single()
            assertEquals("B", message.toText())
            val origin = message.annotations.filterIsInstance<UIMessageAnnotation.ArchiveOrigin>().single()
            assertEquals(ArchiveTimePrecision.EXACT, origin.sourceTimePrecision)
            assertEquals("2026-09-25T14:27", origin.sourceTime)

            val legacyMarkdown = """
                # Window B

                *Exported on Sep 25, 2026, 2:30:00 PM*

                **User**:

                B

                ---
            """.trimIndent()
            val legacy = parseRikkaMarkdown(
                legacyMarkdown,
                "window-b.md",
                archiveSha256(legacyMarkdown.toByteArray()),
                ZoneId.systemDefault(),
                Locale.US,
            )
            val legacyConversation = archiveInputWindow(
                assistantId = assistant,
                source = "rikkahub",
                window = legacy.window,
                title = legacy.title,
                rows = legacy.rows,
                operationId = "legacy-test",
                importedAt = 1L,
            )
            assertEquals(legacyConversation.id, imported.id)
            assertTrue(batch.missingAttachments == 0)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun insertConversation(
        db: SQLiteDatabase,
        id: String,
        title: String,
        text: String,
        time: LocalDateTime,
    ) {
        db.execSQL(
            "INSERT INTO ConversationEntity (id,title,create_at,update_at,nodes) VALUES (?,?,?,?,?)",
            arrayOf<Any?>(id, title, 1L, 2L, "[]"),
        )
        val message = UIMessage.user(text).copy(id = Uuid.random(), createdAt = time)
        db.execSQL(
            "INSERT INTO message_node (id,conversation_id,node_index,messages,select_index) VALUES (?,?,?,?,?)",
            arrayOf<Any?>("node-$id", id, 0, JsonInstant.encodeToString(listOf(message)), 0),
        )
    }
}
