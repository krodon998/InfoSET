package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.fts.MessageFtsManager
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class AtomWorkHandoffRoomTest {
    @Test fun observerActionSurvivesReopenAndOnlyFeedsSameLiveWorkerScope() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "work-handoff-").toFile()
        val scope = AppScope()
        val db = AppDatabaseFactory.create(context, File(dir, "db").path)
        val repo = ConversationRepository(db.conversationDao(), db.messageNodeDao(), db.favoriteDao(), db,
            FilesManager(context, FilesRepository(db.managedFileDao()), scope), MessageFtsManager(db))
        val actor = Assistant(name = "test", enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true)
        val settings = Settings(assistantId = actor.id, assistants = listOf(actor))
        val id = Uuid.random()
        val window = id.toString()
        val text = "我们周日一起去公园赏花。"
        val msg = UIMessage.user(text)
        val next = UIMessage.user("下一个真实批次")
        val chat = Conversation.ofId(id, assistantId = actor.id).updateCurrentMessages(listOf(msg,next))
        try {
            repo.insertConversation(chat)
            val raw = "保留较长的上一批话题背景，不是消息原文。".repeat(8)
            val cursor = AtomCursor(position = 1, anchor = msg.id.toString(), paused = true, digest = raw)
            val lines = mapOf(0 to requireNotNull(msg.evidenceLine(window,actor)))
            val candidate = requireNotNull(buildAtomHandoff(actor,window,cursor,0,lines,
                WindowDigest(raw, mapOf(0 to listOf(text)))))
            val before = cursor.copy(workHandoff = candidate)
            AtomQueue.save(context,actor,window,before)
            suspend fun change(c: AtomCursor, op: AtomHandoffAction) =
                changeAtomHandoff(context, { settings }, repo, actor.id.toString(),actor.memoryId,window,c,op)
            change(before, AtomHandoffAction.APPLY)
            val saved = AtomQueue.read(context,actor,window)
            assertEquals(raw,saved.digest)
            assertTrue(saved.workHandoff!!.selected)
            val actual = repo.resolveAtomHandoff(actor,window,saved,saved.workHandoff!!)
            val wire = atomExtractionInput("fixture",atomHandoffPrior(raw,saved.workHandoff,actual),
                buildJsonArray { add("new page") })
            assertEquals("上批重点（原话）：\n用户：「$text」", wire.getValue("previous").jsonPrimitive.content)
            assertEquals("new page", wire.getValue("messages").jsonArray.single().jsonPrimitive.content)
            assertFalse(saved.sameExtractionInput(before))
            assertTrue(runCatching { change(before, AtomHandoffAction.APPLY) }.isFailure)
            change(saved, AtomHandoffAction.UNDO)
            assertEquals(raw,atomHandoffPrior(raw,AtomQueue.read(context,actor,window).workHandoff,null))
            change(AtomQueue.read(context,actor,window), AtomHandoffAction.APPLY)
            val live = AtomQueue.read(context,actor,window)
            assertNull(repo.resolveAtomHandoff(actor.copy(atomizationEnabled=false),window,live,candidate))
            repo.updateConversation(chat.updateCurrentMessages(listOf(UIMessage.user("内容已改").copy(id = msg.id))))
            val stale = repo.resolveAtomHandoff(actor,window,live,candidate)
            assertNull(stale)
            assertEquals("",atomHandoffPrior(raw,live.workHandoff,stale))
            change(live, AtomHandoffAction.UNDO)
            val withdrawn = AtomQueue.read(context,actor,window)
            assertTrue(withdrawn.suppressPrior)
            assertEquals(raw,withdrawn.digest)
        } finally {
            AtomQueue.invalidate(context, actor, window)
            db.close()
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
