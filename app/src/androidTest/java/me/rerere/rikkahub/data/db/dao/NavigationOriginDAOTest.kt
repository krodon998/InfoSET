package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.NavigationOriginStatuses
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.repository.NavigationOriginRepository
import me.rerere.rikkahub.data.repository.NavigationSourceState
import me.rerere.rikkahub.data.repository.NavigationTarget
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationOriginDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: NavigationOriginRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        repository = NavigationOriginRepository(database.navigationOriginDao(), JsonInstant)
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun nestedPathKeepsRealOrderAndEverySourceState() = runBlocking {
        val actor = "user:self"
        val settings = NavigationTarget("infoset.settings", "object_references")
        val letter = NavigationTarget("infoset.mailbox", "mailbox_letter", "letter", "letter-1")
        val photo = NavigationTarget("infoset.photos", "photo", "photo", "photo-1")
        val root = repository.create(
            actorId = actor,
            source = settings,
            sourceState = NavigationSourceState("references", "AVAILABLE", 14, 22, "edge-1"),
            destination = letter,
            requestingActorId = actor,
            now = 10,
        )
        val child = repository.create(
            actorId = actor,
            source = letter,
            sourceState = NavigationSourceState("body", null, 3, 9, "paragraph-8"),
            destination = photo,
            parentOriginId = root.entity.id,
            requestingActorId = actor,
            now = 20,
        )
        database.objectReferenceDao().insertEdge(
            ObjectReferenceEdgeEntity(
                id = "edge-attachment",
                ownerActorId = actor,
                ownerAppId = letter.appId,
                ownerObjectType = letter.objectType!!,
                ownerObjectId = letter.objectId!!,
                slotKey = "attachment-1",
                sourceAppId = photo.appId,
                sourceObjectType = photo.objectType!!,
                sourceObjectId = photo.objectId!!,
                createdByActorId = actor,
                createdAt = 15,
            )
        )

        val path = repository.pathTo(child.entity.id, actor)
        val outgoing = database.objectReferenceDao().observeOwnerEdges(
            letter.appId,
            letter.objectType!!,
            letter.objectId!!,
        ).first()
        assertEquals(listOf(root.entity.id, child.entity.id), path.map { it.entity.id })
        assertEquals("edge-1", path.first().sourceState.anchor)
        assertEquals("paragraph-8", path.last().sourceState.anchor)
        assertEquals("photo-1", outgoing.single().sourceObjectId)
    }

    @Test
    fun actorCannotReadOrCompleteAnotherActorsPath() = runBlocking {
        val origin = repository.create(
            actorId = "assistant:aire",
            source = NavigationTarget("infoset.chat", "message", objectId = "message-1"),
            sourceState = NavigationSourceState(anchor = "part-1"),
            destination = NavigationTarget("infoset.mailbox", "mailbox_letter", "letter", "letter-1"),
            requestingActorId = "assistant:aire",
        )

        assertTrue(
            runCatching { repository.get(origin.entity.id, "assistant:other") }
                .exceptionOrNull() is IllegalStateException
        )
        assertTrue(
            runCatching { repository.complete(origin.entity.id, "assistant:other") }
                .exceptionOrNull() is IllegalStateException
        )
    }

    @Test
    fun sourceStateAndCompletionAreDurable() = runBlocking {
        val actor = "user:self"
        val origin = repository.create(
            actorId = actor,
            source = NavigationTarget("infoset.settings", "object_references"),
            sourceState = NavigationSourceState(filter = "ALL"),
            destination = NavigationTarget("infoset.now", "object_detail", "post", "post-1"),
            requestingActorId = actor,
            now = 1,
        )
        repository.updateSourceState(
            origin.entity.id,
            NavigationSourceState(filter = "AVAILABLE", scrollIndex = 7, scrollOffset = 18, anchor = "edge-7"),
            actor,
            now = 2,
        )
        repository.complete(origin.entity.id, actor, now = 3)

        val restored = repository.get(origin.entity.id, actor)!!
        assertEquals("AVAILABLE", restored.sourceState.filter)
        assertEquals(7, restored.sourceState.scrollIndex)
        assertEquals("edge-7", restored.sourceState.anchor)
        assertEquals(NavigationOriginStatuses.COMPLETED, restored.entity.status)
        assertEquals(3, restored.entity.updatedAt)
    }
}
