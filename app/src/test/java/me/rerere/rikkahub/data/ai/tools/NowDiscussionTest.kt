package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import org.junit.Assert.*
import org.junit.Test

class NowDiscussionTest {
    @Test fun onlyNativeNewTextPostsCanReusePublishApproval() {
        val post = buildJsonObject { put("action", "publish"); put("body", "fixture") }
        val target = grantTarget(NowToolNames.POST, post)
        assertNotNull(target)
        assertEquals(target, grantTarget("infoset_tool_directory", buildJsonObject {
            put("action", "execute"); put("tool_name", NowToolNames.POST); put("arguments", post)
        }))
        assertNull(grantTarget("other", post))
        assertNull(grantTarget(NowToolNames.POST, JsonObject(post + ("actor_id" to JsonPrimitive("other")))))
        assertNull(grantTarget(NowToolNames.POST, JsonObject(post + ("action" to JsonPrimitive("publish_pending")))))
        assertNull(grantTarget(NowToolNames.POST, JsonObject(post + ("action" to JsonPrimitive("delete")))))
    }

    @Test fun nestingUsesStableIdsEvenWhenAnAncestorWasDeleted() {
        val root = DynamicPostInteractionEntity(
            id = "a", postId = "p", actorId = "user", actorLabel = "same", type = "COMMENT",
            value = "removed", source = "test", deletedAt = 2L, createdAt = 1L, updatedAt = 2L,
        )
        val reply = root.copy(id = "b", parentInteractionId = "a", actorId = "owner", type = "REPLY", deletedAt = null)
        val leaf = reply.copy(id = "c", parentInteractionId = "b")
        val rows = listOf(root, reply, leaf).associateBy { it.id }
        val item = interactionDetails(leaf, "owner", rows)
        assertEquals(2, item.getValue("depth").jsonPrimitive.int)
        assertEquals("a", item.getValue("root_id").jsonPrimitive.content)
        assertTrue(item.getValue("is_author").jsonPrimitive.boolean)
        val deleted = interactionDetails(root, "owner", rows)
        assertFalse("value" in deleted)
        assertFalse(deleted.getValue("is_author").jsonPrimitive.boolean)
    }
}
