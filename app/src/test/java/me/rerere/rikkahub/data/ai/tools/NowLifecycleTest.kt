package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostSnapshotState
import org.junit.Assert.*
import org.junit.Test

class NowLifecycleTest {
    private val body = "正文".repeat(120) + "🪐"
    private val post = DynamicPostEntity(
        id = "p", authorId = "a", authorLabel = "A", body = body,
        status = "PUBLISHED", sourceKind = "NATIVE", createdAt = 1, updatedAt = 2,
    )
    private val favorite = DynamicPostInteractionEntity(
        id = "f", postId = "p", actorId = "a", actorLabel = "A", type = "FAVORITE",
        source = "NATIVE", createdAt = 3, updatedAt = 3,
    )
    private val state = DynamicPostSnapshotState(post, emptyList(), listOf(favorite))

    @Test fun listDefaultsToBoundedTextWhileReadPreservesTheBody() {
        val summary = postDetails(state, 3, full = false)
        assertFalse("body" in summary)
        assertEquals(body.take(160) + "…", summary.getValue("preview").jsonPrimitive.content)
        assertEquals(body, postDetails(state, 20).getValue("body").jsonPrimitive.content)
        assertEquals("…", "🪐".nowPreview(1))
    }

    @Test fun favoritesAreReadBackForTheViewerWithoutExposingOtherFavorites() {
        assertTrue(postDetails(state, 3).getValue("favorite").jsonPrimitive.boolean)
        assertFalse(state.hasNowFavorite("someone_else"))
        assertTrue(postDetails(state, 3).getValue("interactions").jsonArray.isEmpty())
    }

    @Test fun requestKeysAndRevisionsAreActorScoped() {
        val normalized = normalizeNowRequest(buildJsonObject {
            put("requestId", "retry")
            put("expectedRevision", 2)
        })
        assertEquals("retry", normalized.getValue("request_id").jsonPrimitive.content)
        nowCheckRevision(normalized, listOf(state))
        assertTrue(runCatching { nowCheckRevision(normalized, listOf(state.copy(post = post.copy(updatedAt = 4)))) }.isFailure)
        assertEquals(nowRequestKey("a", "retry"), nowRequestKey("a", "retry"))
        assertNotEquals(nowRequestKey("a", "retry"), nowRequestKey("b", "retry"))
        assertTrue(runCatching {
            normalizeNowRequest(buildJsonObject { put("requestId", "test"); put("request_id", "other") })
        }.isFailure)
    }

    @Test fun statesAndCursorsExposeOnlyExecutableChoices() {
        assertTrue("schedule" in nowAllowedActions("DRAFT"))
        assertFalse("edit_body" in nowAllowedActions("DRAFT"))
        assertEquals(listOf("restore"), nowAllowedActions("DELETED"))
        assertTrue(nowAllowedActions("DELETED", recoverable = false).isEmpty())
        assertEquals(123L to "post:one", buildJsonObject { put("cursor", "123:post:one") }.nowCursor())
        assertTrue(runCatching { buildJsonObject { put("cursor", "123:") }.nowCursor() }.isFailure)
        assertTrue(runCatching { buildJsonObject { put("limit", 101) }.nowLimit() }.isFailure)
    }

    @Test fun concurrentDiscussionChangesAreVisibleWithoutExposingPartnerBookmarks() {
        val old = state.discussionRevision("a")
        val partner = favorite.copy(id = "other", actorId = "user:self")
        val extra = state.copy(interactions = state.interactions + partner)
        assertEquals(old, extra.discussionRevision("a"))
        val comment = partner.copy(type = "COMMENT", value = "评论")
        val changed = state.copy(interactions = state.interactions + comment)
        val expected = buildJsonObject { put("expected_discussion_revision", old) }
        nowCheckRevision(expected, listOf(state))
        val error = runCatching { nowCheckRevision(expected, listOf(changed)) }.exceptionOrNull()
        assertEquals("discussion_conflict", (error as NowStateError).code)
        assertTrue("reply" in changed.availableActions("a"))
        assertFalse("delete_comment" in changed.availableActions("a"))
        assertFalse("reply" in state.availableActions("a"))
        assertTrue("favorite" in state.availableActions("a"))
        assertTrue("edit_body" in state.availableActions("a"))
    }

    @Test fun bulkRevisionsAreCheckedInPostOrderBeforeAnyMutation() {
        val other = state.copy(post = post.copy(id = "other", updatedAt = 5))
        val expected = buildJsonObject { put("expected_revisions", buildJsonArray { add(2); add(5) }) }
        nowCheckRevision(expected, listOf(state, other))
        assertTrue(runCatching { nowCheckRevision(expected, listOf(other, state)) }.isFailure)
        assertTrue(runCatching { nowCheckRevision(expected, listOf(state)) }.isFailure)
    }
}
