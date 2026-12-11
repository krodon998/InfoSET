package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseMembership
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction

internal data class WhyHereFacts(
    val lines: List<String>,
)

internal fun buildWhyHereFacts(
    atom: MemoryAtom,
    snapshot: UniverseSnapshot,
    focusedGalaxyId: String?,
    coreResult: CoreScoreResult?,
): WhyHereFacts {
    val galaxyById = snapshot.activeGalaxies.associateBy { it.id }
    val memberships = snapshot.activeMembershipsByAtom[atom.id].orEmpty()
    val anchorId = snapshot.anchorByAtom[atom.id]
    val anchorName = anchorId?.let { galaxyById[it]?.name }
    val focusedMembership = memberships.firstOrNull { it.galaxyId == focusedGalaxyId }
    val sourceEdges = snapshot.sourceEdgeCounts[atom.id] ?: 0
    val relationTitles =
        atom.relations
            .asSequence()
            .mapNotNull { relationId -> snapshot.atoms.firstOrNull { it.id == relationId } }
            .map { related -> related.topic?.takeIf(String::isNotBlank) ?: related.statement.lineSequence().firstOrNull().orEmpty() }
            .filter(String::isNotBlank)
            .take(3)
            .toList()

    return WhyHereFacts(
        lines =
            buildList {
                anchorName?.let { add("主归属是「$it」") }
                membershipOriginText(focusedMembership)?.let(::add)
                coreResult?.explanationFacts?.forEach(::add)
                if (sourceEdges > 0) add("共有 $sourceEdges 条来源证据")
                if (memberships.size > 1) {
                    val names =
                        memberships
                            .mapNotNull { galaxyById[it.galaxyId]?.name }
                            .distinct()
                    if (names.isNotEmpty()) {
                        add("同时属于 ${names.joinToString("、")}")
                    }
                }
                if (relationTitles.isNotEmpty()) {
                    add("相关记忆：${relationTitles.joinToString("、")}")
                }
            }.distinct(),
    )
}

private fun membershipOriginText(membership: UniverseMembership?): String? {
    membership ?: return null
    val actor =
        when (membership.origin.uppercase()) {
            "USER", "MANUAL" -> "由隐加入当前 Galaxy"
            "AIRE" -> "由 Aire 加入当前 Galaxy"
            "AUTO", "CONSOLIDATION" -> "由后台整理加入当前 Galaxy"
            "MIGRATION" -> "由迁移规则保留在当前 Galaxy"
            else -> membership.origin.takeIf(String::isNotBlank)?.let { "归属来源：$it" }
        }
    return actor
}

@Composable
internal fun WhyHereSection(
    facts: WhyHereFacts,
    modifier: Modifier = Modifier,
    onOpenInspector: (() -> Unit)? = null,
) {
    if (facts.lines.isEmpty()) return
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Mono("WHY HERE", color = p.ink2, micro = true)
        facts.lines.forEach { line ->
            IText("· $line", t.bodySmall, color = p.ink2)
        }
        onOpenInspector?.let { open ->
            QuietAction(
                "查看变化依据",
                open,
                modifier = Modifier.testTag("memory.atom.why-here.inspector"),
            )
        }
    }
}
