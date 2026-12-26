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
