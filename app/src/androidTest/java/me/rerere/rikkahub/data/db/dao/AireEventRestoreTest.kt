package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.AireEventRule
import me.rerere.rikkahub.data.db.installAireEvents
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AireEventRestoreTest {
    @Test fun restoreKeepsReceiptsAndOnlyReplaysPendingActions() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            installAireEvents(db.openHelper.writableDatabase)
            val actor = "aire"
            val user = INFOSET_USER_ACTOR_ID
            val inbox = db.sharedStateDao()
            inbox.setEventRule(AireEventRule("", "bound", actor))
            val posts = DynamicPostRepository(db.dynamicPostDao())
            val post = posts.publishNow(user, "隐", "动态")
            val pending = posts.addComment(post.id, user, "隐", "待送达")
            val deleted = posts.addComment(post.id, user, "隐", "撤销")
            posts.deleteComment(deleted.id, user)
            val event = "post:" + post.id
            inbox.delivered(actor, listOf(event), "batch", 12)
            inbox.acknowledge(actor, "batch", "receipt", 13)
            posts.archive(post.id, user)
            assertEquals("RETRACTED", inbox.notice(event)?.status)
            posts.restoreArchive(post.id, user)
            assertEquals("ACKNOWLEDGED", inbox.notice(event)?.status)
            assertEquals("receipt", inbox.notice(event)?.receiptId)
            assertEquals("RETRACTED", inbox.notice("interaction:" + deleted.id)?.status)
            val target = "interaction:" + pending.id
            assertEquals(listOf(target), inbox.waitingEvents(actor).map { it.eventId })
            val original = posts.snapshotOwned(listOf(post.id), user)
            posts.deletePost(post.id, user)
            assertEquals("RETRACTED", inbox.notice(target)?.status)
            posts.restoreSnapshots(user, posts.snapshotOwned(listOf(post.id), user), original)
            assertEquals("PENDING", inbox.notice(target)?.status)
            assertEquals("ACKNOWLEDGED", inbox.notice(event)?.status)
            assertEquals("RETRACTED", inbox.notice("interaction:" + deleted.id)?.status)
            assertEquals(1, inbox.waitingEventCount(actor))
            assertEquals(3, inbox.eventTotal(actor, "now", null, null, null))
            val first = posts.reply(post.id, pending.id, actor, "Aire", "第一条")
            val last = posts.reply(post.id, pending.id, actor, "Aire", "第二条")
            posts.deleteComment(last.id, actor)
            assertEquals("reply:" + first.id, inbox.notice(target)?.receiptId)
            assertEquals("ACTED", inbox.notice(target)?.status)
            posts.deleteComment(first.id, actor)
            assertEquals("ACKNOWLEDGED", inbox.notice(target)?.status)
            db.dynamicPostDao().updateInteraction(first)
            assertEquals("ACTED", inbox.notice(target)?.status)
            assertEquals("reply:" + first.id, inbox.notice(target)?.receiptId)
        } finally {
            db.close()
        }
    }
}
