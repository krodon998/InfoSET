package me.rerere.rikkahub.data.model

import me.rerere.ai.ui.UIMessage
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.uuid.Uuid

class ConversationUpsertMessageTest {
    private val user = UIMessage.user("question")
    private val answer = UIMessage.assistant("first answer")
    private val followUp = UIMessage.user("follow up")

    @Test
    fun `reply to a missing node is appended as a new node`() {
        val nodeId = Uuid.random()
        val conversation = conversationOf(user.toMessageNode())

        val updated = conversation
            .upsertMessage(nodeId, UIMessage.assistant("partial"))
            .let { it.upsertMessage(nodeId, it.messageNodes.last().messages.single().copy(parts = UIMessage.assistant("full").parts)) }

        assertEquals(nodeId, updated.messageNodes.last().id)
        assertEquals(listOf("question", "full"), updated.currentMessages.map { it.toText() })
    }

    @Test
    fun `regenerated reply becomes a selected branch of its node`() {
        val answerNode = answer.toMessageNode()
        val conversation = conversationOf(user.toMessageNode(), answerNode, followUp.toMessageNode())

        val updated = conversation.upsertMessage(answerNode.id, UIMessage.assistant("second answer"))

        val node = updated.messageNodes[1]
        assertEquals(listOf("first answer", "second answer"), node.messages.map { it.toText() })
        assertEquals(1, node.selectIndex)
        assertEquals(followUp.id, updated.messageNodes[2].currentMessage.id)
    }

    @Test
    fun `nodes removed before the reply node do not shift where the reply is written`() {
        val answerNode = answer.toMessageNode()
        val conversation = conversationOf(user.toMessageNode(), answerNode)
            .let { it.copy(messageNodes = it.messageNodes.drop(1)) }

        val updated = conversation.upsertMessage(answerNode.id, answer.copy(parts = UIMessage.assistant("streamed").parts))

        assertEquals(1, updated.messageNodes.size)
        assertEquals(listOf("streamed"), updated.messageNodes.single().messages.map { it.toText() })
    }

    @Test
    fun `failed empty runtime reply is removed without deleting an older branch`() {
        val task = "chat-runtime-test"
        val answerNode = answer.toMessageNode()
        val empty = UIMessage.assistant("").copy(parts = emptyList(), runtimeTaskId = task)
        val fresh = conversationOf(user.toMessageNode()).upsertMessage(Uuid.random(), empty)
        assertEquals(listOf("question"), fresh.removeEmptyRuntimeReply(task).currentMessages.map { it.toText() })

        val regenerated = conversationOf(user.toMessageNode(), answerNode)
            .upsertMessage(answerNode.id, empty)
            .removeEmptyRuntimeReply(task)
        assertEquals(listOf("question", "first answer"), regenerated.currentMessages.map { it.toText() })
        assertEquals(1, regenerated.messageNodes[1].messages.size)
    }

    @Test
    fun `partial runtime reply is preserved on failure cleanup`() {
        val task = "chat-runtime-partial"
        val partial = UIMessage.assistant("half reply").copy(runtimeTaskId = task)
        val nodeId = Uuid.random()
        val conversation = conversationOf(user.toMessageNode()).upsertMessage(nodeId, partial)

        val updated = conversation.removeEmptyRuntimeReply(task)

        assertEquals(listOf("question", "half reply"), updated.currentMessages.map { it.toText() })
    }

    @Test
    fun `loading cleanup removes stale empty runtime replies from older builds`() {
        val firstTask = "stale-runtime-1"
        val secondTask = "stale-runtime-2"
        val firstEmpty = UIMessage.assistant("").copy(parts = emptyList(), runtimeTaskId = firstTask)
        val secondEmpty = UIMessage.assistant("").copy(parts = emptyList(), runtimeTaskId = secondTask)
        val oldBranch = UIMessage.assistant("old answer")
        val secondNode = MessageNode(messages = listOf(oldBranch, secondEmpty), selectIndex = 1)
        val partial = UIMessage.assistant("half reply").copy(runtimeTaskId = "partial-runtime")

        val conversation = conversationOf(
            user.toMessageNode(),
            firstEmpty.toMessageNode(),
            secondNode,
            partial.toMessageNode(),
        )

        val cleaned = conversation.removeStaleEmptyRuntimeReplies()

        assertEquals(
            listOf("question", "old answer", "half reply"),
            cleaned.currentMessages.map { it.toText() },
        )
    }

    @Test
    fun `updating a reply keeps the branch the user switched to`() {
        val regenerated = UIMessage.assistant("second answer")
        val answerNode = MessageNode(messages = listOf(answer, regenerated), selectIndex = 0)
        val conversation = conversationOf(user.toMessageNode(), answerNode)

        val updated = conversation.upsertMessage(answerNode.id, regenerated.copy(parts = UIMessage.assistant("longer").parts))

        assertEquals(0, updated.messageNodes[1].selectIndex)
        assertEquals("longer", updated.messageNodes[1].messages[1].toText())
    }

    private fun conversationOf(vararg nodes: MessageNode) =
        Conversation.ofId(Uuid.random(), messages = nodes.toList())
}
