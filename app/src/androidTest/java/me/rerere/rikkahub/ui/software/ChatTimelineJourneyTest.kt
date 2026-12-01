package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.util.Log
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class ChatTimelineJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun awaitNode(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun readTwoOlderPagesAndOpenAnArchivedQuote() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val owner = runBlocking { koin.get<SettingsStore>().awaitLoaded().assistantId }
        val messages = (0 until 200).map { UIMessage.user("历史消息 $it") }.toMutableList()
        val reference = UIMessageAnnotation.ReplyReference(
            targetMessageId = messages.first().id,
            targetRole = messages.first().role,
            speakerSnapshot = "引用",
            previewSnapshot = "查看最早的原文",
        )
        messages[20] = messages[20].copy(annotations = listOf(reference))
        val chat = Conversation.ofId(Uuid.random(), assistantId = owner).updateCurrentMessages(messages)
        val preference = "infoset.primaryConversationId.$owner"
        val previous = context.readStringPreference(preference)
        val last = context.readStringPreference("lastConversationId")
        val listTag = hasTestTag("chat.timeline")
        val list = compose.onNode(listTag)
        fun indexOf(i: Int) = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](chat.messageNodes[i].id)
        fun row(i: Int) = hasTestTag("chat.node.${chat.messageNodes[i].id}")
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        val distance = context.resources.displayMetrics.density * 64f

        fun dragForPage(oldStart: Int) {
            list.performScrollToIndex(6)
            assertEquals(0, indexOf(oldStart))
            val anchor = compose.onNode(row(oldStart + 8))
            val before = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            list.performTouchInput {
                down(center)
                moveBy(Offset(0f, distance / 2))
                moveBy(Offset(0f, distance / 2))
            }
            try {
                compose.waitUntil(25_000) { indexOf(oldStart - 64) == 0 }
                assertEquals(64, indexOf(oldStart))
                val displacement = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top - before
                assertTrue("Anchor moved by $displacement pixels after a $distance pixel drag",
                    displacement in (distance - slop - 3f)..(distance + 3f))
                Log.i("ChatHistory", "Loaded page at ${oldStart - 64}, kept anchor ${oldStart + 8} (dy=$displacement)")
            } finally {
                list.performTouchInput {
                    advanceEventTime(300)
                    moveBy(Offset.Zero)
                    up()
                }
            }
        }

        runBlocking { koin.get<ConversationRepository>().insertConversation(chat) }
        try {
            context.writeStringPreference(preference, chat.id.toString())
            val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<RouteActivity>(intent).use {
                for (entry in listOf(hasText("打开 Infoset 软件"), hasTestTag("software.axis.chat"))) {
                    awaitNode(entry)
                    compose.onNode(entry).performClick()
                }
                awaitNode(listTag)
                awaitNode(row(199))
                assertEquals(63, indexOf(199))
                assertEquals(-1, indexOf(135))
                dragForPage(136)
                dragForPage(72)
                list.performScrollToIndex(indexOf(20))
                assertEquals(-1, indexOf(0))
                compose.onNode(hasText(reference.previewSnapshot)).performTouchInput { click() }
                awaitNode(row(0))
                compose.onNode(row(0)).assertIsDisplayed()
                compose.onNode(hasText("历史消息 0")).assertIsDisplayed()
                Log.i("ChatHistory", "Opened quoted original outside both loaded pages")
            }
        } finally {
            context.writeStringPreference(preference, previous)
            context.writeStringPreference("lastConversationId", last)
            runBlocking { koin.get<ChatService>().deleteConversation(chat.id) }
        }
    }
}
