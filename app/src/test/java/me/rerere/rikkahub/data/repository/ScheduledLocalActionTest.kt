package me.rerere.rikkahub.data.repository

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import me.rerere.rikkahub.data.db.entity.TaskEntity
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.ExecutionApproval
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.ai.tools.HomeToolAccess
import org.junit.Assert.*
import org.junit.Test

class ScheduledLocalActionTest {
    private val due = 1_798_200_000_000L
    private val task = TaskEntity(id = "task", ownerId = "owner", title = "晚安",
        createdAt = 20, dueAt = due, creationZone = "Asia/Shanghai", repeatDays = 1)
    private val plan = ScheduledLocalAction("owner", "task", task.fixedActionStamp(), "window",
        "晚安", "rev", due, 1, "Asia/Shanghai")

    @Test fun identityAndAuthorizationAreBoundToOwnerTaskVersionAndOccurrence() {
        assertTrue(task.matchesFixedAction(plan))
        assertFalse(task.copy(ownerId = "other").matchesFixedAction(plan))
        assertFalse(task.copy(title = "changed").matchesFixedAction(plan))
        assertFalse(task.copy(dueAt = due + 1).matchesFixedAction(plan))
        assertFalse(task.copy(completedAt = due).matchesFixedAction(plan))
        assertFalse(task.copy(archivedAt = due).matchesFixedAction(plan))
        assertFalse(task.copy(deletedAt = due).matchesFixedAction(plan))
        assertEquals(plan.messageId(), plan.messageId(due))
        assertNotEquals(plan.messageId(), plan.messageId(due + 86_400_000))
        assertNotEquals(plan.messageId(), plan.copy(revision = "new").messageId())
        assertNotEquals(plan.messageId(), plan.copy(owner = "other").messageId())
    }

    @Test fun recurrencePreservesLocalTimeAcrossDstAndSkipsPastOccurrences() {
        val zone = ZoneId.of("America/New_York")
        val anchor = LocalDateTime.of(2026, 3, 7, 9, 0).atZone(zone).toInstant().toEpochMilli()
        val next = requireNotNull(nextFixedOccurrence(anchor, 1, zone.id, anchor))
        assertEquals(9, Instant.ofEpochMilli(next).atZone(zone).hour)
        assertEquals(23 * 60 * 60 * 1000L, next - anchor)
        val later = requireNotNull(nextFixedOccurrence(anchor, 1, zone.id, next + 1))
        assertEquals(9, Instant.ofEpochMilli(later).atZone(zone).hour)
        assertTrue(later > next)
        assertNull(nextFixedOccurrence(anchor, 0, zone.id, anchor))
    }
    @Test fun fixedReviewUsesRealOwnedRowsAndNeverChangesEitherTask() = runBlocking {
        val db = TaskLifecycleTest.Rows()
        val tasks = TaskRepository(db)
        val target = TaskEntity("target", "owner", "Read a book", createdAt = 15, details = "Not returned")
        db.createTask(task)
        db.createTask(target)
        val review = plan.copy(body = "", taskStamp = task.fixedReviewScheduleStamp(),
            reviewTarget = FixedReviewTarget(target.id, target.createdAt))
        assertTrue(task.matchesFixedAction(review))
        assertFalse(task.copy(remindMinutes = 20).matchesFixedAction(review))
        assertFalse(task.copy(title = "New action").matchesFixedAction(review))
        val before = tasks.snapshotAll("owner")
        val first = requireNotNull(readScheduledTaskReview(review, tasks) { due + 1 })
        assertEquals(FixedReviewStatus.ACTIVE, first.status)
        assertEquals(review.messageId().toString(), first.id)
        assertEquals(first.id, readScheduledTaskReview(review, tasks) { due + 2 }?.id)
        assertNotEquals(plan.messageId(), review.messageId())
        assertEquals(before, tasks.snapshotAll("owner"))
        assertTrue(db.history.isEmpty())
        tasks.complete("owner", target.id)
        val later = review.copy(nextAt = due + 86400000)
        val next = requireNotNull(readScheduledTaskReview(later, tasks) { later.nextAt + 1 })
        assertEquals(FixedReviewStatus.COMPLETED, next.status)
        assertNotEquals(first.id, next.id)
        assertNull(tasks.readOwned("owner", task.id)?.completedAt)
        tasks.retire("owner", target.id, false)
        assertEquals(FixedReviewStatus.ARCHIVED, readScheduledTaskReview(later, tasks)?.status)
        db.tasks[target.id] = target.copy(ownerId = "another-owner")
        assertNull(readScheduledTaskReview(later, tasks))
        db.tasks[target.id] = target.copy(createdAt = 17)
        assertNull(readScheduledTaskReview(later, tasks))
        db.tasks[target.id] = target.copy(deletedAt = due)
        assertNull(readScheduledTaskReview(later, tasks))
        assertFalse(Json.encodeToString(FixedReviewReceipt.serializer(), first).contains("Not returned"))
        val completed = review.copy(status = "DELIVERED", lastReview = first)
        assertEquals(completed, Json.decodeFromString(ScheduledLocalAction.serializer(),
            Json.encodeToString(ScheduledLocalAction.serializer(), completed)))
        assertTrue(fixedTaskReviewStatus(completed).contains("未完成"))
        assertFalse(fixedTaskReviewStatus(completed).contains("已发送"))
        val legacy = Json.decodeFromString(ScheduledLocalAction.serializer(),
            Json.encodeToString(ScheduledLocalAction.serializer(), plan))
        assertNull(legacy.reviewTarget)
        assertNull(legacy.lastReview)
        assertEquals(plan.messageId(), legacy.messageId())
        Unit
    }

    @Test fun connectedPartnerCannotSkipExplicitReviewApproval() = runBlocking {
        var connected = true
        var called = 0
        val action = buildJsonObject { put("action", "schedule_fixed_task_review") }
        val tool = Tool(name = "infoset_tasks", description = "fixture",
            needsApproval = { true }, execute = {
                assertTrue(kotlinx.coroutines.currentCoroutineContext()[ExecutionApproval]?.approved == true)
                assertNull(kotlinx.coroutines.currentCoroutineContext()[ConnectedToolCall])
                called++; emptyList()
            })
        val bound = HomeToolAccess.bind(tool, tool) { connected }
        assertTrue(bound.needsApproval(action))
        assertTrue(runCatching { bound.execute(action) }.isFailure)
        assertEquals(0, called)
        withContext(ExecutionApproval(true)) { bound.execute(action) }
        assertEquals(1, called)
        connected = false
        assertTrue(runCatching { withContext(ExecutionApproval(true)) { bound.execute(action) } }.isFailure)
        assertEquals(1, called)
        Unit
    }
}
