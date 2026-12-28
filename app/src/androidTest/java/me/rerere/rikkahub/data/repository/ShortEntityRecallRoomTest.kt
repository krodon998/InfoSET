package me.rerere.rikkahub.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual passive repository, scope/archived-edge filtering and one local slot. */
@RunWith(AndroidJUnit4::class)
class ShortEntityRecallRoomTest {
    @Test fun shortExplicitEntityRecallsOnlyAuthorizedLocalEvidence() = runBlocking<Unit> {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val now = 1_800_000_000_000L
            val library = "short-cue-room"
            val repo = AtomicMemoryRepository(db.memoryAtomDao(), db.objectReferenceDao()) { now }
            fun atom(id: String, statement: String) = MemoryAtom(id, library, statement, sourceKind = "CHAT",
                sourceRef = "$id#msg", createdAt = now, updatedAt = now)
            val good = atom("good", "青岛海边看过日落")
            val hidden = atom("scoped", "青岛海边某处")
            val archived = atom("archive", "青岛以前的行程")
            for (row in listOf(good, atom("private", "青岛私密日记"), atom("emotion", "青岛让我很伤心"),
                atom("other", "海口看过日落").copy(pinned = true), atom("technical", "应用崩溃后草稿本地保存"))) repo.upsert(row)
            repo.insertRevision(AtomRevision(hidden, setOf("CHAT" to hidden.sourceRef!!), "conversation:other"))
            repo.insertRevision(AtomRevision(archived, setOf("CHAT" to archived.sourceRef!!, "CHAT" to "old#msg")))
            suspend fun recall(query: String) = repo.passiveSurface(memoryId = library, query = query, includeAtoms = true,
                tokenBudget = 640, conversationId = "here", traceKey = query, intent = RecallIntent(query, setOf("old")))
            val picked = recall("青岛呢？")
            assertEquals(listOf("good"), picked.candidates.filter { it.injected }.map { it.atom.id })
            assertTrue(picked.injectedTokens in 1..192)
            assertFalse(picked.candidates.any { it.atom.id in setOf("scoped", "archive", "private", "emotion", "other") })
            for (q in listOf("呜呜", "老公", "测试")) assertTrue(recall(q).candidates.none { it.injected })
            assertEquals(listOf("technical"), recall("应用崩溃后草稿保存").candidates.filter { it.injected }.map { it.atom.id })
        } finally { db.close() }
    }
}
