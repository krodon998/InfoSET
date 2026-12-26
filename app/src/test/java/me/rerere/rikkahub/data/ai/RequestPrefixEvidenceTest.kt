package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.*
import org.junit.Test

class RequestPrefixEvidenceTest {
    private val tracker = RequestPrefixTracker()
    private val provider = ProviderSetting.OpenAI()
    private val params = TextGenerationParams(model = Model(modelId = "example", displayName = "Example"),
        contextSegmentId = "segment-a")
    private val identity = UIMessage.system("stable identity")
    private val human = UIMessage.user("user input")
    private val assistant = UIMessage.assistant("answer")

    @Test fun crossTurnAppendPreservesOldProjectedTextWithoutPersistingContent() {
        val first = tracker.observe("conversation", provider, params, listOf(identity, human))
        assertNull(first.commonTextChars)
        val next = tracker.observe("conversation", provider, params,
            listOf(identity, human, assistant, UIMessage.user("new input")))
        assertEquals("CROSS_TURN", next.relation)
        assertEquals(true, next.sameSegment)
        assertEquals("APPENDED", next.changeKind)
        assertEquals("stable identity".length + "user input".length, next.commonTextChars)
        assertEquals(true, next.sameToolSchema)
        assertFalse(next.toString().contains("stable identity"))
        assertFalse(next.toString().contains("user input"))
    }

    @Test fun sameSegmentMayChangeBeforeHistoryAndToolsAreComparedSeparately() {
        val stable = UIMessage.system("stable")
        tracker.observe("conversation", provider, params, listOf(stable, UIMessage.user("volatile").copy(isSynthetic = true), human))
        val otherTools = params.copy(tools = listOf(Tool("read", "read", parameters = {
            InputSchema.Obj(buildJsonObject {})
        }) { emptyList() }))
        val next = tracker.observe("conversation", provider, otherTools,
            listOf(stable, UIMessage.user("new volatile").copy(isSynthetic = true), human))
        assertEquals("SAME_TURN", next.relation)
        assertEquals(true, next.sameSegment)
        assertEquals("SYNTHETIC_CONTEXT", next.changeKind)
        assertEquals("stable".length, next.commonTextChars)
        assertEquals(false, next.sameToolSchema)
    }

    @Test fun changedRouteIsNotComparableAndOtherConversationHasNoBaseline() {
        tracker.observe("a", provider, params, listOf(identity, human))
        assertNull(tracker.observe("b", provider, params, listOf(identity, human)).commonTextChars)
        val changed = tracker.observe("a", provider, params.copy(model = Model(modelId = "other", displayName = "Other")),
            listOf(identity, human))
        assertEquals("ROUTE_CHANGED", changed.relation)
        assertNull(changed.commonTextChars)
        val reset = RequestPrefixTracker().observe("a", provider, params, listOf(identity, human))
        assertEquals("FIRST_OR_PROCESS_RESTART", reset.relation)
    }
}
