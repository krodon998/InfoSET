package me.rerere.rikkahub.ui.software

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseMembership
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseProposal
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.Coupling
import me.rerere.rikkahub.ui.pages.software.universe.FocusedSceneInputs
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyLayoutPoint
import me.rerere.rikkahub.ui.pages.software.universe.OverviewSceneInputs
import me.rerere.rikkahub.ui.pages.software.universe.Scene
import me.rerere.rikkahub.ui.pages.software.universe.SceneBuilder
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSceneMode
import me.rerere.rikkahub.ui.pages.software.universe.UniverseViewport
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Isolated, time-pinned acceptance data. No database, user profile or live conversation. */
internal object P14Fixture {
    const val NOW = 1_790_000_000_000L
    private const val DAY = 86_400_000L
    private const val OWNER = "test:p14"
    private val names = listOf("关于隐", "关于 Aire", "当前关注", "灵感", "远行", "旧日手稿", "绘画", "山川", "建筑", "词汇", "书架", "音乐")
    private val topics = listOf("雨后的河岸", "很久以前的信", "冬日晨光", "廊屋素描", "溪流上游", "溪流下游", "一起走过的桥", "手稿原文")

    private fun galaxy(id: String, name: String, seed: String?, status: String = "ACTIVE") = UniverseGalaxy(
        id = id, memoryId = OWNER, name = name, description = "手稿、细节与沿途的记忆。",
        colorKey = "blue", createdAt = NOW - 540 * DAY, updatedAt = NOW - DAY,
        seedKey = seed, origin = if (seed == null) "USER" else "SEED", status = status, redirectToId = null,
        formHint = if (id == "g3") "RING" else null, revision = 7, archivedAt = if (status == "ARCHIVED") NOW else null,
    )

    fun snapshot(count: Int, groups: Int = 6, focused: Boolean = false, events: Int = 0): UniverseSnapshot {
        require(groups in 2..names.size && events <= count)
        val galaxies = names.take(groups).mapIndexed { i, name ->
            galaxy("g$i", name, listOf("about_yin", "about_aire", "current_focus").getOrNull(i))
        }
        val chapters = galaxies.associate { it.id to mutableListOf<String>() }
        val memberships = mutableMapOf<String, List<UniverseMembership>>()
        val secondary = mutableMapOf<String, List<String>>()
        val anchors = mutableMapOf<String, String>()
        val drifting = mutableListOf<MemoryAtom>()
        val atoms = List(count) { i ->
            val id = "a$i"
            val group = if (focused) 0 else i % groups
            val date = NOW - i * DAY
            val topic = topics.getOrNull(i) ?: "观测手记 $i"
            val dormant = (focused && i in 1..2) || (!focused && group == 5)
            val atom = MemoryAtom(
                id = id, memoryId = OWNER, statement = "第 ${i + 1} 页。雨停了，河上的蓝色一点点亮起来。",
                occurredAt = date, topic = topic, sourceKind = if (i == 7) "MARKDOWN" else "CHAT",
                sourceRef = if (i == 7) "folio.md#river" else "test#message-$i",
                importance = when (i) {
                    0 -> 1.0
                    2 -> .88
                    else -> .36
                },
                stability = if (i == 0) .98 else .52, confidence = .96, pinned = i == 0,
                state = if (dormant) MemoryAtomState.DORMANT else MemoryAtomState.ACTIVE,
                createdAt = date, updatedAt = date,
                relations = when {
                    !focused -> emptyList()
                    i == 4 -> listOf("a5")
                    i == 5 -> listOf("a4")
                    i in 8..11 -> listOf("a3")
                    i in 12..16 -> listOf("a0")
                    else -> emptyList()
                },
            )
            if (!focused && i % 17 == 16) {
                drifting += atom
            } else {
                val primary = "g$group"
                val shared = if (focused) i == 6 else group == 0 && i / groups % 2 == 0
                val ids = if (shared) listOf(primary, "g1") else listOf(primary)
                if (shared) secondary[id] = ids
                anchors[id] = primary
                memberships[id] = ids.map { g ->
                    chapters.getValue(g).add(id)
                    UniverseMembership(g, id, if (g == primary) "ANCHOR" else "MEMBER", "USER", false, .95)
                }
            }
            atom
        }
        val records = List(events) { i ->
            UniverseEvent(
                id = "e$i", kind = "COMET", subjectKind = "ATOM", subjectId = "a$i",
                relatedIdsJson = "[]", occurredAt = NOW - i * 60_000L, sourceKind = "ATOM", sourceId = "a$i",
                intensity = .7, payloadJson = "{}", seenAt = if (i % 3 == 1) NOW else null,
            )
        }
        return UniverseSnapshot.empty(OWNER).copy(
            version = 1L, atoms = atoms, activeGalaxies = galaxies, membersByGalaxy = chapters,
            activeMembershipsByAtom = memberships, anchorByAtom = anchors, multiMembershipsByAtom = secondary,
            driftingAtoms = drifting, searchTextByAtomId = atoms.associate { it.id to it.topic + " " + it.statement },
            events = records, aliasesByGalaxy = mapOf("g0" to listOf("旧手记")),
        )
    }

    fun archive(): UniverseSnapshot {
        val base = snapshot(32)
        val proposal = UniverseProposal(
            id = "pending",
            kind = "CREATE_GALAXY",
            status = "PENDING",
            payloadJson = """{"atomIds":["a0","a6"]}""",
            basisJson = "{}",
            score = .92,
            updatedAt = NOW,
        )
        return base.copy(
            pendingProposals = listOf(proposal),
            reviewGalaxies = listOf(galaxy("review", "溪边的草稿", null, "REVIEW")),
            archivedGalaxies = listOf(galaxy("seed", "归档的手稿", "history", "ARCHIVED")),
            membersByGalaxy = base.membersByGalaxy + mapOf("review" to listOf("a0", "a6"), "seed" to listOf("a5")),
        )
    }

    fun scene(snapshot: UniverseSnapshot, w: P14Window, focus: Boolean = false): Scene {
        val galaxies = snapshot.activeGalaxies
        val positions = galaxies.mapIndexed { i, galaxy ->
            val a = 2.0 * PI * i / galaxies.size
            val radius = if (galaxies.size > 6 && i % 2 == 0) .44f else .84f
            galaxy.id to GalaxyLayoutPoint(cos(a).toFloat() * radius, sin(a).toFloat() * radius)
        }.toMap()
        return SceneBuilder.build(
            snapshot,
            UniverseViewport(w.widthPx, w.heightPx),
            if (focus) UniverseSceneMode.FOCUSED else UniverseSceneMode.OVERVIEW,
            focusedGalaxyId = if (focus) "g0" else null,
            overviewInputs = if (focus) {
                null
            } else {
                OverviewSceneInputs(
                    positions,
                    "g2",
                    NOW,
                    Coupling.bridgeCandidates(snapshot)
                )
            },
            focusedInputs = if (focus) FocusedSceneInputs(nowMillis = NOW) else null,
        )
    }
}
