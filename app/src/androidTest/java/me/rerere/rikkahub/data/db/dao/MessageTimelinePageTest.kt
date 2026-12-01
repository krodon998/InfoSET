package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MessageTimelinePageTest {
    @Test
    fun pagesStayInConversationAcrossAppendsAndRenumbering() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            for (id in listOf("chat", "other")) {
                db.conversationDao().insert(ConversationEntity(
                    id = id, assistantId = "assistant", title = "", nodes = "[]", createAt = 0,
                    updateAt = 0, chatSuggestions = "[]", isPinned = false,
                ))
            }
            val dao = db.messageNodeDao()
            val nodes = (0..130).map { index ->
                MessageNodeEntity("n" + index.toString().padStart(3, '0'), "chat", index / 3, "[]", 0)
            }
            dao.insertAll(nodes)
            dao.insert(MessageNodeEntity("unrelated", "other", 30, "[]", 0))
            val latest = dao.getLatestTimelineNodes("chat")
            assertEquals(64, latest.size)

            dao.insertAll(nodes.map { it.copy(nodeIndex = it.nodeIndex + 10) })
            dao.insert(MessageNodeEntity("new", "chat", 100, "[]", 0))
            val older = dao.getOlderTimelineNodes("chat", latest.last().id)
            val oldest = dao.getOlderTimelineNodes("chat", older.last().id)
            assertEquals(listOf(64, 3), listOf(older.size, oldest.size))
            assertEquals(nodes.asReversed().map { it.id }, (latest + older + oldest).map { it.id })
            assertTrue(dao.getOlderTimelineNodes("chat", oldest.last().id).isEmpty())
            assertTrue(dao.getOlderTimelineNodes("chat", "unrelated").isEmpty())
        } finally {
            db.close()
        }
    }
}
