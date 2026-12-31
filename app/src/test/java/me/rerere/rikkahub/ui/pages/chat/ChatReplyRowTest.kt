package me.rerere.rikkahub.ui.pages.chat

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.MessageLifecycleState
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withLifecycleState
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ChatReplyRowTest {
    private fun reply(vararg parts: UIMessagePart) = UIMessage(role = MessageRole.ASSISTANT, parts = parts.toList())
    private val blank = reply(UIMessagePart.Text(" \n"))
    private val reasoning = UIMessagePart.Reasoning("尚未产生最终回复", finishedAt = null)

    private fun UIMessage.row(hide: Boolean = true, live: Boolean = false) =
        MessageNode(messages = listOf(this)).chatReplyRow(hide, live)

    @Test fun noAvatarOrGapAfterStoppingBeforeFirstDelta() {
        for (message in listOf(reply(), blank, reply(UIMessagePart.Reasoning("")), reply(reasoning))) {
            assertEquals(ChatReplyRow.MESSAGE, message.row(live = true))
            assertEquals(ChatReplyRow.OMIT, message.row())
            assertEquals(ChatReplyRow.OMIT, message.copy(interruption = "interrupted_before_dispatch").row())
        }
    }

    @Test fun hidingReasoningLeavesPartialTextAndVisibleThinkingIntact() {
        assertEquals(ChatReplyRow.MESSAGE, reply(reasoning).row(hide = false))
        assertEquals(ChatReplyRow.OMIT, reply(reasoning, UIMessagePart.Text("\n")).row())
        assertEquals(ChatReplyRow.MESSAGE, reply(reasoning, UIMessagePart.Text("已写入")).row())
    }

    @Test fun completedToolsAndNewApprovalsSurviveBeforeTwoInterruptedTurns() {
        val tool = UIMessagePart.Tool("id", "search_project", "{}")
        val returned = tool.copy(output = listOf(UIMessagePart.Text("已返回")))
        val first = reply(reasoning, returned, returned, returned, returned)
        val user = blank.copy(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("写家里啊")))
        val turns = listOf(first, user, reply(reasoning), user.copy(parts = listOf(UIMessagePart.Text("又卡了？"))), blank)
        assertEquals(listOf(first, turns[1], turns[3]), turns.filter { it.row() == ChatReplyRow.MESSAGE })
        assertEquals(ChatReplyRow.MESSAGE, reply(tool.copy(approvalState = ToolApprovalState.Pending)).row())
        assertEquals(ChatReplyRow.MESSAGE, reply(UIMessagePart.ServerTool(
            "s", "search", status = ServerToolStatus.COMPLETED)).row())
        assertEquals(ChatReplyRow.MESSAGE, reply(UIMessagePart.Notice("提醒", "内容")).row())
    }

    @Test fun preserveAttachmentReferencesHiddenBubbleRecoveryAndCheckpoints() {
        assertEquals(ChatReplyRow.MESSAGE, reply(UIMessagePart.Image("file:///photo")).row())
        assertEquals(ChatReplyRow.MESSAGE, reply(UIMessagePart.Document("file:///book", "book")).row())
        assertEquals(ChatReplyRow.MESSAGE, blank.copy(annotations = listOf(
            UIMessageAnnotation.UrlCitation("引用", "https://example.com"))).row())
        assertEquals(ChatReplyRow.MESSAGE, blank.copy(hiddenSegments = setOf("restore")).row())
        assertEquals(ChatReplyRow.MESSAGE, blank.copy(isContextCheckpoint = true).row())
        assertEquals(ChatReplyRow.MESSAGE, blank.copy(role = MessageRole.USER).row())
    }

    @Test fun anInterruptedNewVersionKeepsTheSelectorWithoutReplacingTheSelection() {
        val previous = reply(UIMessagePart.Text("上一版"))
        val node = MessageNode(messages = listOf(previous, blank), selectIndex = 1)
        assertEquals(ChatReplyRow.VERSIONS, node.chatReplyRow(true, false))
        assertEquals(ChatReplyRow.OMIT, node.chatReplyRow(true, false, canSelectVersion = false))
        assertEquals(ChatReplyRow.MESSAGE, node.chatReplyRow(true, true))
        assertEquals(ChatReplyRow.MESSAGE, node.copy(selectIndex = 0).chatReplyRow(true, false))
        assertSame(blank, node.currentMessage)
        for (state in listOf(MessageLifecycleState.DELETED, MessageLifecycleState.HIDDEN)) {
            val hidden = node.copy(messages = listOf(previous.withLifecycleState(state), blank))
            assertEquals(ChatReplyRow.OMIT, hidden.chatReplyRow(true, false))
        }
    }
}
