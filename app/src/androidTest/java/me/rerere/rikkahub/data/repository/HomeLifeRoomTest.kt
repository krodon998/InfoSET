package me.rerere.rikkahub.data.repository

import androidx.room.Room
import me.rerere.rikkahub.data.vault.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.AppDatabase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*
import java.time.*

@RunWith(AndroidJUnit4::class)
class HomeLifeRoomTest {
    @Test fun agendaToolBrowsesOwnedMonthsAndExactDetails() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val owner = "calendar-fixture"
            val home = DaddyHomeRepository(db.daddyHomeDao())
            home.grant(DaddyCapability.TOOL_EXECUTE)
            home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
            val scheduler = RecoverySchedulerRepository(db, db.recoveryScheduleDao(), db.dynamicPostDao())
            val tool = me.rerere.rikkahub.data.ai.tools.agendaTool(owner, db, scheduler, home)
            val time = LocalDateTime.of(2030, 1, 1, 8, 0)
            val ids = (1..21).map { index ->
                db.saveEvent(owner, null, "event $index", "details $index", time.plusDays(index.toLong()), ZoneOffset.UTC, false, 0, null)
            }
            db.saveEvent("other", null, "foreign", "secret", time, ZoneOffset.UTC, false, 0, null)
            suspend fun call(input: String): JsonObject {
                val part = tool.execute(Json.parseToJsonElement(input)).single() as me.rerere.ai.ui.UIMessagePart.Text
                return Json.parseToJsonElement(part.text).jsonObject
            }
            val directory = call("""{"action":"list"}""")
            assertEquals(21, directory.getValue("event_total").jsonPrimitive.int)
            assertEquals("2030-01", directory.getValue("folders").jsonArray.single().jsonObject.getValue("month").jsonPrimitive.content)
            val first = call("""{"action":"list","month":"2030-01","limit":100}""")
            assertEquals(20, first.getValue("events").jsonArray.size)
            assertEquals(20, first.getValue("next_offset").jsonPrimitive.int)
            assertTrue(first.getValue("events").jsonArray.all { "details" !in it.jsonObject })
            val last = call("""{"action":"list","month":"2030-01","offset":20}""")
            assertEquals(1, last.getValue("events").jsonArray.size)
            assertEquals("details 1", call("""{"action":"list","id":"${ids.first()}"}""")
                .getValue("events").jsonArray.single().jsonObject.getValue("details").jsonPrimitive.content)
        } finally { db.close() }
    }

    @Test fun directAgendaAndTaskDeletionCancelsRemindersAndDoesNotRestoreLegacy() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val owner = "deletion-fixture"
            val home = DaddyHomeRepository(db.daddyHomeDao())
            home.grant(DaddyCapability.TOOL_EXECUTE)
            home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
            val scheduler = RecoverySchedulerRepository(db, db.recoveryScheduleDao(), db.dynamicPostDao())
            val tasks = TaskRepository(db.taskDao())
            val date = LocalDateTime.now(ZoneOffset.UTC).plusDays(2)
            val event = db.saveEvent(owner, null, "event active", "event body", date, ZoneOffset.UTC, false, 0, 10)
            val legacyEvent = db.saveEvent(owner, null, "event old", "", date, ZoneOffset.UTC, false, 0, 10)
            assertEquals(1, db.lifeDao().trashEvent(legacyEvent, owner, 123L))
            val oldEvent = db.lifeDao().removedEvents(listOf(owner)).first().single()
            tasks.create(owner, "active", "active task", due = date, zone = ZoneOffset.UTC, details = "task body", remindMinutes = 10)
            tasks.create(owner, "legacy", "old task", due = date, zone = ZoneOffset.UTC, remindMinutes = 10)
            tasks.retire(owner, "legacy", false)
            val oldTask = tasks.readOwned(owner, "legacy")
            scheduler.reconcile(RecoveryReconcileReason.APP_START)
            assertEquals(2, db.recoveryScheduleDao().getActiveReminders().size)
            val agenda = me.rerere.rikkahub.data.ai.tools.agendaTool(owner, db, scheduler, home)
            val task = me.rerere.rikkahub.data.ai.tools.taskManageTool(owner, tasks, home, scheduler = scheduler)
            suspend fun eventCall(action: String, eventId: String = event): String =
                kotlinx.coroutines.withContext(me.rerere.ai.core.ExecutionApproval(true)) {
                    val part = agenda.execute(buildJsonObject { put("action", action); put("id", eventId) }).single()
                    (part as me.rerere.ai.ui.UIMessagePart.Text).text
                }
            suspend fun taskCall(action: String, taskId: String = "active", view: String? = null): JsonObject =
                kotlinx.coroutines.withContext(me.rerere.ai.core.ExecutionApproval(true)) {
                    val part = task.execute(buildJsonObject {
                        put("action", action); put("taskId", taskId); view?.let { put("list", it) }
                    }).single()
                    Json.parseToJsonElement((part as me.rerere.ai.ui.UIMessagePart.Text).text).jsonObject
                }
            assertEquals("已删除", eventCall("delete"))
            assertNull(db.lifeDao().event(event))
            assertEquals(1, db.recoveryScheduleDao().getActiveReminders().size)
            assertEquals("deleted", taskCall("delete")["status"]?.jsonPrimitive?.content)
            assertTrue(db.recoveryScheduleDao().getActiveReminders().isEmpty())
            assertTrue(tasks.observeOwned(owner).first().isEmpty())
            assertNotNull(tasks.readOwned(owner, "active")?.deletedAt)
            assertTrue(taskCall("list").getValue("tasks").jsonArray.isEmpty())
            assertTrue(runCatching { taskCall("read") }.isFailure)
            assertTrue(runCatching { taskCall("restore", "legacy") }.isFailure)
            assertTrue(runCatching { taskCall("list", view = "ARCHIVED") }.isFailure)
            assertTrue(runCatching { taskCall("delete", "legacy") }.isFailure)
            assertTrue(runCatching { eventCall("restore", legacyEvent) }.isFailure)
            assertTrue(runCatching { eventCall("list_removed", legacyEvent) }.isFailure)
            assertTrue(runCatching { eventCall("delete", legacyEvent) }.isFailure)
            assertEquals(oldTask, tasks.readOwned(owner, "legacy"))
            assertEquals(listOf(oldEvent), db.lifeDao().removedEvents(listOf(owner)).first())
            scheduler.reconcile(RecoveryReconcileReason.RESTORE)
            assertTrue(db.recoveryScheduleDao().getActiveReminders().isEmpty())
        } finally { db.close() }
        Unit
    }

    @Test fun fixedTaskReviewNeedsExplicitApprovalAndExactScheduleAndTarget() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val owner = "task-review-fixture"
            val home = DaddyHomeRepository(db.daddyHomeDao())
            home.grant(DaddyCapability.TOOL_EXECUTE)
            val tasks = TaskRepository(db.taskDao())
            tasks.create(owner, "schedule", "Tomorrow check reading", due = LocalDateTime.of(2030, 1, 1, 8, 0), zone = ZoneOffset.UTC)
            tasks.create(owner, "reading", "Finish book", createdAt = 17)
            tasks.create("foreign", "outside", "Not authorized", createdAt = 18)
            var registered = 0
            val tool = me.rerere.rikkahub.data.ai.tools.taskManageTool(owner, tasks, home,
                scheduleFixedReview = { task, target ->
                    registered++
                    ScheduledLocalAction(owner, task.id, task.fixedReviewScheduleStamp(), "window", "",
                        "rev", requireNotNull(task.dueAt), task.repeatDays ?: 0, "UTC", reviewTarget = target)
                })
            suspend fun call(input: JsonObject, approve: Boolean = false): JsonObject =
                kotlinx.coroutines.withContext(me.rerere.ai.core.ExecutionApproval(approve)) {
                    val part = tool.execute(input).single() as me.rerere.ai.ui.UIMessagePart.Text
                    Json.parseToJsonElement(part.text).jsonObject
                }
            val schedule = call(buildJsonObject { put("action", "read"); put("taskId", "schedule") })
            val input = buildJsonObject {
                put("action", "schedule_fixed_task_review"); put("taskId", "schedule")
                put("scheduleStamp", schedule.getValue("scheduleStamp"))
                put("dueAt", schedule.getValue("dueAt")); put("repeatDays", schedule.getValue("repeatDays"))
                put("reviewTaskId", "reading"); put("reviewCreatedAt", 17); put("reviewTitle", "Finish book")
            }
            assertTrue(tool.needsApproval(input))
            assertTrue(runCatching { call(input) }.isFailure)
            val wrongOwner = JsonObject(input + ("reviewTaskId" to JsonPrimitive("outside")))
            assertTrue(runCatching { call(wrongOwner, true) }.isFailure)
            val stale = JsonObject(input + ("scheduleStamp" to JsonPrimitive("old")))
            assertTrue(runCatching { call(stale, true) }.isFailure)
            assertEquals(0, registered)
            val before = tasks.snapshotAll(owner)
            assertEquals("FIXED_OWN_TASK_REVIEW", call(input, true)["action_type"]?.jsonPrimitive?.content)
            assertEquals(1, registered)
            assertEquals(before, tasks.snapshotAll(owner))
        } finally { db.close() }
        Unit
    }

    @Test fun fixedMcpToolRejectsUnapprovedChangedOrExpiredPlans() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val owner = "scheduled-mcp-fixture"
            val home = DaddyHomeRepository(db.daddyHomeDao())
            home.grant(DaddyCapability.TOOL_EXECUTE)
            val tasks = TaskRepository(db.taskDao())
            val now = System.currentTimeMillis()
            val due = LocalDateTime.ofInstant(Instant.ofEpochMilli(now + 3600000), ZoneOffset.UTC)
            tasks.create(owner, "schedule", "Weather query", due = due, zone = ZoneOffset.UTC)
            val schema = me.rerere.ai.core.InputSchema.Obj(buildJsonObject {
                put("city", buildJsonObject { put("type", "string") })
            }, listOf("city"))
            val target = me.rerere.rikkahub.data.ai.mcp.McpTool(name = "get_weather", inputSchema = schema,
                serverDeclaredReadOnly = true, fixedReadOptIn = "test-nonce")
            val cfg = me.rerere.rikkahub.data.ai.mcp.McpServerConfig.StreamableHTTPServer(
                url = "https://weather.example.invalid/mcp",
                commonOptions = me.rerere.rikkahub.data.ai.mcp.McpCommonOptions(name = "weather", tools = listOf(target)))
            var selected = listOf< Pair<me.rerere.rikkahub.data.ai.mcp.McpServerConfig, me.rerere.rikkahub.data.ai.mcp.McpTool> >(cfg to target)
            var registered = 0
            val tool = me.rerere.rikkahub.data.ai.tools.taskManageTool(owner, tasks, home,
                fixedMcpCandidates = { selected },
                scheduleFixedMcp = { task, grant ->
                    registered++
                    ScheduledLocalAction(owner, task.id, task.fixedReviewScheduleStamp(), "window", "", "rev",
                        requireNotNull(task.dueAt), task.repeatDays ?: 0, "UTC", mcpRead = grant)
                })
            suspend fun call(input: JsonObject, approved: Boolean = false): JsonObject =
                kotlinx.coroutines.withContext(me.rerere.ai.core.ExecutionApproval(approved)) {
                    val part = tool.execute(input).single() as me.rerere.ai.ui.UIMessagePart.Text
                    Json.parseToJsonElement(part.text).jsonObject
                }
            val descriptor = call(buildJsonObject {
                put("action", "describe_fixed_mcp_read")
                put("mcpServerId", cfg.id.toString()); put("mcpToolName", target.name)
            })
            val schedule = call(buildJsonObject { put("action", "read"); put("taskId", "schedule") })
            val request = buildJsonObject {
                put("action", "schedule_fixed_mcp_read"); put("taskId", "schedule")
                put("scheduleStamp", schedule.getValue("scheduleStamp")); put("dueAt", schedule.getValue("dueAt"))
                put("repeatDays", schedule.getValue("repeatDays")); put("mcpServerId", cfg.id.toString())
                put("mcpToolName", target.name); put("mcpBinding", descriptor.getValue("mcpBinding"))
                put("mcpArguments", buildJsonObject { put("city", "Chengdu") })
                put("purpose", "Weather query"); put("grantUntil", Instant.ofEpochMilli(now + 7200000).toString())
            }
            assertTrue(tool.needsApproval(request))
            assertTrue(runCatching { call(request) }.isFailure)
            val stale = JsonObject(request + ("mcpBinding" to JsonPrimitive("wrong")))
            assertTrue(runCatching { call(stale, true) }.isFailure)
            val expired = JsonObject(request + ("grantUntil" to JsonPrimitive(Instant.ofEpochMilli(now).toString())))
            assertTrue(runCatching { call(expired, true) }.isFailure)
            selected = emptyList()
            assertTrue(runCatching { call(request, true) }.isFailure)
            assertEquals(0, registered)
            selected = listOf(cfg to target)
            val before = tasks.snapshotAll(owner)
            assertEquals("FIXED_MCP_READ", call(request, true)["action_type"]?.jsonPrimitive?.content)
            assertEquals(1, registered)
            assertEquals(before, tasks.snapshotAll(owner))
        } finally { db.close() }
        Unit
    }

    @Test fun segmentOwnershipAndReminders() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val dao=db.lifeDao()
            val app = ApplicationProvider.getApplicationContext<android.content.Context>()
            val actor = kotlin.uuid.Uuid.random()
            val book = DiaryStore(app, actor, dao)
            val old = java.util.UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            dao.append(me.rerere.rikkahub.data.db.entity.DiarySegment(old, INFOSET_USER_ACTOR_ID, diaryDay(now), now, now, "first"))
            val page = book.pages(DiaryOwner.AIRE).single()
            assertEquals(old, page.id.toString())
            assertTrue(runCatching {
                book.write(DiaryOwner.AIRE, DiaryVisibility.SHARED, "forbidden", emptyList(), emptyList(), page.id, page.version)
            }.isFailure)
            book.write(DiaryOwner.YIN, DiaryVisibility.SHARED, "updated", emptyList(), emptyList(), page.id, page.version)
            assertEquals("updated", dao.segment(old)?.body)
            val locked = book.write(DiaryOwner.AIRE, DiaryVisibility.PRIVATE, "secret", emptyList(), emptyList())
            assertNull(dao.segment(locked.toString()))
            book.change(locked, 1, DiaryOwner.YIN, DiaryAction.REQUEST)
            assertTrue(DiaryStore.hasNotice(app, actor))
            book.change(locked, 2, DiaryOwner.AIRE, DiaryAction.ALLOW_ALWAYS)
            assertFalse(DiaryStore.hasNotice(app, actor))
            assertEquals("secret", DiaryStore(app, actor, dao).page(locked, DiaryOwner.YIN).content?.body)
            assertTrue(DiaryStore(app, kotlin.uuid.Uuid.random(), dao).pages(DiaryOwner.YIN).isEmpty())
            val time=LocalDate.now().plusDays(2).atTime(8,0)
            val zone=ZoneId.of("Asia/Shanghai")
            val tasks=TaskRepository(db.taskDao())
            tasks.create("one","a","test",due=time,zone=zone,repeatDays=7,remindMinutes=15)
            val event=db.saveEvent("one",null,"event","notes",time,zone,false,1,0)
            db.rebuildLifeReminders(System.currentTimeMillis())
            db.rebuildLifeReminders(System.currentTimeMillis())
            assertEquals(2,db.recoveryScheduleDao().getActiveReminders().size)
            tasks.complete("one","a")
            assertEquals(time.plusDays(7).atZone(zone).toInstant().toEpochMilli(),
                requireNotNull(tasks.readOwned("one","a")?.dueAt))
            assertEquals(0,dao.remove(event,"two"))
            assertEquals(1,dao.remove(event,"one"))
            tasks.retire("one","a",true)
            db.rebuildLifeReminders(System.currentTimeMillis())
            assertTrue(db.recoveryScheduleDao().getActiveReminders().isEmpty())
            val notice = localNotice(time.minusHours(1), zone, 0, true)
            tasks.create("one", "later", "undated", zone = zone)
            val single = db.saveEvent("one", null, "single", "", time, zone, false, 0, 15)
            assertTrue(runCatching { db.updateAgenda(false, "two", single, color = 2) }.isFailure)
            assertTrue(runCatching { db.updateAgenda(true, "two", "later", color = 2) }.isFailure)
            db.updateAgenda(true, "one", "later", color = 4)
            db.updateAgenda(true, "one", "later", changeNotice = true, notice = notice)
            db.updateAgenda(false, "one", single, changeNotice = true, notice = notice.copy(alarm = false))
            assertEquals(4, tasks.readOwned("one", "later")?.swatch)
            assertNull(tasks.readOwned("one", "later")?.dueAt)
            assertNull(dao.event(single)?.remindMinutes)
            assertEquals(time, dao.event(single)?.localStart()?.toLocalDateTime())
            repeat(2) { db.rebuildLifeReminders(now) }
            val active = db.recoveryScheduleDao().getActiveReminders()
            assertEquals(2, active.size)
            assertEquals(1, active.count { it.id.startsWith("life:bell:") })
            db.updateAgenda(true, "one", "later", changeNotice = true)
            db.updateAgenda(false, "one", single, occurrence = time.toLocalDate(), done = true)
            db.rebuildLifeReminders(now)
            assertTrue(db.recoveryScheduleDao().getActiveReminders().isEmpty())
            db.updateAgenda(false, "one", single, occurrence = time.toLocalDate(), done = false)
            db.rebuildLifeReminders(now)
            assertEquals(1, db.recoveryScheduleDao().getActiveReminders().size)
        } finally { db.close() }
    }
}
