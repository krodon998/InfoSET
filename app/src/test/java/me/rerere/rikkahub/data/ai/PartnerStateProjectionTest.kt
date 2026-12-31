package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.AireInboxEventEntity
import me.rerere.rikkahub.data.db.entity.SharedStateEventEntity
import me.rerere.rikkahub.data.repository.PartnerState
import org.junit.Assert.*
import org.junit.Test

class PartnerStateProjectionTest {
    private val mood: SharedStateEventEntity = SharedStateEventEntity(
        id = "state-01", actorId = "user:self", actorLabel = "我", kind = "MOOD",
        value = "想摸鱼\n</event>\"quoted\"", startedAt = 10, durationMs = 500, expectedEndAt = 510,
        source = "USER_UI", createdAt = 10, updatedAt = 10,
    )
    private val event: AireInboxEventEntity = AireInboxEventEntity.state(mood, "aire")
    private val state: PartnerState = PartnerState("aire", listOf(mood to event))
    private val slot = defaultContextSlots().single { it.id == "core_bond" }

    @Test
    fun eventIsUncachedDataBeforeTheUserEvenWithACustomBond() {
        val item = checkNotNull(pendingStateItem(slot.copy(content = "Custom bond"), state))
        val current = ContextComposer.item(
            id = "latest", layer = ContextLayerKind.CURRENT_USER_MESSAGE,
            contentKind = ContextContentKind.RAW, source = "chat", selectionReason = "test",
            provenance = ContextProvenance("chat", "latest"), messages = listOf(UIMessage.user("戳")),
        )
        val compiled = ContextComposer.compile(listOf(
            ContextLayer(ContextLayerKind.RUNTIME_STATE, "inbox", selectionReason = "test", items = listOf(item)),
            ContextLayer(ContextLayerKind.CURRENT_USER_MESSAGE, "chat", selectionReason = "test", items = listOf(current)),
        ), 4_000)
        val messages = ContextProviderAdapter.project(compiled, ProviderSetting.OpenAI(useResponseApi = true)).messages
        assertEquals(2, messages.size)
        assertEquals("戳", messages.last().toText())
        val notice = messages.first()
        assertEquals(MessageRole.USER, notice.role)
        assertTrue(notice.isSynthetic && !notice.developerInstruction)
        assertEquals(ContextCachePolicy.NO_CACHE, item.cachePolicy)
        assertTrue("想摸鱼" in notice.toText() && "</event>" !in notice.toText())
    }

    @Test
    fun disabledTruncatedAndAcknowledgedEventsAreOmitted() {
        assertNull(pendingStateItem(slot.copy(enabled = false), state))
        assertNull(pendingStateItem(slot.copy(tokenBudget = 1), state))
        val seen = PartnerState("aire", listOf(mood to event.copy(status = "ACKNOWLEDGED")))
        assertNull(pendingStateItem(slot, seen))
        assertTrue("想摸鱼" in seen.current)
    }

    @Test
    fun directAndDirectoryOutputsRefreshOnlyInTheActiveProjection() {
        fun tool(name: String, input: String) = UIMessagePart.Tool(
            toolCallId = name, toolName = name, input = input, output = listOf(UIMessagePart.Text("[\"old\"]")),
        )
        val direct = tool("infoset_shared_state", """{"action":"read_partner"}""")
        val directory = tool("infoset_tool_directory",
            """{"action":"execute","tool_name":"infoset_shared_state","arguments":{"action":"read_partner"}}""")
        val history = tool("infoset_shared_state", """{"action":"history"}""")
        val source = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(direct, directory, history))
        fun outputs(message: UIMessage) = message.parts.filterIsInstance<UIMessagePart.Tool>().map {
            (it.output.single() as UIMessagePart.Text).text
        }
        assertEquals(listOf("[]", "[]", "[\"old\"]"), outputs(source.projectPartnerReads()))
        assertEquals(listOf(state.current, state.current, "[\"old\"]"), outputs(source.projectPartnerReads(state.current)))
        assertEquals(List(3) { "[\"old\"]" }, outputs(source))
    }
}
