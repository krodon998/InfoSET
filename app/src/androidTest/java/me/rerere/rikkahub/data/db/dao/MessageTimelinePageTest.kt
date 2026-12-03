package me.rerere.rikkahub.data.db.dao

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import me.rerere.rikkahub.ui.pages.chat.ChatVM
import org.koin.core.context.GlobalContext
import org.koin.core.parameter.parametersOf
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MessageTimelinePageTest {
    @Test(timeout = 60_000)
    fun openPagePrependAndSendPreservesUnloadedMessages() = runBlocking {
        val koin = GlobalContext.get()
        val repo = koin.get<ConversationRepository>()
        val owner = koin.get<SettingsStore>().awaitLoaded().assistantId
        val original = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages((0 until 131).map { UIMessage.user("history $it") })
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val lastChat = context.readStringPreference("lastConversationId")
        val store = ViewModelStore()
        repo.insertConversation(original)
        try {
            val vm = withContext(Dispatchers.Main) {
                val factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T =
                        koin.get<ChatVM> { parametersOf(original.id.toString(), true) } as T
                }
                ViewModelProvider(store, factory)[ChatVM::class.java]
            }
            withTimeout(20_000) {
                val first = vm.conversation.first { it.messageNodes.size == 64 }
                assertEquals(original.messageNodes.takeLast(64).map { it.id }, first.messageNodes.map { it.id })
                vm.updateDraftFolder(null)
                val dao = koin.get<AppDatabase>().messageNodeDao()
                val row = dao.getNodesOfConversation(original.id.toString()).first { it.nodeIndex == 60 }
                dao.update(row.copy(messages = "{"))
                try {
                    vm.prependHistory()
                    assertEquals(first.messageNodes.first().id, vm.failedHistoryPage)
                    assertEquals(first.messageNodes, vm.conversation.value.messageNodes)
                } finally {
                    dao.update(row)
                }
                val failedAt = requireNotNull(vm.failedHistoryPage)
                vm.prependHistory()
                assertEquals(failedAt, vm.failedHistoryPage)
                listOf(async { vm.prependHistory(failedAt) }, async { vm.prependHistory(failedAt) }).awaitAll()
                vm.prependHistory(failedAt)
                assertEquals(null, vm.failedHistoryPage)
                val older = vm.conversation.first { it.messageNodes.size == 128 }
                assertEquals(original.messageNodes.takeLast(128).map { it.id }, older.messageNodes.map { it.id })
                assertTrue(!vm.sessionReady.value)
                vm.handleMessageSend(UIMessage.user("appended offline").parts, answer = false)
                vm.conversation.first { it.messageNodes.size == 132 }
                var saved = repo.getConversationById(original.id)
                while (saved?.messageNodes?.size != 132) {
                    delay(30)
                    saved = repo.getConversationById(original.id)
                }
                assertEquals(original.messageNodes.map { it.id }, saved.messageNodes.dropLast(1).map { it.id })
                assertEquals("appended offline", (saved.currentMessages.last().parts.single() as UIMessagePart.Text).text)
            }
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
            koin.get<ChatService>().deleteConversation(original.id)
            context.writeStringPreference("lastConversationId", lastChat)
        }
    }

    @Test
    fun joinArchivesOnceAndPreservesBothTimelinesAcrossAStaleSave() = runBlocking {
        val repo = GlobalContext.get().get<ConversationRepository>()
        val owner = Uuid.random()
        val main = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages(listOf(UIMessage.user("主线原文")))
        val side = Conversation.ofId(Uuid.random(), assistantId = owner)
            .updateCurrentMessages(listOf(UIMessage.user("另一个设想")))
        val fork = side.copy(config = me.rerere.rikkahub.data.model.ConversationConfig(
            forkOrigin = me.rerere.rikkahub.data.model.ConversationForkOrigin(main.id,
                main.messageNodes.single().id, side.messageNodes.single().id)))
        repo.insertConversation(main)
        try {
            repo.insertConversation(fork)
            val record = repo.joinBranches(owner, main.id, fork.id, "user:self")
            repo.updateConversation(fork)
            assertEquals(record, repo.joinBranches(owner, main.id, fork.id, "user:self"))
            assertEquals(record, repo.getConversationById(fork.id)?.config?.branchJoin)
            assertEquals(listOf(main.id), repo.getRecentConversations(owner).map { it.id })
            assertEquals(main.currentMessages, repo.getConversationById(main.id)?.currentMessages)
            assertEquals(fork.currentMessages, repo.getConversationById(fork.id)?.currentMessages)
            assertTrue(repo.joinSummary(record).first().contains("另一个设想"))
        } finally {
            repo.deleteConversation(fork)
            repo.deleteConversation(main)
        }
    }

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
