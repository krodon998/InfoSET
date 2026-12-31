package me.rerere.rikkahub.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HabitatRoomRepositoryTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: HabitatRoomRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        repository = HabitatRoomRepository(database.habitatRoomDao())
    }

    @After fun tearDown() = database.close()

    @Test
    fun collectionRoomKeepsFiveRealKindsStableAcrossStorageAndMetadataChanges() = runBlocking {
        val fixtures = listOf(
            Triple("book", "BOOK", ObjectRef("infoset.reading", "reading_item", "book-1")),
            Triple("letter", "LETTER", ObjectRef("infoset.mailbox", "mailbox_letter", "letter-1")),
            Triple("game", "GAME", ObjectRef("external.game", "souvenir", "jellyfish-bottle")),
            Triple("image", "IMAGE", ObjectRef("infoset.media", "image", "photo-1")),
            Triple("aire", "OBJECT", null),
        )
        fixtures.forEachIndexed { index, f ->
            repository.addObject(
                id = f.first,
                placementId = "placement-" + f.first,
                linkId = "link-" + f.first,
                label = f.first,
                kind = f.second,
                source = f.third,
                description = if (f.first == "aire") "Aire 自己留下的普通收藏" else null,
                slotIndex = index,
                now = 1_000L + index,
            )
        }
        repository.setNote("book", "读到这里时想留下来", now = 2_000)
        repository.setFavorite("letter", true, now = 2_001)
        repository.setCollectionState("game", HabitatContainers.DRAWER, HabitatDisplayStates.STORED, false, now = 2_002)
        repository.setCollectionState("image", HabitatContainers.CABINET, HabitatDisplayStates.STORED, false, now = 2_003)
        repository.setCollectionState("aire", HabitatContainers.WORKBENCH, HabitatDisplayStates.DISPLAYED, true, now = 2_004)

        val rows = repository.observeRoom().first().associateBy { it.objectRow.id }
        assertEquals(fixtures.map { it.first }.toSet(), rows.keys)
        assertEquals("读到这里时想留下来", rows.getValue("book").objectRow.aireNote)
        assertTrue(rows.getValue("letter").objectRow.favorite)
        assertEquals(HabitatContainers.DRAWER, rows.getValue("game").placement?.containerKey)
        assertFalse(rows.getValue("game").placement!!.visible)
        assertEquals(HabitatContainers.CABINET, rows.getValue("image").placement?.containerKey)
        assertEquals(HabitatContainers.WORKBENCH, rows.getValue("aire").placement?.containerKey)

        val gameLink = rows.getValue("game").links.single()
        repository.unlinkObject("game", gameLink.id)
        val afterUnlink = repository.observeRoom().first().associateBy { it.objectRow.id }
        assertTrue("game" in afterUnlink)
        assertTrue(afterUnlink.getValue("game").links.isEmpty())
        assertEquals("game", afterUnlink.getValue("game").objectRow.id)
    }

    @Test
    fun samePositionCanExistInDifferentContainersAndReturnToDisplay() = runBlocking {
        repository.addObject("one", "OBJECT", slotIndex = 0, id = "one", placementId = "p-one", now = 10)
        repository.addObject("two", "OBJECT", containerKey = HabitatContainers.DRAWER, slotIndex = 0, id = "two", placementId = "p-two", now = 20)
        repository.setCollectionState("one", HabitatContainers.CABINET, HabitatDisplayStates.STORED, false, now = 30)
        repository.setCollectionState("two", HabitatContainers.DISPLAY_RACK, HabitatDisplayStates.DISPLAYED, true, now = 40)

        val rows = repository.observeRoom().first().associateBy { it.objectRow.id }
        assertEquals(0, rows.getValue("one").placement?.slotIndex)
        assertEquals(HabitatContainers.CABINET, rows.getValue("one").placement?.containerKey)
        assertEquals(0, rows.getValue("two").placement?.slotIndex)
        assertEquals(HabitatContainers.DISPLAY_RACK, rows.getValue("two").placement?.containerKey)
        assertNull(rows.getValue("two").objectRow.aireNote)
    }
}
