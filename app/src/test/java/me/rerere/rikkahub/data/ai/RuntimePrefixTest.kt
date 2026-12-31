package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import org.junit.Assert.*
import org.junit.Test

class RuntimePrefixTest {
    private val slot = defaultContextSlots().single { it.id == "runtime_state" }
    private val provider = ProviderSetting.OpenAI(useResponseApi = true)
    private val old = UIMessage.user("prior text")
    private val oldReply = UIMessage.assistant("prior reply")
    private fun project(history: List<UIMessage>, time: String?, special: String = "generic",
                        configured: ContextSlot = slot, customAnchors: Boolean = false): List<String> {
        val h = ContextComposer.historyLayers(history, 6)
        val runtime = ContextLayer(ContextLayerKind.RUNTIME_STATE, "fixture", selectionReason = "fixture",
            items = runtimePromptItems("provider", "model", "segment", "id", "generic", special, time,
                configured, customAnchors)).withSlot(configured)
        return ContextProviderAdapter.project(ContextComposer.compile(
            listOf(h.checkpoint, h.recentRaw, h.currentUserMessage, runtime), 4000), provider).messages.map(UIMessage::toText)
    }
    @Test fun unchangedDefaultRuntimeAllowsExactAppendOnlyWithoutTime() {
        val first = project(listOf(old, oldReply, UIMessage.user("current")), null)
        val second = project(listOf(old, oldReply, UIMessage.user("current"), UIMessage.assistant("reply"),
            UIMessage.user("follow-up")), null)
        assertEquals(first, second.take(first.size))
        assertTrue(first.first().contains("context_segment=segment"))
        assertEquals(1,first.count { it.contains("<runtime_state>") })
    }
    @Test fun liveClockAndSpecialUIInstructionNeverRewriteStablePriorHistory() {
        val first = project(listOf(old, oldReply, UIMessage.user("current")), "current-time-A", "special-A")
        val second = project(listOf(old, oldReply, UIMessage.user("current"), UIMessage.assistant("reply"),
            UIMessage.user("follow-up")), "current-time-B", "special-B")
        assertEquals(first.take(3), second.take(3))
        assertTrue(first[first.lastIndex-1].contains("current-time-A"))
        assertTrue(second[second.lastIndex-1].contains("current-time-B"))
        assertFalse(second.any { it.contains("current-time-A") || it.contains("special-A") })
        assertTrue(second[second.lastIndex-1].contains("special-B"))
    }
    @Test fun userMovedSlotAndCustomAnchorsKeepOriginalSingleRuntimePlacement() {
        val history = listOf(old, oldReply, UIMessage.user("current"))
        val custom = slot.copy(version = 2, insertionPoint = ContextInsertionPoint.AFTER_RECENT)
        val moved = project(history,"now","specific",custom)
        assertEquals(listOf("prior text","prior reply"), moved.take(2))
        val runtime = moved[moved.lastIndex-1]
        assertTrue(runtime.contains("now") && runtime.contains("specific") && runtime.contains("provider=provider"))
        assertEquals(1,moved.count { it.contains("<runtime_state>") })
        val anchored = project(history, "now", customAnchors = true)
        assertEquals(1,anchored.count { it.contains("<runtime_state>") })
        assertEquals("prior text",anchored.first())
    }
}
