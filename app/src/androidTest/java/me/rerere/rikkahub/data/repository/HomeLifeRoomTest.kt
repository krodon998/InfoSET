package me.rerere.rikkahub.data.repository

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*
import java.time.*

@RunWith(AndroidJUnit4::class)
class HomeLifeRoomTest {
    @Test fun segmentOwnershipAndReminders() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val dao=db.lifeDao()
            val id=dao.writeToday("one","first")
            assertTrue(runCatching {dao.writeToday("two","forbidden",id)}.isFailure)
            dao.writeToday("one","updated",id)
            assertEquals("updated",dao.journal(listOf("one")).first().single().body)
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
        } finally { db.close() }
    }
}
