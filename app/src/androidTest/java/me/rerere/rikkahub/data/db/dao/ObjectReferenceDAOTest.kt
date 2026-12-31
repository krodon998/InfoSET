package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses
import me.rerere.rikkahub.data.repository.DynamicPostObjectResolver
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.InfoSetObjectTypes
import me.rerere.rikkahub.data.repository.ObjectAvailability
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.data.repository.ObjectSourceResolverRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ObjectReferenceDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: ObjectReferenceRepository
    private val ref = ObjectRef(InfoSetObjectTypes.NOW_APP, InfoSetObjectTypes.NOW_POST, "post-1")

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        repository = ObjectReferenceRepository(
            dao = database.objectReferenceDao(),
            resolverRegistry = ObjectSourceResolverRegistry(
                listOf(DynamicPostObjectResolver(database.dynamicPostDao()),
                    me.rerere.rikkahub.data.repository.MailboxLetterObjectResolver(database.mailboxLetterDao()))
            ),
        )
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun replacingSlotKeepsOneStableEdgeAndUnlinkDoesNotDeleteSource() = runBlocking {
        insertPost("post-1", "first")
        insertPost("post-2", "second")
        val first = repository.link(
            ownerActorId = INFOSET_USER_ACTOR_ID,
            ownerAppId = "infoset.calendar",
            ownerObjectType = "event",
            ownerObjectId = "event-1",
            slotKey = "attachment:0",
            source = ref,
            requestingActorId = INFOSET_USER_ACTOR_ID,
            now = 10,
        )
        val replacement = repository.link(
            ownerActorId = INFOSET_USER_ACTOR_ID,
            ownerAppId = "infoset.calendar",
            ownerObjectType = "event",
            ownerObjectId = "event-1",
            slotKey = "attachment:0",
            source = ObjectRef(InfoSetObjectTypes.NOW_APP, InfoSetObjectTypes.NOW_POST, "post-2"),
            requestingActorId = INFOSET_USER_ACTOR_ID,
            now = 20,
        )

        val edges = repository.observeAllEdges().first()
        assertEquals(1, edges.size)
        assertEquals(replacement.id, edges.single().id)
        assertNull(database.objectReferenceDao().getEdge(first.id))

        assertTrue(repository.unlink(replacement.id, INFOSET_USER_ACTOR_ID))
        assertFalse(repository.unlink(replacement.id, INFOSET_USER_ACTOR_ID))
        assertEquals("second", database.dynamicPostDao().getPost("post-2")?.body)
    }

    @Test
    fun resolutionAlwaysReadsLatestSourceContent() = runBlocking {
        insertPost("post-1", "before")
        val before = repository.resolve(ref, INFOSET_USER_ACTOR_ID)
        assertEquals(ObjectAvailability.AVAILABLE, before.availability)
        assertEquals("before", before.summary)

        assertEquals(1, database.dynamicPostDao().editPublishedBody("post-1", "assistant:aire", "after", 200))
        val dao = database.dynamicPostDao()
        assertEquals("after", dao.observeChatMoment(ref.objectId).first().body)
        dao.archive(ref.objectId, "assistant:aire", 201, 201)
        assertNull(dao.observeChatMoment(ref.objectId).first().body)
        assertNull(dao.observePublishedDiscussion(ref.objectId).first())
        dao.restoreArchive(ref.objectId, "assistant:aire", 202)
        assertEquals("after", dao.observeChatMoment(ref.objectId).first().body)
        repository.markUnrestored(ref, now = 203)
        assertNull(dao.observeChatMoment(ref.objectId).first().body)
        assertNull(dao.observePublishedDiscussion(ref.objectId).first())
        repository.markAvailable(ref)
        val after = repository.resolve(ref, INFOSET_USER_ACTOR_ID)
        assertEquals("after", after.summary)
        assertEquals(202L, after.updatedAt)
        repository.markDeleted(ref, now = 204)
        val deleted = dao.observeChatMoment(ref.objectId).first()
        assertEquals("DELETED", deleted.state)
        assertNull(deleted.body)
        assertNull(dao.observeChatMoment("missing").first().body)
    }

    @Test
    fun lifecycleMarkersAndActorPolicyProduceSafePlaceholders() = runBlocking {
        val letters = database.mailboxLetterDao()
        val mail = ObjectRef(InfoSetObjectTypes.MAILBOX_APP, InfoSetObjectTypes.MAILBOX_LETTER, "fixture-letter")
        letters.insert(me.rerere.rikkahub.data.db.entity.MailboxLetterEntity(
            mail.objectId, "合成标题", null, null, "合成正文", null, 101L, 100L, null, "ai", null))
        val reference = me.rerere.rikkahub.ui.pages.mailbox.openedMailboxReference(database, repository, mail.objectId)
        assertNull(reference.first())
        assertNull(letters.getOpened(mail.objectId, 102L))
        letters.open(mail.objectId, 102L)
        assertEquals("合成正文", reference.first()?.body)
        assertEquals(ObjectAvailability.RESTRICTED, repository.resolve(mail, "assistant:other").availability)
        repository.markUnrestored(mail)
        assertNull(reference.first())
        repository.markAvailable(mail)
        assertEquals(102L, reference.first()?.openedAt)
        repository.markDeleted(mail)
        assertNull(reference.first())
        insertPost("post-1", "secret", status = DynamicPostStatuses.DRAFT)
        assertNull(database.dynamicPostDao().observeChatMoment(ref.objectId).first().body)
        val restricted = repository.resolve(ref, "assistant:other")
        assertEquals(ObjectAvailability.RESTRICTED, restricted.availability)
        assertNull(restricted.summary)

        repository.markUnrestored(ref, now = 300)
        assertEquals(ObjectAvailability.UNRESTORED, repository.resolve(ref, INFOSET_USER_ACTOR_ID).availability)
        repository.markAvailable(ref)
        assertEquals(ObjectAvailability.AVAILABLE, repository.resolve(ref, INFOSET_USER_ACTOR_ID).availability)
        repository.markDeleted(ref, now = 400)
        val deleted = repository.resolve(ref, INFOSET_USER_ACTOR_ID)
        assertEquals(ObjectAvailability.DELETED, deleted.availability)
        assertNull(deleted.summary)
    }

    @Test
    fun ledgerEvidenceQueryReturnsOnlyOwningLibraryAtomSources() = runBlocking {
        val dao = database.objectReferenceDao()
        suspend fun edge(id: String, library: String, slot: String, ownerType: String = "memory_atom") {
            dao.insertEdge(me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity(
                id = id, ownerActorId = library, ownerAppId = "infoset.memory",
                ownerObjectType = ownerType, ownerObjectId = "atom", slotKey = slot,
                sourceAppId = "infoset.chat", sourceObjectType = "message", sourceObjectId = id,
                createdByActorId = library, createdAt = 1L,
            ))
        }
        edge("first", "mine", "source_first")
        edge("second", "mine", "source_second")
        edge("scope", "mine", "recall_scope")
        edge("wrong-slot", "mine", "source-other")
        edge("other-library", "other", "source_first")
        edge("other-object", "mine", "source_first", "not_atom")
        assertEquals(listOf("first", "second"), dao.libraryAtomSourceEdges("mine").map { it.id })
        dao.deleteEdge("second")
        assertEquals(listOf("first"), dao.libraryAtomSourceEdges("mine").map { it.id })
    }

    private suspend fun insertPost(id: String, body: String, status: String = DynamicPostStatuses.PUBLISHED) {
        database.dynamicPostDao().insertPost(
            DynamicPostEntity(
                id = id,
                authorId = "assistant:aire",
                authorLabel = "Aire",
                body = body,
                status = status,
                publishedAt = if (status == DynamicPostStatuses.PUBLISHED) 100 else null,
                sourceKind = "TEST",
                createdAt = 100,
                updatedAt = 100,
            )
        )
    }
}
