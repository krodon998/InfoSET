package me.rerere.rikkahub.ui.pages.chat

import kotlin.uuid.Uuid
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.MessageLifecycleState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withLifecycleState
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.NodeFavoriteTarget
import me.rerere.rikkahub.data.repository.NodeFavoriteAdapter
import me.rerere.rikkahub.ui.components.richtext.foldPreview
import me.rerere.rikkahub.ui.components.richtext.needsTextFold
import org.junit.Assert.*
import org.junit.Test

class MessageHitActionsTest {
    private val owner = Uuid.random()
    private val body = "命中\n" + "完整正文".repeat(200)
    private val old = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text(body)))
    private val active = old.copy(id = Uuid.random(), parts = listOf(UIMessagePart.Text("当前版本")))
    private val source = MessageNode(messages = listOf(old, active), selectIndex = 1)
    private val hit = MessageHit(owner.toString(), source.id.toString(), old.id.toString())
    private val options = ExportOptions()

    @Test fun exactVersionSurvivesAFavoriteRoundTripWithoutSwitchingTheChat() {
        val picked = requireNotNull(hit.resolve(source, options))
        val saved = NodeFavoriteAdapter.buildFavoriteEntity(
            NodeFavoriteTarget(owner, "窗口", source.id, picked, old.id), null, 123L
        )
        val ref = requireNotNull(NodeFavoriteAdapter.decodeRef(saved))
        val restored = MessageHit(ref.conversationId.toString(), ref.nodeId.toString(), ref.messageId?.toString())
        assertEquals(hit, restored)
        assertEquals(body.take(160), NodeFavoriteAdapter.decodeMeta(saved)?.previewText)
        assertEquals(body, restored.resolve(source, options)?.messages?.clipboardMarkdown())
        assertEquals(active, source.currentMessage)
        assertEquals(active.id, hit.copy(version = null).resolve(source, options)?.currentMessage?.id)
    }

    @Test fun pinnedPreviewResolvesWithinTheSourceNodeAndLegacyJsonKeepsFollowingTheSelection() {
        val saved = NodeFavoriteAdapter.buildFavoriteEntity(
            NodeFavoriteTarget(owner, "窗口", source.id, source, old.id), null, 123L
        )
        assertEquals(body.take(160), NodeFavoriteAdapter.decodeMeta(saved)?.previewText)
        val legacy = saved.copy(refJson = """{"conversationId":"$owner","nodeId":"${source.id}"}""")
        val ref = requireNotNull(NodeFavoriteAdapter.decodeRef(legacy))
        assertNull(ref.messageId)
        assertEquals(source.id, ref.nodeId)
    }

    @Test fun staleHiddenDeletedAndMismatchedHitsNeverSubstituteAnotherBranch() {
        assertNull(hit.resolve(source.copy(messages = listOf(active), selectIndex = 0), options))
        assertNull(hit.copy(node = Uuid.random().toString()).resolve(source, options))
        for (state in listOf(MessageLifecycleState.HIDDEN, MessageLifecycleState.DELETED)) {
            assertNull(hit.resolve(source.copy(messages = listOf(old.withLifecycleState(state), active)), options))
        }
    }

    @Test fun repeatedAttachmentsCountOnceAndCopiesKeepResultOrder() {
        val next = hit.copy(version = active.id.toString())
        val another = hit.copy(window = Uuid.random().toString())
        val hits = listOf(hit, hit, another, next, hit)
        assertEquals(listOf(hit, another, next), hits.actionTargets(HitAction.Copy))
        assertEquals(listOf(hit, another), hits.actionTargets(HitAction.Favorite))
    }

    @Test fun longSingleLinesAndMultilineBlocksFoldIndependentlyOfLanguage() {
        assertFalse("a".repeat(480).needsTextFold())
        assertTrue("a".repeat(481).needsTextFold())
        assertFalse(List(10) { "{}" }.joinToString("\r\n").needsTextFold())
        val lines = (1..11).joinToString("\n")
        assertTrue(lines.needsTextFold())
        assertEquals("1\n2\n3\n4…", lines.foldPreview())
        val emoji = "x".repeat(179) + "🌊" + body
        assertEquals("x".repeat(179) + "…", emoji.foldPreview())
        assertEquals(body, hit.resolve(source, options)?.messages?.clipboardMarkdown())
    }
}
