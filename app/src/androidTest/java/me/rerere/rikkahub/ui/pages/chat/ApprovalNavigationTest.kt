package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import kotlin.uuid.Uuid
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.approvalIntent
import me.rerere.rikkahub.chatDestination
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.toMessageNode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ApprovalNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun siblingsDoNotShareAnAndroidPendingIntentIdentity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val target = RequestTarget(Uuid.random(), Uuid.random(), Uuid.random(), Uuid.random())
        val first = approvalIntent(context, target)
        val sibling = approvalIntent(context, target.copy(part = Uuid.random()))
        assertFalse(first.filterEquals(sibling))
        val route = checkNotNull(first.chatDestination())
        assertEquals(target.conversation.toString(), route.id)
        assertEquals(target.node.toString(), route.nodeId)
        assertEquals(target.message.toString(), route.messageId)
        assertEquals(target.part.toString(), route.partId)
        assertNotNull(route.requestToken)
        assertNotEquals(route.requestToken, first.chatDestination()?.requestToken)
    }

    @Test
    fun locateTheExactPartDownALongReplyAndRetireTheMarkerWhenItDisappears() {
        val call = UIMessagePart.Tool(
            "repeat", "workspace_shell", "{}", approvalState = ToolApprovalState.Pending, partId = Uuid.random(),
        )
        val owner = MessageNode(messages = listOf(UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call))))
        val history = List(12) { UIMessage.assistant("line").toMessageNode() }
        var chat by mutableStateOf(Conversation(assistantId = Uuid.random(), messageNodes = history + owner))
        val target = pendingReplies(chat, activeOnly = true).single().calls.single()
        val focus = RequestFocus(target.target, target.name)
        val state = LazyListState()
        var status by mutableStateOf<String?>(null)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                LocatePendingReply(focus, chat, state, null, null, false, { null }, {}, { status = it })
                LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(vertical = 48.dp)) {
                    items(chat.messageNodes, key = { it.id }) { node ->
                        if (node.id == owner.id) {
                            Spacer(Modifier.height(1140.dp))
                            RequestMarker(focus)
                            Spacer(Modifier.height(1100.dp))
                        } else Spacer(Modifier.height(180.dp))
                    }
                }
            }
        }
        repeat(12) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        compose.runOnIdle {
            val marker = checkNotNull(focus.marker)
            assertTrue(marker.isAttached)
            assertTrue(abs(marker.positionInRoot().y - state.layoutInfo.beforeContentPadding) < 2f)
            chat = chat.copy(messageNodes = history)
        }
        compose.mainClock.advanceTimeBy(120)
        compose.runOnIdle {
            assertTrue(status.orEmpty().contains("移除"))
            assertFalse(target.target.isActive(chat))
        }
    }
}
