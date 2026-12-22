package me.rerere.rikkahub.data.repository

import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.dao.SharedStateDAO
import me.rerere.rikkahub.data.db.entity.AireInboxEventEntity
import me.rerere.rikkahub.data.db.entity.ReadingAnnotationEntity
import me.rerere.rikkahub.data.db.entity.ReadingCommentEntity
import org.junit.Assert.*
import org.junit.Test

class EventObjectReadTest {
    private val text = "正文".repeat(200)
    private val event = AireInboxEventEntity("reading-comment:c", "reading", "reading.comment.created",
        INFOSET_USER_ACTOR_ID, "aire", "infoset.reading/item/book", 42, interactionRef = "annotation/n", revision = 3)
    private val annotation = ReadingAnnotationEntity("n", INFOSET_USER_ACTOR_ID, "book", 3, "chapter",
        10, 410, text, "批注" + text, 40, 41)
    private val comments = listOf(
        ReadingCommentEntity("c", "n", INFOSET_USER_ACTOR_ID, "评论" + text, 42),
        ReadingCommentEntity("r", "n", "aire", "回复" + text, 44),
        ReadingCommentEntity("other", "elsewhere", "aire", "unrelated", 45),
    )
    private val dao = Proxy.newProxyInstance(SharedStateDAO::class.java.classLoader, arrayOf(SharedStateDAO::class.java)) {
            _, method, args ->
        when (method.name) {
            "eventAnnotation" -> annotation.takeIf { args[0] == it.annotationId && args[1] == it.readingItemId }
            "eventThreadComment" -> comments.singleOrNull {
                args[0] == it.annotationId && args[1] == it.commentId && args[2] == it.actorId
            }
            else -> error("Unexpected query " + method.name)
        }
    } as SharedStateDAO

    @Test fun longNotesAndRepliesAreExplicitAndThreadScoped() = runBlocking {
        val item = HomeNotice(event, text.take(120))
        assertFalse(text in item.payload().toString())
        val detail = dao.readEventObject(item, "r").getValue("detail").jsonObject
        assertEquals(JsonPrimitive(text), detail["quote"])
        assertEquals(JsonPrimitive("批注" + text), detail["note"])
        assertEquals(JsonPrimitive("评论" + text), detail["body"])
        assertEquals(JsonPrimitive(true), detail["reply_verified"])
        assertEquals(JsonPrimitive("回复" + text), detail.getValue("reply").jsonObject["body"])
        for (wrong in listOf("c", "other", "missing")) {
            val denied = dao.readEventObject(item, wrong).getValue("detail").jsonObject
            assertEquals(JsonPrimitive(false), denied["reply_verified"])
            assertFalse("reply" in denied)
        }
    }

    @Test fun retractionStaleEditionAndMissingObjectsNeverLeakText() = runBlocking {
        val mark = event.copy(type = "reading.note.created", eventId = "note:n")
        assertTrue(text in dao.readEventObject(HomeNotice(mark)).toString())
        for (invalid in listOf(mark.copy(revision = 2), mark.copy(status = "RETRACTED"),
            mark.copy(objectRef = "infoset.reading/item/other"))) {
            val denied = dao.readEventObject(HomeNotice(invalid))
            assertTrue("unavailable_reason" in denied)
            assertFalse(text in denied.toString())
        }
    }

    @Test fun calendarTitlesAreNeverFetchedByAutomaticProjection() = runBlocking {
        val agenda = event.copy(sourceApp = "calendar", type = "calendar.event.created", objectRef = "infoset.calendar/event/a")
        assertNull(dao.liveNotice(agenda, false).preview)
    }
}
