package me.rerere.rikkahub.ui.pages.chat

import kotlin.uuid.Uuid
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withToolLifecycle
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.*
import org.junit.Test

class PendingRequestsTest {
    private fun chat(nodes: List<MessageNode>) =
        Conversation(assistantId = Uuid.random(), messageNodes = nodes)

    private fun requests(nodes: List<MessageNode>) = pendingReplies(chat(nodes))

    private fun tool(id: String, name: String, input: String = "{}") =
        UIMessagePart.Tool(
            toolCallId = id,
            toolName = name,
            input = input,
            approvalState = ToolApprovalState.Pending,
        )

    private fun reply(vararg parts: UIMessagePart) =
        MessageNode(
            messages = listOf(UIMessage(role = MessageRole.ASSISTANT, parts = parts.toList()))
        )

    @Test
    fun sameCallIdInOlderReplyCannotAuthorizeOrAnswerCurrentRequest() {
        val older = reply(tool("shared", "memory_atom_read"), tool("ask", "ask_user"))
        val latest = reply(tool("shared", "memory_atom_read"), tool("ask", "ask_user"))
        val groups = requests(listOf(older, latest))
        assertEquals(
            listOf(latest.currentMessage.id, older.currentMessage.id),
            groups.map { it.id },
        )
        assertTrue(groups.first().current)
        assertNotNull(groups.first().calls.first().grantable)
        assertNotNull(groups.first().calls.last().question)
        assertFalse(groups.last().current)
        assertTrue(groups.last().calls.all { it.question == null && it.grantable == null })
        val next = reply(UIMessagePart.Text("下一条"))
        assertTrue(requests(listOf(older, latest, next)).none { it.current })
    }

    @Test
    fun onlySelectedBranchAndOutstandingCallsAreVisible() {
        val waiting = tool("wait", "workspace_shell")
        val done = waiting.copy(toolCallId = "done", output = listOf(UIMessagePart.Text("done")))
        val left = reply(waiting, done)
        val right = reply(done)
        val switched = left.copy(messages = left.messages + right.messages, selectIndex = 1)
        assertTrue(requests(listOf(switched)).isEmpty())
        val call = requests(listOf(left)).single().calls.single()
        assertEquals("wait", call.id)
        assertEquals("运行命令", call.name)
        assertNull(call.grantable)
    }

    @Test
    fun sealedCallsSurviveAsOneTimeActionsWithoutArguments() {
        val node =
            reply(
                tool("a", "mailbox_write_letter", """{"body":"secret"}"""),
                tool(
                    "b",
                    "infoset_tool_directory",
                    """{"action":"execute","tool_name":"mailbox_draft","arguments":{"body":"secret"}}""",
                ),
                tool("c", "infoset_vault_read", """{"token":"secret"}"""),
                tool(
                    "d",
                    "workspace_historical_import",
                    """{"domain":"mailbox_draft","path":"secret"}""",
                ),
            )
        val calls = requests(listOf(node)).single().calls
        assertEquals(listOf("a", "b", "c", "d"), calls.map { it.id })
        assertEquals(listOf("信箱 · 封存信件", "信箱 · 信件草稿", "私密操作", "信箱 · 导入信件"), calls.map { it.name })
        assertTrue(
            calls.all {
                !it.name.contains("secret") &&
                    it.grantable == null &&
                    it.question == null &&
                    it.scope == null
            }
        )
    }

    @Test
    fun directoryShowsScopeAndKeepsOriginalEnvelope() {
        val wrapped =
            tool(
                "w",
                "infoset_tool_directory",
                """{"action":"execute","tool_name":"conversation_read","arguments":{"conversation_id":"123"}}""",
            )
        val call = requests(listOf(reply(wrapped))).single().calls.single()
        assertEquals("conversation:123", call.scope?.scope)
        assertSame(wrapped, call.grantable)
    }

    @Test
    fun locateHandlesArchiveOverlapAndPageReplacement() {
        val first = reply(tool("first", "memory_atom_read"))
        val target = reply(tool("wait", "memory_atom_read"))
        val tail = reply(tool("last", "memory_atom_read"))
        val chat = chat(listOf(first, target, tail))
        val history = listOf(target.copy(sourceConversationId = chat.id))
        val targets = pendingReplies(chat).associate { it.id to it.calls.single().target }
        val link = targets.getValue(target.currentMessage.id)
        assertEquals(1, pendingIndex(chat, link, null))
        assertEquals(0, pendingIndex(chat, link, history))
        assertEquals(1, pendingIndex(chat, targets.getValue(tail.currentMessage.id), history))
        assertNull(pendingIndex(chat, targets.getValue(first.currentMessage.id), history))
        assertNull(
            pendingIndex(chat, link, listOf(target.copy(sourceConversationId = Uuid.random())))
        )
    }

    @Test
    fun targetTracksThePartAcrossReorderingAndRejectsStaleIdentities() {
        val part = tool("k", "memory_atom_read").copy(partId = Uuid.random())
        val node = reply(UIMessagePart.Text("正文"), part)
        val chat = chat(listOf(node))
        val target = pendingReplies(chat).single().calls.single().target
        assertSame(node, target.resolve(chat))
        assertNull(target.copy(conversation = Uuid.random()).resolve(chat))
        assertNull(target.copy(node = Uuid.random()).resolve(chat))
        assertNull(target.copy(message = Uuid.random()).resolve(chat))
        assertNull(target.copy(part = Uuid.random()).resolve(chat))
        fun changed(vararg parts: UIMessagePart): Conversation =
            chat.copy(
                messageNodes =
                    listOf(
                        node.copy(
                            messages = listOf(node.currentMessage.copy(parts = parts.toList()))
                        )
                    )
            )
        assertNotNull(target.resolve(changed(part, UIMessagePart.Text("正文"))))
        assertNull(target.resolve(changed(part.copy(output = listOf(UIMessagePart.Text("结果"))))))
        assertNull(target.resolve(changed(part.copy(partId = Uuid.random()))))
        assertNull(target.resolve(chat.copy(messageNodes = emptyList())))
    }

    @Test
    fun expiredOrForeignTurnsHaveNoApprovalControls() {
        val node = reply(tool("read", "memory_atom_read"))
        val chat = chat(listOf(node))
        fun withPhase(phase: TurnPhase) =
            chat.copy(
                messageNodes =
                    listOf(
                        node.copy(
                            messages = listOf(node.currentMessage.withToolLifecycle(chat.id, phase))
                        )
                    )
            )
        val live = withPhase(TurnPhase.AWAITING_APPROVAL)
        assertEquals(1, pendingReplies(live, activeOnly = true).size)
        assertTrue(pendingReplies(live.copy(id = Uuid.random()), activeOnly = true).isEmpty())
        val stale = withPhase(TurnPhase.INTERRUPTED)
        assertTrue(pendingReplies(stale, activeOnly = true).isEmpty())
        assertFalse(pendingReplies(stale).single().current)
        val partial = chat(listOf(reply(tool("read", "memory_atom_read", "{"))))
        assertTrue(pendingReplies(partial, activeOnly = true).isEmpty())
    }
}
