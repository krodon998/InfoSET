package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import java.util.UUID
import me.rerere.rikkahub.data.db.APP_DATABASE_VERSION
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class Migration_52_53_Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun d1_seedReviewAnchorAndRecallColumnsMigrateWithoutFactChanges() {
        val name = "memory-v53-d1-" + UUID.randomUUID()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            val beforeAtoms: List<List<String?>>
            val beforeEdges: List<List<String?>>
            helper.createDatabase(name, 52).use { db ->
                seedFixture(db)
                beforeAtoms = snapshot(db, "SELECT * FROM memory_atom ORDER BY id")
                beforeEdges = snapshot(db, "SELECT * FROM object_reference_edge ORDER BY id")
            }
            helper.runMigrationsAndValidate(name, 53, true, Migration_52_53).use { db ->
                val seeds = snapshot(
                    db,
                    "SELECT name, seed_key, origin, status, lock_level FROM memory_galaxy WHERE seed_key IS NOT NULL ORDER BY seed_key",
                )
                assertEquals(6, seeds.size)
                assertTrue(seeds.all { it[2] == "SEED" && it[3] == "ACTIVE" && it[4] == "CONFIRM" })

                db.query("SELECT seed_key, status FROM memory_galaxy WHERE id='g-yin-dup'").use {
                    assertTrue(it.moveToFirst())
                    assertNull(it.getString(0))
                    assertEquals("REVIEW", it.getString(1))
                }
                for (id in listOf("g-aire-tool-1", "g-aire-tool-2", "g-recluster")) {
                    db.query("SELECT status FROM memory_galaxy WHERE id=?", arrayOf(id)).use {
                        assertTrue(it.moveToFirst())
                        assertEquals("REVIEW", it.getString(0))
                    }
                }

                assertEquals("ANCHOR", role(db, "g-yin", "atom-multi"))
                assertEquals("MEMBER", role(db, "g-current", "atom-multi"))
                assertEquals("ANCHOR", role(db, "g-current", "atom-current"))
                assertEquals("MEMBER", role(db, "g-recluster", "atom-review-only"))

                assertEquals(beforeAtoms, snapshot(db, "SELECT * FROM memory_atom ORDER BY id"))
                assertEquals(beforeEdges, snapshot(db, "SELECT * FROM object_reference_edge ORDER BY id"))
                db.query(
                    "SELECT state_at_selection, relation_score FROM memory_recall_candidate WHERE trace_id='trace' AND atom_id='atom-multi'"
                ).use {
                    assertTrue(it.moveToFirst())
                    assertTrue(it.isNull(0))
                    assertTrue(it.isNull(1))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun d2_sameV52FixtureProducesSameV53Organization() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun migrate(): List<List<String?>> {
            val name = "memory-v53-d2-" + UUID.randomUUID()
            try {
                helper.createDatabase(name, 52).use(::seedFixture)
                return helper.runMigrationsAndValidate(name, 53, true, Migration_52_53).use { db ->
                    snapshot(
                        db,
                        """SELECT g.id,g.seed_key,g.status,m.atom_id,m.role
                           FROM memory_galaxy g LEFT JOIN memory_galaxy_membership m ON m.galaxy_id=g.id
                           ORDER BY g.id,m.atom_id""",
                    )
                }
            } finally {
                context.deleteDatabase(name)
            }
        }
        assertEquals(migrate(), migrate())
    }

    @Test
    fun d4_anchorParityMatchesLegacyPrimaryProjection() {
        val name = "memory-v53-d4-" + UUID.randomUUID()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            val legacyAnchors: Map<String, String>
            helper.createDatabase(name, 52).use { db ->
                seedFixture(db)
                legacyAnchors =
                    snapshot(
                        db,
                        """SELECT m.atom_id, g.id, g.name, g.created_at
                           FROM memory_galaxy_membership m
                           JOIN memory_galaxy g ON g.id=m.galaxy_id
                           WHERE g.name IN ('关于隐','关于 Aire','我们','其他人事物','长期板块','当前关注')
                             AND g.id=(SELECT g2.id FROM memory_galaxy g2
                               WHERE g2.memory_id=g.memory_id AND g2.name=g.name
                               ORDER BY g2.created_at,g2.id LIMIT 1)
                           ORDER BY m.atom_id,
                             CASE g.name
                               WHEN '关于隐' THEN 0 WHEN '关于 Aire' THEN 1 WHEN '我们' THEN 2
                               WHEN '其他人事物' THEN 3 WHEN '长期板块' THEN 4 ELSE 5 END,
                             g.created_at,g.id""",
                    ).fold(linkedMapOf()) { acc, row ->
                        acc.apply { putIfAbsent(requireNotNull(row[0]), requireNotNull(row[1])) }
                    }
            }
            helper.runMigrationsAndValidate(name, 53, true, Migration_52_53).use { db ->
                val migrated =
                    snapshot(
                        db,
                        """SELECT m.atom_id,m.galaxy_id
                           FROM memory_galaxy_membership m
                           WHERE m.role='ANCHOR'
                           ORDER BY m.atom_id""",
                    ).associate { requireNotNull(it[0]) to requireNotNull(it[1]) }
                assertEquals(legacyAnchors, migrated)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun d3_v47AndV50OpenThroughFullMigrationChainToV53() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (version in listOf(47, 50)) {
            val name = "memory-v53-chain-$version-" + UUID.randomUUID()
            try {
                helper.createDatabase(name, version).close()
                val room = AppDatabaseFactory.create(context, name)
                try {
                    assertEquals(APP_DATABASE_VERSION, room.openHelper.writableDatabase.version)
                } finally {
                    room.close()
                }
            } finally {
                context.deleteDatabase(name)
            }
        }
    }

    private fun seedFixture(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        val atomIds = listOf("atom-multi", "atom-current", "atom-review-only", "atom-tombstone")
        atomIds.forEachIndexed { index, id ->
            val state = if (id == "atom-tombstone") "TOMBSTONED" else "ACTIVE"
            db.execSQL(
                """INSERT INTO memory_atom(id,memory_id,statement,state,created_at,updated_at)
                   VALUES (?,?,?,?,?,?)""",
                arrayOf<Any>(id, "memory", "statement-$id", state, 10L + index, 10L + index),
            )
        }
        val galaxies = listOf(
            arrayOf<Any>("g-yin", "关于隐", "infoset:memory-universe", 1L),
            arrayOf<Any>("g-aire", "关于 Aire", "infoset:memory-universe", 2L),
            arrayOf<Any>("g-us", "我们", "infoset:memory-universe", 3L),
            arrayOf<Any>("g-others", "其他人事物", "infoset:memory-universe", 4L),
            arrayOf<Any>("g-long", "长期板块", "infoset:memory-universe", 5L),
            arrayOf<Any>("g-current", "当前关注", "infoset:memory-universe", 6L),
            arrayOf<Any>("g-yin-dup", "关于隐", "assistant:old", 7L),
            arrayOf<Any>("g-aire-tool-1", "Aire 旧主题 A", "assistant:old", 8L),
            arrayOf<Any>("g-aire-tool-2", "Aire 旧主题 B", "assistant:old", 9L),
            arrayOf<Any>("g-recluster", "关于隐 · 工作", "assistant:old", 10L),
        )
        galaxies.forEach { row ->
            db.execSQL(
                """INSERT INTO memory_galaxy(id,memory_id,name,created_by_actor_id,created_at,updated_at)
                   VALUES (?,?,?,?,?,?)""",
                arrayOf<Any>(row[0], "memory", row[1], row[2], row[3], row[3]),
            )
        }
        fun member(galaxy: String, atom: String, actor: String, created: Long) =
            db.execSQL(
                """INSERT INTO memory_galaxy_membership(galaxy_id,atom_id,added_by_actor_id,created_at)
                   VALUES (?,?,?,?)""",
                arrayOf<Any>(galaxy, atom, actor, created),
            )
        member("g-current", "atom-multi", "assistant:old", 1)
        member("g-yin", "atom-multi", "user:self", 2)
        member("g-current", "atom-current", "assistant:old", 3)
        member("g-recluster", "atom-review-only", "assistant:old", 4)
        member("g-yin-dup", "atom-review-only", "assistant:old", 5)

        db.execSQL(
            """INSERT INTO memory_recall_trace(
                id,memory_id,query,created_at,token_budget,injected_content,injected_tokens,destination
            ) VALUES ('trace','memory','query',100,1000,'content',10,'CHAT')"""
        )
        db.execSQL(
            """INSERT INTO memory_recall_candidate(
                trace_id,atom_id,rank,statement,total_score,lexical_score,activation_score,
                importance_score,injected,token_cost
            ) VALUES ('trace','atom-multi',1,'candidate',1.0,0.5,0.2,0.3,1,4)"""
        )
        db.execSQL(
            """INSERT INTO object_reference_edge(
                id,owner_actor_id,owner_app_id,owner_object_type,owner_object_id,slot_key,
                source_app_id,source_object_type,source_object_id,created_by_actor_id,created_at
            ) VALUES ('edge','memory','infoset.memory','memory_atom','atom-multi','source',
                'infoset.chat','message','msg-1','assistant:old',1)"""
        )
    }

    private fun role(db: androidx.sqlite.db.SupportSQLiteDatabase, galaxy: String, atom: String): String =
        db.query(
            "SELECT role FROM memory_galaxy_membership WHERE galaxy_id=? AND atom_id=?",
            arrayOf(galaxy, atom),
        ).use {
            assertTrue(it.moveToFirst())
            it.getString(0)
        }

    private fun snapshot(
        db: androidx.sqlite.db.SupportSQLiteDatabase,
        sql: String,
    ): List<List<String?>> =
        db.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add((0 until cursor.columnCount).map { index -> if (cursor.isNull(index)) null else cursor.getString(index) })
                }
            }
        }
}
