package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolIds
import me.rerere.rikkahub.data.db.entity.SourceIdentityKinds
import me.rerere.rikkahub.data.db.entity.SourceObjectStates
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LifeRandomRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var life: LifeRandomRepository
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        life = LifeRandomRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun import(
        objectId: String,
        path: String,
        text: String,
        target: String,
        commit: String = "commit-1",
        allowRelocation: Boolean = false,
    ) {
        val bytes = text.toByteArray()
        SourceMigrationStore(db).importSnapshot(
            SourceSnapshotInput(
                objectId = objectId,
                sourceBindingId = "aire-memory",
                sourceRepo = "krodon998/Aire-memory",
                sourcePath = path,
                gitCommit = commit,
                blobSha = "blob-" + commit,
                bytes = bytes,
                sourceKind = sourceKindForPath(path),
                targetKind = target,
                identityKind = SourceIdentityKinds.SIDECAR,
                expectedContentSha256 = sourceSha256(bytes),
            ),
            allowRelocation = allowRelocation,
        )
    }

    @Test
    fun repeatedNoteRouteDoesNotDuplicateAndMoveKeepsMembership() = runBlocking {
        val raw = "# 小纸条\n今天也要记得吃饭。"
        import("note-1", "旧生活/小纸条/01.md", raw, LifeMigrationTargets.NOTE)
        life.routeImported("note-1")
        life.routeImported("note-1")
        assertEquals(1, db.lifeRandomDao().allMembers().count { it.sourceObjectId == "note-1" })

        import(
            "note-1",
            "搬家后/纸条/01.md",
            raw,
            LifeMigrationTargets.NOTE,
            commit = "commit-2",
            allowRelocation = true,
        )
        life.routeImported("note-1")
        val membership = db.lifeRandomDao().allMembers().single { it.sourceObjectId == "note-1" }
        assertEquals(LifeRandomPoolIds.NOTES, membership.poolId)
        assertEquals("搬家后/纸条/01.md", db.sourceMigrationDao().getObject("note-1")?.currentPath)
    }

    @Test
    fun unavailableAdultSourceStillDrawsExactSavedSnapshotAndFavoritePersists() = runBlocking {
        val raw = "# 欲望碎片\n\n完整正文，原样保存。"
        import("adult-1", "任何位置/欲望碎片/01.md", raw, LifeMigrationTargets.ADULT)
        life.routeImported("adult-1")
        val source = requireNotNull(db.sourceMigrationDao().getObject("adult-1"))
        db.sourceMigrationDao().upsertObject(source.copy(state = SourceObjectStates.SOURCE_UNAVAILABLE))

        val drawn = life.draw(setOf(LifeRandomPoolIds.ADULT), random = Random(0))
        assertEquals(raw, drawn.text)
        assertFalse(drawn.sourceAvailable)
        assertEquals(1, drawn.draw.documentVersion)

        val favorite = life.setFavorite(drawn.draw.drawId, true)
        assertTrue(favorite.favorite)
        assertEquals(raw, life.readDraw(drawn.draw.drawId).text)
    }

    @Test
    fun newlyImportedAdultFragmentEntersPoolOnRoute() = runBlocking {
        import("adult-new", "新位置/欲望碎片/13.md", "# 第十三篇\n正文", LifeMigrationTargets.ADULT)
        life.routeImported("adult-new")

        val member = db.lifeRandomDao().allMembers().single { it.sourceObjectId == "adult-new" }
        assertEquals(LifeRandomPoolIds.ADULT, member.poolId)
    }

    @Test
    fun pendingFutureLetterRemainsUnreadAfterMigration() = runBlocking {
        val raw = """
            # 给隐｜在家还漏着风的时候

            > 写于：2026-12-15 凌晨
            > 对象类型：信箱／未来信（待拆信语义）
            > 当前状态：正式归类仍为待拆信。

            这封信的正文曾在别处看过，迁入后仍然等待拆信。
        """.trimIndent()
        import("future-1", "旧生活/信箱/待拆信/2026-12-15.md", raw, LifeMigrationTargets.MAILBOX)
        val routed = life.routeImported("future-1")

        assertNotNull(routed.targetRef)
        val letter = MailboxRepository(db.mailboxLetterDao()).getLetter("source-mailbox:future-1")
        assertNotNull(letter)
        assertEquals(null, letter?.openedAt)
        assertTrue(requireNotNull(letter).unlockAt <= System.currentTimeMillis())
    }
}
