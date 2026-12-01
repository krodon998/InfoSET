package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.DatabaseBackup
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class Migration_47_48_Test {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java, emptyList(), RequerySQLiteOpenHelperFactory())

    @Test fun publishedMemberResolvesOnlyCurrentOwnedTaskAndReturnsSafePlaceholders() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "task-ref-" + UUID.randomUUID()
        val db = AppDatabaseFactory.create(context, name)
        try {
            val tasks = TaskRepository(db.taskDao())
            val posts = DynamicPostRepository(db.dynamicPostDao())
            val objects = ObjectReferenceRepository(db.objectReferenceDao(),
                ObjectSourceResolverRegistry(listOf(TaskObjectResolver(db.taskDao()))))
            val reader = MomentTaskReferences(db, objects, posts)
            val actor = INFOSET_USER_ACTOR_ID
            tasks.create(actor, "mine", "Synthetic source")
            tasks.create("other", "foreign", "Foreign title")
            assertEquals(listOf("mine"), reader.choices().first().map { it.id })
            assertTrue(runCatching { reader.member("foreign") }.isFailure)
            val member = reader.member("mine")
            assertNull(member.label)
            val post = posts.publishNow(actor, "Fixture", objects = listOf(member))
            val source = reader.observe(post.id, "mine")
            assertEquals("Synthetic source", source.first().title)
            tasks.edit(actor, "mine", "Renamed", null, null, java.time.ZoneId.of("UTC"))
            tasks.complete(actor, "mine")
            assertEquals("Renamed", source.first().title)
            assertEquals("已完成", source.first().summary)
            val ref = ObjectRef("infoset.todo", "task", "mine")
            objects.markUnrestored(ref)
            assertEquals(ObjectAvailability.UNRESTORED, source.first().availability)
            assertTrue(reader.choices().first().isEmpty())
            objects.markAvailable(ref)
            tasks.retire(actor, "mine", delete = true)
            assertEquals(ObjectAvailability.DELETED, source.first().availability)
            assertNull(source.first().summary)
            posts.archive(post.id, actor)
            assertEquals(ObjectAvailability.RESTRICTED, source.first().availability)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun v49TaskTreeRollsBackAndSurvivesReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "tree-v49-" + UUID.randomUUID()
        try {
            helper.createDatabase(name, 49).use { old ->
                old.execSQL("""INSERT INTO todo_task(id, ownerId, title, createdAt, creationZone, scheduledFor, dueAt)
                    VALUES ('root', 'fixture', 'Synthetic root', 1, 'UTC', '2026-12-01', 42)""")
            }
            val db = AppDatabaseFactory.create(context, name)
            try {
                val repo = TaskRepository(db.taskDao())
                repo.create("fixture", "branch", "Synthetic branch", "root")
                repo.create("fixture", "leaf", "Synthetic leaf", "branch")
                val sql = db.openHelper.writableDatabase
                sql.execSQL("""CREATE TRIGGER interrupt_tree BEFORE INSERT ON todo_transition WHEN NEW.taskId = 'leaf'
                    BEGIN SELECT RAISE(ABORT, 'synthetic interruption'); END""")
                assertTrue(runCatching { repo.complete("fixture", "root") }.isFailure)
                assertTrue(repo.observeOwned("fixture").first().all { it.completedAt == null })
                sql.query("SELECT COUNT(*) FROM todo_transition").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
                sql.execSQL("DROP TRIGGER interrupt_tree")
                repo.complete("fixture", "root")
                repo.reopen("fixture", "leaf")
            } finally { db.close() }
            val reopened = AppDatabaseFactory.create(context, name)
            try {
                val tasks = reopened.taskDao().observeOwned("fixture").first().associateBy { it.id }
                assertTrue(tasks.values.all { it.completedAt == null })
                assertEquals("branch", tasks.getValue("leaf").parentTaskId)
                assertEquals("root", tasks.getValue("branch").parentTaskId)
                assertEquals(42L, tasks.getValue("root").dueAt)
                assertEquals("2026-12-01", tasks.getValue("root").scheduledFor)
            } finally { reopened.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun legacyTaskKeepsIdentityAndCompletionWhenDatesAreEdited() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "legacy-dated-task-" + UUID.randomUUID()
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val scheduled = java.time.LocalDate.parse("2026-12-02")
        val due = scheduled.atTime(0, 0)
        try {
            helper.createDatabase(name, 48).use { old ->
                old.execSQL("INSERT INTO todo_task VALUES ('existing','fixture','Old title',1,2,'fixture')")
            }
            val db = AppDatabaseFactory.create(context, name)
            try {
                val repo = TaskRepository(db.taskDao())
                assertTrue(runCatching { repo.edit("other", "existing", "Hidden", scheduled, due, zone) }.isFailure)
                repo.edit("fixture", "existing", "Edited", scheduled, due, zone)
                repo.edit("fixture", "existing", "Edited again", scheduled, due, java.time.ZoneId.of("UTC"))
            } finally { db.close() }
            val reopened = AppDatabaseFactory.create(context, name)
            try {
                val task = TaskRepository(reopened.taskDao()).observeOwned("fixture").first().single()
                assertEquals("existing", task.id)
                assertEquals("Edited again", task.title)
                assertEquals("fixture", task.completedBy)
                assertEquals(2L, task.completedAt)
                assertEquals(zone.id, task.creationZone)
                assertEquals(scheduled.toString(), task.scheduledFor)
                assertEquals(due.atZone(zone).toInstant().toEpochMilli(), task.dueAt)
            } finally { reopened.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun completedTaskSurvivesUpgradeReopenAndSnapshot() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "task-fixture-" + UUID.randomUUID()
        val copy = File(context.cacheDir, "$name-snapshot.db")
        try {
            helper.createDatabase(name, 47).use { old ->
                old.execSQL("""INSERT INTO dynamic_post(id, author_id, author_label, body, status, source_kind, created_at, updated_at)
                    VALUES ('legacy', 'fixture-a', 'Fixture', 'Legacy synthetic post', 'DRAFT', 'NATIVE', 1, 1)""")
            }
            val live = AppDatabaseFactory.create(context, name)
            try {
                val db = live
                val repo = TaskRepository(db.taskDao())
                repo.create("fixture-a", "stable", "Synthetic task")
                repo.create("fixture-a", "stable", "Synthetic task")
                assertTrue(repo.observeOwned("fixture-b").first().isEmpty())
                assertTrue(runCatching { repo.complete("fixture-b", "stable") }.isFailure)
                repo.complete("fixture-a", "stable")
                val completed = repo.observeOwned("fixture-a").first().single()
                repo.complete("fixture-a", "stable")
                assertEquals(completed, repo.observeOwned("fixture-a").first().single())
                DatabaseBackup.createSnapshot(db.openHelper.writableDatabase, copy)
            } finally { live.close() }
            for (source in listOf(name, copy.absolutePath)) {
                val db = AppDatabaseFactory.create(context, source)
                try {
                    assertEquals("Legacy synthetic post", db.dynamicPostDao().getPost("legacy")?.body)
                    val task = TaskRepository(db.taskDao()).observeOwned("fixture-a").first().single()
                    assertEquals("stable", task.id)
                    assertEquals("Synthetic task", task.title)
                    assertEquals("fixture-a", task.completedBy)
                    assertNotNull(task.completedAt)
                } finally { db.close() }
            }
        } finally {
            context.deleteDatabase(name)
            context.deleteDatabase(copy.absolutePath)
        }
    }
}
