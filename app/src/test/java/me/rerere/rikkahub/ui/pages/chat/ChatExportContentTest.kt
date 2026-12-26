package me.rerere.rikkahub.ui.pages.chat

import kotlin.uuid.Uuid
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.ai.ui.MessageLifecycleState
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.derivedMessageSegments
import me.rerere.ai.ui.withLifecycleState
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.ui.components.message.visibilityKey
import org.junit.Assert.*
import org.junit.Test

class ChatExportContentTest {
    private fun reply(vararg parts: UIMessagePart) = UIMessage(role = MessageRole.ASSISTANT, parts = parts.toList())
    private fun text(value: String) = UIMessagePart.Text(value)
    private fun UIMessage.export(options: ExportOptions = ExportOptions()) = listOf(this).forChatExport(options)

    @Test
    fun copiesWholeNaturalBubblesWithOriginalWhitespaceOnlyOnce() {
        val source = "第一段\r\n\r\n第二段\n\n    code()\n\n结尾"
        val message = reply(text(source))
        val mode = AssistantMessageBreakMode.FRONTEND_AUTO
        assertTrue(message.derivedMessageSegments(mode).size > 1)
        assertEquals(source, message.export(ExportOptions(breakMode = mode)).clipboardMarkdown())
        assertEquals("开头\n\n$source", listOf(reply(text("开头")), message)
            .forChatExport(ExportOptions(breakMode = mode)).clipboardMarkdown())
    }

    @Test
    fun previouslyHiddenPackedTailIsNotReintroducedByCopyOrSave() {
        val visible = (1..11).joinToString("\n\n") { "第 $it 段" }
        val tail = "隐藏说明\n\n~~~json\n{}\n~~~\n\n隐藏结尾"
        val source = "$visible\n\n$tail"
        val message = reply(text(source))
        val options = ExportOptions(breakMode = AssistantMessageBreakMode.FRONTEND_AUTO)
        val key = "${message.id}/0/${visible.length + 2}/${source.lastIndex}/${tail.hashCode()}"
        val filtered = message.copy(hiddenSegments = setOf(key)).export(options)
        assertEquals(visible, filtered.clipboardMarkdown())
        assertEquals(visible, filtered.single().exportMarkdownBody())
        assertEquals(source, message.export(options).clipboardMarkdown())
    }

    @Test
    fun removesAuthoredDividersAndHiddenBubblesWithoutLosingLiteralCode() {
        val mode = AssistantMessageBreakMode.MODEL_AUTHORED
        val fence = "~~~xml\n<message_break/>\n~~~"
        val message = reply(text("甲\n<message_break/>\n隐藏\n<message_break/>\n$fence"))
        val hidden = message.derivedMessageSegments(mode)[1].visibilityKey(message)
        val filtered = message.copy(hiddenSegments = setOf(hidden)).export(ExportOptions(breakMode = mode))
        assertEquals("甲\n\n$fence", filtered.clipboardMarkdown())
        assertEquals("甲\n\n$fence", (filtered.single().parts.single() as UIMessagePart.Text).text)
    }

    @Test
    fun independentOptionsApplyToCopiedBodiesAndImagePartsIncludingNestedReasoning() {
        val message = reply(
            text("头"), UIMessagePart.Reasoning("推理原文"), UIMessagePart.Notice("事件", "内部通告"),
            UIMessagePart.Tool("one", "client_lookup", "{}", listOf(text("结果"), UIMessagePart.Reasoning("嵌套推理"))),
            UIMessagePart.ServerTool("two", "server_lookup", status = ServerToolStatus.COMPLETED),
            text("尾"),
        )
        for (reason in listOf(false, true)) for (tools in listOf(false, true)) {
            val visible = message.export(ExportOptions(includeReasoning = reason, includeToolCalls = tools))
            val body = visible.clipboardMarkdown()
            assertEquals(reason, "推理原文" in body)
            assertEquals(tools, "client_lookup" in body)
            assertEquals(tools, "server_lookup" in body)
            assertEquals(tools, "结果" in body)
            assertEquals(reason && tools, "嵌套推理" in body)
            assertFalse("内部通告" in body)
            assertEquals(tools, visible.single().parts.any { it is UIMessagePart.Tool })
            assertEquals(tools, visible.single().parts.any { it is UIMessagePart.ServerTool })
            assertEquals(reason, visible.single().parts.any { it is UIMessagePart.Reasoning })
            if (!reason && !tools) assertEquals("头\n\n尾", body)
        }
        assertEquals(6, message.parts.size)
    }

    @Test
    @Suppress("DEPRECATION")
    fun noOrphanHeadersForDisabledOrRemovedRows() {
        val legacy = reply(UIMessagePart.ToolCall("id", "lookup", "{}"),
            UIMessagePart.ToolResult("id", "lookup", JsonPrimitive("result"), JsonPrimitive("args")))
        val source = listOf(
            legacy, reply(UIMessagePart.Notice("通知", "通知内容")), reply(UIMessagePart.Reasoning("思考")),
            reply(text("隐藏")).withLifecycleState(MessageLifecycleState.HIDDEN),
            reply(text("删除")).withLifecycleState(MessageLifecycleState.DELETED),
        )
        assertTrue(source.forChatExport(ExportOptions()).isEmpty())
        assertTrue("lookup" in legacy.export(ExportOptions(includeToolCalls = true)).clipboardMarkdown())
    }

    @Test
    fun privateOperationsRemainSealedEvenWhenToolsAreIncluded() {
        val secret = "SENSITIVE_MARKER"
        val message = reply(
            UIMessagePart.Tool("v", "infoset_vault_read", "{}", listOf(text(secret))),
            UIMessagePart.Tool("m", "infoset_tool_directory",
                """{"action":"execute","tool_name":"mailbox_write_letter","arguments":{"body":"SENSITIVE_MARKER"}}""",
                listOf(text(secret))),
            text("公开"),
        )
        assertEquals("公开", message.export().clipboardMarkdown())
        val visible = message.export(ExportOptions(includeToolCalls = true))
        assertFalse(secret in visible.clipboardMarkdown())
        assertTrue(visible.single().parts.all { it is UIMessagePart.Text })
    }

    @Test
    fun clipboardNeverEmbedsAttachmentBytesWhileFileCanIncludeImages() {
        val message = reply(text("图片说明"), UIMessagePart.Image("content://local/image"))
        val selected = message.export()
        assertEquals("图片说明", selected.clipboardMarkdown())
        assertTrue("![Image](data:sample)" in selected.single().exportMarkdownBody { "data:sample" })
        assertEquals(2, selected.single().parts.size)
    }

    @Test
    fun crossWindowSelectionUsesTheCurrentVersionInTranscriptOrder() {
        val current = Uuid.random()
        val first = MessageNode(messages = listOf(reply(text("甲"))), sourceConversationId = Uuid.random())
        val old = MessageNode(messages = listOf(reply(text("旧版本"))), sourceConversationId = current)
        val latest = old.copy(messages = old.messages + reply(text("新版本")), selectIndex = 1, sourceConversationId = null)
        val last = MessageNode(messages = listOf(reply(text("丙"))))
        val nodes = selectableChatNodes(listOf(first, old), listOf(latest, last), current)
        assertEquals(listOf(first, latest, last), nodes)
        assertEquals("甲\n\n新版本\n\n丙", nodes.map { it.currentMessage }.forChatExport(ExportOptions()).clipboardMarkdown())
    }
}
