package me.rerere.rikkahub.data.model

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.asModelHistoryVersion
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.partIdAt
import me.rerere.ai.ui.withStablePartIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class ConversationMessagesTest {
    @Test
    fun momentReturnFindsOriginalBranchAfterInsertionOnlyInsideSourceChat() {
        val original = UIMessage.assistant("synthetic")
        val source = MessageNode(messages = listOf(original, UIMessage.assistant("alternative")), selectIndex = 1)
        val chat = conversationOf(UIMessage.user("inserted").toMessageNode(), source)
        val location = chat.locateMomentOrigin(chat.id, original.id)!!
        assertEquals(1, location.nodeIndex)
        assertEquals(0, location.branchIndex)
        assertEquals(source.id, location.nodeId)
        assertNull(chat.locateMomentOrigin(Uuid.random(), original.id))
        assertNull(chat.deleteMessage(original.id)!!.locateMomentOrigin(chat.id, original.id))
    }

    @Test
    fun `permanent delete keeps stable message tombstone instead of removing node`() {
        val user = UIMessage.user("hi")
        val reply = UIMessage.assistant("hello")
        val conversation = conversationOf(user.toMessageNode(), reply.toMessageNode())

        val updated = conversation.deleteMessage(reply.id)!!
        val tombstone = updated.currentMessages.last()

        assertEquals(listOf(user.id, reply.id), updated.currentMessages.map { it.id })
        assertTrue(tombstone.isPermanentlyDeleted)
        assertTrue(tombstone.parts.isEmpty())
        assertEquals(MessageRole.ASSISTANT, tombstone.role)
    }

    @Test
    fun `permanent delete keeps branch identity and selected index`() {
        val first = UIMessage.assistant("first")
        val second = UIMessage.assistant("second")
        val conversation = conversationOf(MessageNode(messages = listOf(first, second), selectIndex = 1))

        val updated = conversation.deleteMessage(second.id)!!
        val node = updated.messageNodes.single()

        assertEquals(1, node.selectIndex)
        assertEquals(listOf(first.id, second.id), node.messages.map { it.id })
        assertEquals("first", node.messages[0].toText())
        assertTrue(node.messages[1].isPermanentlyDeleted)
    }

    @Test
    fun `deleting a missing message returns null`() {
        assertNull(conversationOf(UIMessage.user("hi").toMessageNode()).deleteMessage(Uuid.random()))
    }

    @Test
    fun `bulk delete applies the single-message lifecycle to every selected message`() {
        val first = UIMessage.user("first")
        val second = UIMessage.assistant("second")
        val third = UIMessage.user("third").copy(
            annotations = listOf(
                UIMessageAnnotation.ReplyReference(
                    targetMessageId = first.id,
                    targetRole = MessageRole.USER,
                    speakerSnapshot = "隐",
                    previewSnapshot = "first",
                )
            )
        )
        val conversation = conversationOf(
            first.toMessageNode(),
            second.toMessageNode(),
            third.toMessageNode(),
        )

        val deleted = conversation.deleteMessages(listOf(first.id, second.id, first.id))!!
        val reference = deleted.currentMessages[2].annotations
            .filterIsInstance<UIMessageAnnotation.ReplyReference>()
            .single()

        assertTrue(deleted.currentMessages[0].isPermanentlyDeleted)
        assertTrue(deleted.currentMessages[1].isPermanentlyDeleted)
        assertEquals("third", deleted.currentMessages[2].toText())
        assertEquals(DELETED_REPLY_PREVIEW, reference.previewSnapshot)
    }

    @Test
    fun `one actor can keep several independent reactions`() {
        val message = UIMessage.assistant("dessert").withStablePartIds()
        val node = message.toMessageNode()
        val first = conversationOf(node).toggleMessageReaction(
            node.id,
            message.id,
            message.partIdAt(0),
            "user:self",
            "隐",
            "💙",
        )
        val second = first.toggleMessageReaction(
            node.id,
            message.id,
            message.partIdAt(0),
            "user:self",
            "隐",
            "🍰",
        )

        assertEquals(listOf("💙", "🍰"), second.messageNodes.single().reactions.map { it.emoji })
    }

    @Test
    fun `toggling one reaction leaves the others and deleting its message clears it`() {
        val message = UIMessage.assistant("dessert")
        val node = message.toMessageNode()
        val reacted = conversationOf(node)
            .toggleMessageReaction(node.id, message.id, null, "user:self", "隐", "💙")
            .toggleMessageReaction(node.id, message.id, null, "user:self", "隐", "🍰")
            .toggleMessageReaction(node.id, message.id, null, "aire:self", "Aire", "💙")
        val toggled = reacted.toggleMessageReaction(
            node.id,
            message.id,
            null,
            "user:self",
            "隐",
            "💙",
        )

        assertFalse(toggled.messageNodes.single().reactions.any { it.actorId == "user:self" && it.emoji == "💙" })
        assertEquals(2, toggled.messageNodes.single().reactions.size)
        val deleted = toggled.deleteMessage(message.id)!!
        assertTrue(deleted.messageNodes.single().currentMessage.isPermanentlyDeleted)
        assertTrue(deleted.messageNodes.single().reactions.isEmpty())
    }

    @Test
    fun `hidden message preserves content and can be restored`() {
        val message = UIMessage.user("keep this in archive")
        val conversation = conversationOf(message.toMessageNode())

        val hidden = conversation.hideMessage(message.id)!!
        assertTrue(hidden.currentMessages.single().isHiddenFromTimeline)
        assertEquals("keep this in archive", hidden.currentMessages.single().toText())

        val restored = hidden.restoreHiddenMessage(message.id)!!
        assertFalse(restored.currentMessages.single().isHiddenFromTimeline)
        assertEquals("keep this in archive", restored.currentMessages.single().toText())
    }

    @Test
    fun `permanent delete invalidates reply snapshot and downstream checkpoint`() {
        val target = UIMessage.user("secret source")
        val reference = UIMessageAnnotation.ReplyReference(
            targetMessageId = target.id,
            targetRole = MessageRole.USER,
            speakerSnapshot = "隐",
            previewSnapshot = "secret source",
        )
        val reply = UIMessage.assistant("reply").copy(annotations = listOf(reference))
        val checkpoint = UIMessage.user("summary containing secret source").copy(isContextCheckpoint = true)
        val conversation = conversationOf(
            target.toMessageNode(),
            reply.toMessageNode(),
            checkpoint.toMessageNode(),
        ).copy(chatSuggestions = listOf("secret suggestion"))

        val deleted = conversation.deleteMessage(target.id)!!
        val updatedReference = deleted.messageNodes[1].currentMessage.annotations
            .filterIsInstance<UIMessageAnnotation.ReplyReference>()
            .single()

        assertEquals(DELETED_REPLY_PREVIEW, updatedReference.previewSnapshot)
        assertTrue(deleted.messageNodes[2].currentMessage.isPermanentlyDeleted)
        assertTrue(deleted.chatSuggestions.isEmpty())
        assertNull(deleted.locateReplyTarget(updatedReference))
    }

    @Test
    fun `editing a message adds a branch that keeps its model`() {
        val modelId = Uuid.random()
        val reply = UIMessage.assistant("old").copy(modelId = modelId)
        val conversation = conversationOf(reply.toMessageNode())

        val node = conversation.editMessageAsBranch(reply.id, listOf(UIMessagePart.Text("new"))).messageNodes.single()

        assertEquals(2, node.messages.size)
        assertEquals(1, node.selectIndex)
        assertNotEquals(reply.id, node.currentMessage.id)
        assertEquals("new", node.currentMessage.toText())
        assertEquals(MessageRole.ASSISTANT, node.currentMessage.role)
        assertEquals(modelId, node.currentMessage.modelId)
    }

    @Test
    fun `editing split reply preserves every part and its reference`() {
        val reference = UIMessageAnnotation.ReplyReference(
            targetMessageId = Uuid.random(),
            targetPartIndex = 1,
            targetRole = MessageRole.ASSISTANT,
            speakerSnapshot = "Aire",
            previewSnapshot = "target",
        )
        val original = UIMessage.user("old").copy(annotations = listOf(reference))
        val parts = listOf(
            UIMessagePart.Text("one"),
            UIMessagePart.Text("two"),
            UIMessagePart.Text("three"),
        )

        val edited = conversationOf(original.toMessageNode()).editMessage(original.id, parts).currentMessages.single()

        assertEquals(parts.map { it.text }, edited.parts.filterIsInstance<UIMessagePart.Text>().map { it.text })
        assertEquals(3, edited.parts.mapNotNull { it.partId }.distinct().size)
        assertEquals(listOf(reference), edited.annotations.filterIsInstance<UIMessageAnnotation.ReplyReference>())
        assertEquals("old", edited.asModelHistoryVersion().toText())
    }

    @Test
    fun `editing a checkpoint rewrites it in place`() {
        val checkpoint = UIMessage.user("summary").copy(isContextCheckpoint = true)
        val conversation = conversationOf(checkpoint.toMessageNode())

        val node = conversation.editMessage(checkpoint.id, listOf(UIMessagePart.Text("edited"))).messageNodes.single()

        assertEquals(listOf(checkpoint.id), node.messages.map { it.id })
        assertTrue(node.currentMessage.isContextCheckpoint)
        assertEquals("edited", node.currentMessage.toText())
    }

    @Test
    fun `conversation save fills legacy part ids without changing message text`() {
        val message = UIMessage.user("legacy")
        val conversation = conversationOf(message.toMessageNode())

        val migrated = conversation.fillPartIds().currentMessages.single()

        assertEquals("legacy", migrated.toText())
        assertEquals(message.id, migrated.id)
        assertTrue(migrated.parts.single().partId != null)
        assertEquals(migrated.partIdAt(0), conversation.fillPartIds().currentMessages.single().partIdAt(0))
    }

    @Test
    fun `editing creates branch owned part identities`() {
        val original = UIMessage.user("old").withStablePartIds()
        val sourcePartId = original.partIdAt(0)
        val editedParts = listOf((original.parts.single() as UIMessagePart.Text).copy(text = "new"))

        val edited = conversationOf(original.toMessageNode())
            .editMessageAsBranch(original.id, editedParts)
            .fillPartIds()
            .currentMessages
            .single()

        assertNotEquals(original.id, edited.id)
        assertNotEquals(sourcePartId, edited.partIdAt(0))
    }

    @Test
    fun `reply target locator finds an inactive branch and stable part`() {
        val intro = UIMessage.user("intro")
        val target = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("one"), UIMessagePart.Text("two")),
        ).withStablePartIds()
        val targetPartId = target.partIdAt(1)
        val reorderedTarget = target.copy(parts = listOf(target.parts[1], target.parts[0]))
        val activeBranch = UIMessage.assistant("other branch")
        val targetNode = MessageNode(
            messages = listOf(reorderedTarget, activeBranch),
            selectIndex = 1,
        )
        val conversation = conversationOf(intro.toMessageNode(), targetNode)
        val reference = UIMessageAnnotation.ReplyReference(
            targetMessageId = target.id,
            targetPartId = targetPartId,
            targetPartIndex = 1,
            targetRole = target.role,
            speakerSnapshot = "Aire",
            previewSnapshot = "two",
        )

        val location = conversation.locateReplyTarget(reference)!!

        assertEquals(1, location.nodeIndex)
        assertEquals(targetNode.id, location.nodeId)
        assertEquals(0, location.branchIndex)
        assertEquals(0, location.partIndex)
    }

    @Test
    fun `reply target locator returns null after target deletion`() {
        val reference = UIMessageAnnotation.ReplyReference(
            targetMessageId = Uuid.random(),
            targetRole = MessageRole.ASSISTANT,
            speakerSnapshot = "Aire",
            previewSnapshot = "snapshot",
        )

        assertNull(conversationOf(UIMessage.user("reply").toMessageNode()).locateReplyTarget(reference))
    }

    @Test
    fun `translation is set on the matching message without switching branches`() {
        val first = UIMessage.assistant("first")
        val second = UIMessage.assistant("second")
        val conversation = conversationOf(MessageNode(messages = listOf(first, second), selectIndex = 1))

        val node = conversation.withTranslation(first.id, "翻译").messageNodes.single()

        assertEquals(1, node.selectIndex)
        assertEquals("翻译", node.messages[0].translation)
        assertNull(node.messages[1].translation)
    }

    @Test
    fun `approval is recorded on the pending tool`() {
        val reply = toolReply(ToolApprovalState.Pending)
        val toolCallId = reply.getTools().single().toolCallId
        val conversation = conversationOf(reply.toMessageNode())

        val updated = conversation.withToolApproval(toolCallId, ToolApprovalState.Approved)!!

        assertEquals(ToolApprovalState.Approved, updated.currentMessages.single().getTools().single().approvalState)
    }

    @Test
    fun `approval for a tool that is no longer pending is ignored`() {
        val reply = toolReply(ToolApprovalState.Approved)
        val toolCallId = reply.getTools().single().toolCallId
        val conversation = conversationOf(reply.toMessageNode())

        assertNull(conversation.withToolApproval(toolCallId, ToolApprovalState.Denied("no")))
    }

    @Test
    fun `approval for a tool on an unselected branch is ignored`() {
        val pending = toolReply(ToolApprovalState.Pending)
        val toolCallId = pending.getTools().single().toolCallId
        val conversation = conversationOf(
            MessageNode(messages = listOf(pending, UIMessage.assistant("other")), selectIndex = 1)
        )

        assertNull(conversation.withToolApproval(toolCallId, ToolApprovalState.Approved))
    }

    @Test
    fun interruptRegeneratedReplyLeavesNewerMessagesAlone() {
        val partial = UIMessage.assistant("partial")
        val next = toolReply(ToolApprovalState.Pending)
        val chat = conversationOf(partial.toMessageNode(), next.toMessageNode())
        val updated = chat.cancelInterruptedTools("interrupted", partial.id)!!
        assertEquals("partial", updated.currentMessages.first().toText())
        assertEquals("interrupted", updated.currentMessages.first().interruption)
        assertEquals(next, updated.currentMessages.last())
        assertNull(chat.cancelInterruptedTools("interrupted", Uuid.random()))
    }

    @Test
    fun userStopMarksOnlyInFlightToolsAsCancelRequested() {
        val pending = toolReply(ToolApprovalState.Approved)
        val started = pending.getTools().single().copy(startedAt = kotlin.time.Clock.System.now())
        val next = started.copy(toolCallId = "later", startedAt = null)
        val chat = conversationOf(pending.copy(parts = listOf(started, next)).toMessageNode())
        val tools = chat.cancelInterruptedTools()!!.currentMessages.last().getTools()
        assertTrue((tools.first().output.single() as UIMessagePart.Text).text.contains("cancel_requested"))
        assertTrue((tools.last().output.single() as UIMessagePart.Text).text.contains("cancelled"))
        assertTrue(tools.all { it.isExecuted })
    }

    @Test
    fun `interrupted tools on the last message get a cancelled result`() {
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            toolReply(ToolApprovalState.Approved).toMessageNode(),
        )

        val tool = conversation.cancelInterruptedTools()!!.currentMessages.last().getTools().single()

        assertTrue(tool.isExecuted)
        assertTrue((tool.output.single() as UIMessagePart.Text).text.contains("cancelled"))
    }

    @Test
    fun `nothing to cancel returns null`() {
        val conversation =
            conversationOf(UIMessage.user("hi").toMessageNode(), UIMessage.assistant("done").toMessageNode())

        assertNull(conversation.cancelInterruptedTools())
        assertNull(Conversation.ofId(Uuid.random()).cancelInterruptedTools())
    }

    @Test
    fun `direct correction preserves message identity and original provider history`() {
        val original = UIMessage.user("teh answer").withStablePartIds()
        val conversation = conversationOf(original.toMessageNode())

        val corrected = conversation.editMessage(
            original.id,
            listOf(UIMessagePart.Text("the answer")),
        ).currentMessages.single()

        assertEquals(original.id, corrected.id)
        assertEquals(original.createdAt, corrected.createdAt)
        assertEquals("the answer", corrected.toText())
        assertEquals("teh answer", corrected.asModelHistoryVersion().toText())
    }

    @Test
    fun reactionsOnSeparateSegmentsCanBeRemovedIndependently() {
        val message = UIMessage.assistant("one, two")
        val node = message.toMessageNode()
        val part = Uuid.random()
        fun Conversation.toggle(segment: Int) =
            toggleMessageReaction(node.id, message.id, part, "user", "user", "🪐", segment)
        val result = conversationOf(node).toggle(0).toggle(1).toggle(0)
        assertEquals(1, result.messageNodes.single().reactions.single().segmentIndex)
    }

    @Test
    fun stoppedBeforeTextLeavesNoAssistantRowOrSyntheticTurn() {
        val user = UIMessage.user("问一句")
        for (parts in listOf(emptyList(), listOf(UIMessagePart.Text("  \n")),
            listOf(UIMessagePart.Reasoning(""), UIMessagePart.Text(" ")))) {
            val seed = UIMessage(role = MessageRole.ASSISTANT, parts = parts, runtimeTaskId = "old")
            val chat = conversationOf(user.toMessageNode(), seed.toMessageNode())
            val stopped = chat.cancelInterruptedTools("interrupted", seed.id)!!
            assertEquals(listOf(user), stopped.removeEmptyRuntimeReply("old").currentMessages)
            assertEquals(listOf(user), stopped.removeStaleEmptyRuntimeReplies().currentMessages)
            assertEquals(chat, chat.removeEmptyRuntimeReply("new"))
        }
    }

    @Test
    fun unfinishedToolFragmentDoesNotLeaveTextForTheNextTurn() {
        val partial = UIMessage(role = MessageRole.ASSISTANT, runtimeTaskId = "old",
            parts = listOf(UIMessagePart.Tool(toolCallId = "unfinished", toolName = "search", input = "{")))
        val chat = conversationOf(partial.toMessageNode())
        val stopped = chat.cancelInterruptedTools("interrupted_before_dispatch", partial.id)!!
        assertTrue(stopped.currentMessages.single().parts.isEmpty())
        assertTrue(stopped.removeEmptyRuntimeReply("old").currentMessages.isEmpty())
    }

    @Test
    fun interruptedReasoningStaysInArchiveButIsNotAReplyToTheNextRequest() {
        val reply = UIMessage(role = MessageRole.ASSISTANT, runtimeTaskId = "old",
            parts = listOf(UIMessagePart.Reasoning("未完成的思考"), UIMessagePart.Text(" ")))
        val stopped = conversationOf(reply.toMessageNode()).cancelInterruptedTools("interrupted", reply.id)!!
            .removeEmptyRuntimeReply("old").currentMessages.single()
        assertEquals(reply.parts, stopped.parts)
        assertNull(stopped.forGeneration(false, null, null))
        val partial = stopped.copy(parts = stopped.parts + UIMessagePart.Text("已回复的一段"))
        assertEquals(partial, partial.forGeneration(false, null, null))
    }

    @Test
    fun reopeningSkipsConsecutiveEmptyRetriesAndStopsAtTheFirstRealVersion() {
        val original = UIMessage.assistant("原来的回复")
        val blank = UIMessage.assistant("   ").copy(runtimeTaskId = "a")
        val latest = UIMessage.assistant("").copy(runtimeTaskId = "b")
        val versions = listOf(original, blank, latest)
        val chat = conversationOf(MessageNode(messages = versions, selectIndex = 2))
        val cleaned = chat.removeStaleEmptyRuntimeReplies()
        assertEquals(listOf(original), cleaned.messageNodes.single().messages)
        assertEquals(cleaned, cleaned.removeStaleEmptyRuntimeReplies())
        assertEquals(listOf(original, blank), chat.removeEmptyRuntimeReply("b").messageNodes.single().messages)
        val untouched = conversationOf(MessageNode(messages = versions, selectIndex = 0))
        assertEquals(untouched, untouched.removeStaleEmptyRuntimeReplies())
    }

    @Test
    fun blankRegenerationOnlyRemovesTheNewVersionAndKeepsToolReceipts() {
        val original = UIMessage.assistant("原来的回复")
        val blank = UIMessage.assistant("   ").copy(runtimeTaskId = "old")
        val node = MessageNode(messages = listOf(original, blank), selectIndex = 1)
        val operation = toolReply(ToolApprovalState.Approved).copy(runtimeTaskId = "old")
        val chat = conversationOf(node, operation.toMessageNode())
        val stopped = chat.cancelInterruptedTools("interrupted_before_dispatch", operation.id)!!
        val cleaned = stopped.removeEmptyRuntimeReply("old")
        assertEquals(listOf(original), cleaned.messageNodes.first().messages)
        assertEquals(node.id, cleaned.messageNodes.first().id)
        assertEquals(0, cleaned.messageNodes.first().selectIndex)
        assertTrue(cleaned.currentMessages.last().getTools().single().isExecuted)
        assertEquals(cleaned, cleaned.removeStaleEmptyRuntimeReplies())
    }

    private fun conversationOf(vararg nodes: MessageNode) =
        Conversation.ofId(Uuid.random()).copy(messageNodes = nodes.toList())

    private fun toolReply(approvalState: ToolApprovalState) = UIMessage(
        role = MessageRole.ASSISTANT,
        parts = listOf(
            UIMessagePart.Tool(
                toolCallId = Uuid.random().toString(),
                toolName = "workspace_shell",
                input = "{}",
                approvalState = approvalState,
            )
        ),
    )
}
