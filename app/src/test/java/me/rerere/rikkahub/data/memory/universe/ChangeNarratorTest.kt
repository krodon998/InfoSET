package me.rerere.rikkahub.data.memory.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeNarratorTest {
    @Test
    fun u7EveryKnownKindHasHumanNarrationForEveryActor() {
        val actors =
            linkedMapOf(
                "USER" to "隐",
                "AIRE" to "Aire",
                "AUTO" to "后台整理",
                "MIGRATION" to "系统升级",
                "SYNC" to "另一台设备 / 同步",
            )

        KNOWN_KINDS.forEach { kind ->
            val (before, after) = snapshots(kind)
            actors.forEach { (actorKind, actorLabel) ->
                val narration =
                    ChangeNarrator.narrate(
                        change(kind = kind, actorKind = actorKind),
                        before = before,
                        after = after,
                    )

                assertTrue("$kind/$actorKind", narration.headline.startsWith(actorLabel))
                assertTrue("$kind/$actorKind", narration.headline.isNotBlank())
                assertFalse("$kind/$actorKind exposed raw id", narration.headline.contains("g-source"))
                assertFalse("$kind/$actorKind exposed json", narration.headline.contains("{"))
            }
        }
    }

    @Test
    fun u7BasisUsesOnlyPersistedFactsAndAutoIsNotCalledAire() {
        val narration =
            ChangeNarrator.narrate(
                change(
                    kind = "ASSIGN",
                    actorKind = "AUTO",
                    basisJson =
                        """{"via":"consolidation","analysis_basis":{"substantiveSize":18,"distinctSources":5,"spanDays":11,"cohesion":0.75}}""",
                ),
                before = GalaxyChangeSnapshot(listOf(galaxy()), emptyList()),
                after =
                    GalaxyChangeSnapshot(
                        listOf(galaxy()),
                        listOf(membership("g-source", "a-1")),
                    ),
            )

        assertTrue(narration.headline.startsWith("后台整理"))
        assertEquals("后台整理", narration.executionSource)
        assertEquals(
            listOf("有效记忆 18 条", "来自 5 个来源", "时间跨度 11 天", "内部关联度 75%"),
            narration.basisLines,
        )
    }

    @Test
    fun u7UnknownFutureKindStillReadsAsHumanText() {
        val narration =
            ChangeNarrator.narrate(
                change(kind = "FUTURE_KIND", actorKind = "USER"),
                before = GalaxyChangeSnapshot(listOf(galaxy()), emptyList()),
                after = GalaxyChangeSnapshot(listOf(galaxy().copy(description = "更新")), emptyList()),
            )

        assertEquals("隐完成了一次 Galaxy 调整", narration.headline)
    }

    private fun snapshots(kind: String): Pair<GalaxyChangeSnapshot, GalaxyChangeSnapshot> {
        val source = galaxy()
        val target = galaxy(id = "g-target", name = "InfoSET")
        val sourceMembership = membership("g-source", "a-1", role = "ANCHOR")
        return when (kind) {
            "CREATE" ->
                GalaxyChangeSnapshot(emptyList(), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source), emptyList())

            "RENAME" ->
                GalaxyChangeSnapshot(listOf(source), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source.copy(name = "开发记录")), emptyList())

            "DESCRIBE" ->
                GalaxyChangeSnapshot(listOf(source), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source.copy(description = "长期开发过程")), emptyList())

            "VISUAL" ->
                GalaxyChangeSnapshot(listOf(source), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source.copy(colorKey = "blue")), emptyList())

            "LOCK" ->
                GalaxyChangeSnapshot(listOf(source), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source.copy(lockLevel = "FIXED")), emptyList())

            "UNLOCK" ->
                GalaxyChangeSnapshot(listOf(source.copy(lockLevel = "FIXED")), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source.copy(lockLevel = "OPEN")), emptyList())

            "ARCHIVE" ->
                GalaxyChangeSnapshot(listOf(source), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source.copy(status = "ARCHIVED")), emptyList())

            "RESTORE" ->
                GalaxyChangeSnapshot(listOf(source.copy(status = "ARCHIVED")), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source.copy(status = "ACTIVE")), emptyList())

            "REVIEW_KEEP" ->
                GalaxyChangeSnapshot(listOf(source.copy(status = "REVIEW")), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source.copy(status = "ACTIVE", lockLevel = "CONFIRM")), emptyList())

            "ASSIGN" ->
                GalaxyChangeSnapshot(listOf(source), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source), listOf(sourceMembership))

            "UNASSIGN" ->
                GalaxyChangeSnapshot(listOf(source), listOf(sourceMembership)) to
                    GalaxyChangeSnapshot(listOf(source), emptyList())

            "SET_ANCHOR" ->
                GalaxyChangeSnapshot(
                    listOf(source),
                    listOf(sourceMembership.copy(role = "MEMBER")),
                ) to
                    GalaxyChangeSnapshot(listOf(source), listOf(sourceMembership))

            "MERGE" ->
                GalaxyChangeSnapshot(
                    listOf(source, target),
                    listOf(sourceMembership),
                ) to
                    GalaxyChangeSnapshot(
                        listOf(source.copy(status = "MERGED", redirectToId = target.id), target),
                        listOf(sourceMembership.copy(galaxyId = target.id)),
                    )

            "SPLIT" -> {
                val childA = galaxy(id = "g-child-a", name = "前端")
                val childB = galaxy(id = "g-child-b", name = "记忆")
                GalaxyChangeSnapshot(
                    listOf(source),
                    listOf(sourceMembership, membership("g-source", "a-2")),
                ) to
                    GalaxyChangeSnapshot(
                        listOf(source.copy(status = "SPLIT"), childA, childB),
                        listOf(membership(childA.id, "a-1"), membership(childB.id, "a-2")),
                    )
            }

            "SPIN_OFF" -> {
                val child = galaxy(id = "g-child", name = "前端")
                GalaxyChangeSnapshot(
                    listOf(source),
                    listOf(sourceMembership, membership("g-source", "a-2")),
                ) to
                    GalaxyChangeSnapshot(
                        listOf(source, child),
                        listOf(sourceMembership, membership(child.id, "a-2")),
                    )
            }

            "FOLLOW_ATOM_ID" ->
                GalaxyChangeSnapshot(listOf(source), listOf(sourceMembership)) to
                    GalaxyChangeSnapshot(listOf(source), listOf(membership("g-source", "a-new", role = "ANCHOR")))

            else ->
                GalaxyChangeSnapshot(listOf(source), emptyList()) to
                    GalaxyChangeSnapshot(listOf(source.copy(description = "更新")), emptyList())
        }
    }

    private fun change(
        kind: String,
        actorKind: String,
        basisJson: String? = null,
    ) = MemoryGalaxyChangeEntity(
        id = "change-1",
        memoryId = "memory-1",
        kind = kind,
        actorKind = actorKind,
        actorId = "actor-1",
        reason = "因为结构事实发生了变化",
        basisJson = basisJson,
        beforeJson = "{}",
        afterJson = "{}",
        galaxyIdsJson = "[]",
        affectedAtomCount = 2,
        createdAt = 1L,
    )

    private fun galaxy(
        id: String = "g-source",
        name: String = "项目杂记",
    ) = MemoryGalaxyEntity(
        id = id,
        memoryId = "memory-1",
        name = name,
        createdByActorId = "user:self",
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun membership(
        galaxyId: String,
        atomId: String,
        role: String = "MEMBER",
    ) = MemoryGalaxyMembershipEntity(
        galaxyId = galaxyId,
        atomId = atomId,
        addedByActorId = "user:self",
        createdAt = 1L,
        role = role,
        origin = "MANUAL",
        updatedAt = 1L,
    )

    private companion object {
        val KNOWN_KINDS =
            listOf(
                "CREATE",
                "RENAME",
                "DESCRIBE",
                "VISUAL",
                "LOCK",
                "UNLOCK",
                "ARCHIVE",
                "RESTORE",
                "REVIEW_KEEP",
                "ASSIGN",
                "UNASSIGN",
                "SET_ANCHOR",
                "MERGE",
                "SPLIT",
                "SPIN_OFF",
                "FOLLOW_ATOM_ID",
                "ACCEPT_PROPOSAL",
                "REJECT_PROPOSAL",
                "SYNC_CONFLICT",
                "SYNC_RESOLVE",
                "UNDO",
                "MIGRATION",
            )
    }
}
