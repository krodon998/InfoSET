package me.rerere.rikkahub.data.model

import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.partIdAt
import me.rerere.ai.ui.withStablePartIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

class ConversationForkTest {
    @Test fun draftReplacesUserTurnAndKeepsAssistantTurn() {
        val prefix = UIMessage.assistant("前文")
        val old = UIMessage.user("daddy！测试一下分支！")
        val after = UIMessage.assistant("原回复")
        val input = UIMessage.user("测试分支-2！")
        val source = Conversation(assistantId = Uuid.random(), config = ConversationConfig(), messageNodes = emptyList())
            .updateCurrentMessages(listOf(prefix, old, after))
        val child = requireNotNull(source.forkForSend(old.id, null, input) { it })
        assertEquals(listOf(prefix.id, input.id), child.currentMessages.map { it.id })
        assertEquals(source.messageNodes[1].id, child.config?.forkOrigin?.parentNode)
        assertEquals(child.messageNodes.last().id, child.config?.forkOrigin?.childNode)
        val continuation = requireNotNull(source.forkForSend(after.id, null, input) { it })
        assertEquals(listOf(prefix.id, old.id, after.id, input.id), continuation.currentMessages.map { it.id })
        assertEquals(continuation.messageNodes[2].id, continuation.config?.forkOrigin?.childNode)
        assertEquals(listOf(prefix.id, old.id, after.id), source.currentMessages.map { it.id })
        assertNull(source.forkForSend(Uuid.random(), null, input) { it })
    }

    @Test fun bothSwitchEndpointsBindThePressedMessageAndDiscardOnlyItsTail() {
        val before = UIMessage.assistant("上一条")
        val pressed = UIMessage.user("在吗")
        val after = UIMessage.assistant("后续")
        val source = Conversation(assistantId = Uuid.random(), config = ConversationConfig(), messageNodes = emptyList())
            .updateCurrentMessages(listOf(before, pressed, after))
        val child = requireNotNull(source.fork(pressed.id, emptySet()) { it })
        val origin = requireNotNull(child.config?.forkOrigin)
        assertEquals(source.messageNodes[1].id, origin.parentNode)
        assertEquals(child.messageNodes[1].id, origin.childNode)
        assertEquals(pressed.id, child.currentMessages.last().id)
        val rows = listOf(BranchMetadata(source.id, "主线", null), BranchMetadata(child.id, "分支", origin))
        assertEquals(setOf(origin.parentNode), branchSwitches(source.id, rows).keys)
        assertEquals(setOf(origin.childNode), branchSwitches(child.id, rows).keys)
        val old = UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("A"), UIMessagePart.Text("B")))
        val part = requireNotNull(old.partIdAt(0))
        val legacy = source.copy(messageNodes = listOf(old.toMessageNode()))
        val exact = requireNotNull(legacy.fork(old.id, emptySet(), part) { it })
        assertEquals(1, exact.currentMessages.single().parts.size)
        assertEquals(part, exact.currentMessages.single().partIdAt(0))
    }

    @Test
    fun `alternate reply starts before the selected message including at the beginning`() {
        val first = UIMessage.assistant("先前的回复")
        val reply = UIMessage.user("原来的答法")
        val source = Conversation(assistantId = Uuid.random(), config = ConversationConfig(),
            messageNodes = listOf(first.toMessageNode(), reply.toMessageNode()))
        fun forkAt(message: UIMessage) = source.fork(message.id, emptySet(), beforeMessage = true,
            newTitle = "未命名分支") { error("Unexpected file copy") }!!
        val fork = forkAt(reply)
        assertEquals(listOf(first.id), fork.currentMessages.map { it.id })
        assertEquals(fork.messageNodes.single().id, fork.config?.forkOrigin?.childNode)
        assertEquals("未命名分支", fork.title)
        val empty = forkAt(first)
        assertEquals(emptyList<UIMessage>(), empty.currentMessages)
        assertEquals(empty.id, empty.config?.forkOrigin?.childNode)
    }

    @Test
    fun `fork inherits folder and workspace context`() {
        val message = UIMessage.user("hello")
        val source = Conversation(
            assistantId = Uuid.random(),
            title = "Source conversation",
            messageNodes = listOf(message.toMessageNode()),
            config = ConversationConfig(chatModelId = Uuid.random(), reasoningLevel = ReasoningLevel.HIGH),
            workspaceCwd = "/workspace/project",
            folderId = Uuid.random(),
            isPinned = true,
        )

        val fork = source.fork(message.id, emptySet()) { it }!!

        assertNotEquals(source.id, fork.id)
        assertEquals(source.assistantId, fork.assistantId)
        assertEquals(source.config, fork.config?.copy(forkOrigin = null))
        assertEquals(ConversationForkOrigin(source.id, source.messageNodes.last().id, fork.messageNodes.last().id), fork.config?.forkOrigin)
        assertEquals(source.workspaceCwd, fork.workspaceCwd)
        assertEquals(source.folderId, fork.folderId)
        assertEquals("Source conversation(1)", fork.title)
        assertFalse(fork.isPinned)
    }

    @Test
    fun `switch cycles siblings and isolates independent fork points and legacy rows`() {
        val root = Uuid.random()
        val node = Uuid.random()
        val other = Uuid.random()
        val first = BranchMetadata(Uuid.random(), "first", ConversationForkOrigin(root, node, Uuid.random()))
        val second = BranchMetadata(Uuid.random(), "second", ConversationForkOrigin(root, node, Uuid.random()))
        val separate = BranchMetadata(Uuid.random(), "nested", ConversationForkOrigin(first.id, other, Uuid.random()))
        val legacy = BranchMetadata(Uuid.random(), "root(1)", null)
        val rows = listOf(BranchMetadata(root, "root", null), first, second, separate, legacy)
        var target = BranchEndpoint(root, node)
        val routeIds = mutableSetOf<Uuid>()
        repeat(3) {
            routeIds.add(target.conversationId)
            target = branchSwitches(target.conversationId, rows).getValue(target.nodeId).next
        }
        assertEquals(setOf(root, first.id, second.id), routeIds)
        assertEquals(BranchEndpoint(root, node), target)
        assertEquals(separate.id, branchSwitches(first.id, rows).getValue(other).next.conversationId)
        assertEquals(emptyMap<Uuid, BranchSwitch>(), branchSwitches(legacy.id, rows))
        assertEquals(emptyMap<Uuid, BranchSwitch>(), branchSwitches(second.id, rows.filter { it.id != root }))
    }

    @Test
    fun `join keeps live relatives across archived parents and rejects disconnected histories`() {
        val root = BranchMetadata(Uuid.random(), "主线", null)
        fun child(parent: Uuid) = BranchMetadata(Uuid.random(), "未命名分支",
            ConversationForkOrigin(parent, Uuid.random(), Uuid.random()))
        val middle = child(root.id)
        val leaf = child(middle.id)
        val archived = middle.copy(join = BranchJoin(root.id, middle.id, null, "user:self", 5L, "摘要"))
        val missing = Uuid.random()
        val orphan = child(missing)
        val siblingOrphan = child(missing)
        val rows = listOf(root, archived, leaf, orphan, siblingOrphan)
        assertEquals(listOf(leaf), joinCandidates(root.id, rows))
        assertEquals(listOf(root), joinCandidates(leaf.id, rows))
        assertEquals(emptyList<BranchMetadata>(), joinCandidates(archived.id, rows))
        assertEquals(emptyList<BranchMetadata>(), joinCandidates(orphan.id, rows))
    }

    @Test
    fun `fork title increments existing numeric suffix instead of stacking`() {
        assertEquals("Chat(2)", forkConversationTitle("Chat(1)", emptySet()))
        assertEquals("Chat(4)", forkConversationTitle("Chat(1)", setOf("Chat(2)", "Chat(3)")))
        assertEquals("Chat(1)", forkConversationTitle("Chat", emptySet()))
        assertEquals("Chat(2)", forkConversationTitle("Chat", setOf("Chat(1)")))
        assertEquals("Chat(abc)(1)", forkConversationTitle("Chat(abc)", emptySet()))
    }

    @Test
    fun `fork keeps nodes up to the message with new ids and the same branches`() {
        val question = UIMessage.user("question")
        val first = UIMessage.assistant("first")
        val second = UIMessage.assistant("second")
        val answerNode = MessageNode(messages = listOf(first, second), selectIndex = 1)
        val source = Conversation.ofId(
            Uuid.random(),
            messages = listOf(question.toMessageNode(), answerNode, UIMessage.user("later").toMessageNode()),
        )

        val fork = source.fork(first.id, emptySet()) { it }!!

        assertEquals(2, fork.messageNodes.size)
        assertNotEquals(answerNode.id, fork.messageNodes[1].id)
        assertEquals(listOf(first.id, second.id), fork.messageNodes[1].messages.map { it.id })
        assertEquals(1, fork.messageNodes[1].selectIndex)
    }

    @Test
    fun `fork copies local attachments including files inside tool results`() {
        val local = "file:///data/upload/a.png"
        val nested = "file:///data/upload/b.png"
        val remote = "https://example.com/c.png"
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Image(local),
                UIMessagePart.Image(remote),
                UIMessagePart.Tool(
                    toolCallId = "call",
                    toolName = "render",
                    input = "{}",
                    output = listOf(UIMessagePart.Image(nested)),
                ),
            ),
        )
        val source = Conversation.ofId(Uuid.random(), messages = listOf(message.toMessageNode()))

        val fork = source.fork(message.id, emptySet()) { "$it.copy" }!!

        val parts = fork.messageNodes.single().currentMessage.parts
        assertEquals("$local.copy", (parts[0] as UIMessagePart.Image).url)
        assertEquals(remote, (parts[1] as UIMessagePart.Image).url)
        // 两个会话各删各的附件，工具结果里的文件也不能共用
        assertEquals("$nested.copy", ((parts[2] as UIMessagePart.Tool).output.single() as UIMessagePart.Image).url)
    }

    @Test
    fun `fork at a missing message gives nothing`() {
        val source = Conversation.ofId(Uuid.random(), messages = listOf(UIMessage.user("hi").toMessageNode()))

        assertNull(source.fork(Uuid.random(), emptySet()) { error("Must not copy files") })
    }

    @Test
    fun `fork through a stable part keeps only the selected branch prefix`() {
        val first = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("one"),
                UIMessagePart.Text("two"),
                UIMessagePart.Text("three"),
            ),
        ).withStablePartIds()
        val alternative = UIMessage.assistant("other branch")
        val node = MessageNode(messages = listOf(first, alternative), selectIndex = 1)
        val source = Conversation.ofId(Uuid.random(), messages = listOf(node)).copy(config = ConversationConfig())

        val fork = source.fork(first.id, emptySet(), first.partIdAt(1)) { it }!!

        assertEquals(first.partIdAt(1), fork.config?.forkOrigin?.partId)
        assertEquals(1, fork.messageNodes.single().messages.size)
        assertEquals(0, fork.messageNodes.single().selectIndex)
        assertEquals(listOf("one", "two"), fork.currentMessages.single().parts.map { (it as UIMessagePart.Text).text })
        assertNull(source.fork(first.id, emptySet(), Uuid.random()) { it })
    }

    @Test
    fun `fork preserves message ids so reply references stay resolvable`() {
        val target = UIMessage.assistant("target")
        val reference = UIMessageAnnotation.ReplyReference(
            targetMessageId = target.id,
            targetPartIndex = 0,
            targetRole = target.role,
            speakerSnapshot = "Aire",
            previewSnapshot = "target",
        )
        val reply = UIMessage.user("reply").copy(annotations = listOf(reference))
        val source = Conversation.ofId(
            Uuid.random(),
            messages = listOf(target.toMessageNode(), reply.toMessageNode()),
        )

        val fork = source.fork(reply.id, emptySet()) { it }!!

        assertEquals(target.id, fork.currentMessages.first().id)
        assertEquals(reference, fork.currentMessages.last().annotations.single())
        assertEquals(target.id, (fork.currentMessages.last().annotations.single() as UIMessageAnnotation.ReplyReference).targetMessageId)
    }
}
