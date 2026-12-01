package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.HabitatRoomRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HabitatRoomDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var dao: HabitatRoomDAO
    private lateinit var repository: HabitatRoomRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = database.habitatRoomDao()
        repository = HabitatRoomRepository(dao)
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun placementIsStableCollisionSafeAndCascadesOnRemoval() = runBlocking {
        val first = repository.addObject(
            id = "room-a",
            label = "一封旧信",
            kind = "LETTER",
            slotIndex = 1,
            now = 100,
        )

        assertTrue(
            runCatching {
                repository.addObject(
                    id = "room-b",
                    label = "另一个物件",
                    kind = "OBJECT",
                    slotIndex = 1,
                    now = 110,
                )
            }.isFailure
        )

        repository.moveObject(first.id, slotIndex = 2, now = 120)
        assertEquals(2, dao.getPlacement(first.id)?.slotIndex)
        assertEquals(first.id, dao.getObject(first.id)?.id)

        repository.setVisible(first.id, false, now = 130)
        assertFalse(dao.getPlacement(first.id)!!.visible)
        val projected = dao.observeObjects("daddy").first().single()
        assertEquals(first.id, projected.objectRow.id)
        assertFalse(projected.placement!!.visible)

        repository.removeObject(first.id)
        assertNull(dao.getObject(first.id))
        assertNull(dao.getPlacement(first.id))
    }
}
