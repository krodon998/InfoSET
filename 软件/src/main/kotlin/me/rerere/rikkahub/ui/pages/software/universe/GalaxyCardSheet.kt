package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction

@Composable
internal fun GalaxyCardSheet(
    galaxy: UniverseGalaxy,
    snapshot: UniverseSnapshot,
    onDismiss: () -> Unit,
    onViewAllChanges: (() -> Unit)? = null,
    onManage: (() -> Unit)? = null,
    onOpenPendingProposals: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val zone = remember { ZoneId.systemDefault() }
    val facts =
        remember(snapshot.version, galaxy.id) {
            galaxyCardFacts(snapshot, galaxy, System.currentTimeMillis())
        }
    var expanded by remember(galaxy.id) { mutableStateOf(false) }
    var dragTotal by remember { mutableFloatStateOf(0f) }
    val panelInteraction = remember { MutableInteractionSource() }

    Box(
        modifier
            .fillMaxSize()
            .background(p.base.copy(alpha = .58f))
            .clickable(onClick = onDismiss)
            .testTag("memory.galaxy.card.scrim"),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(if (expanded) 1f else .56f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(p.paper)
                .clickable(
                    interactionSource = panelInteraction,
                    indication = null,
                    onClick = {},
                )
                .pointerInput(expanded) {
                    detectVerticalDragGestures(
                        onDragStart = { dragTotal = 0f },
                        onVerticalDrag = { _, amount -> dragTotal += amount },
                        onDragEnd = {
                            when {
                                dragTotal < -42f -> expanded = true
                                dragTotal > 64f && expanded -> expanded = false
                                dragTotal > 96f && !expanded -> onDismiss()
                            }
                            dragTotal = 0f
                        },
                        onDragCancel = { dragTotal = 0f },
                    )
                }
                .testTag("memory.galaxy.card"),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clickable { expanded = !expanded },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(.12f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(50))
                        .background(p.ink3.copy(alpha = .55f)),
                )
            }

            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        IText(galaxy.name, t.title, color = p.ink)
                        if (galaxy.seedKey != null) {
                            Mono("默认 GALAXY", color = p.gold, micro = true)
                        }
                    }
                    Mono(facts.morphology.name, color = p.ink2, micro = true)
                }

                galaxy.description?.takeIf(String::isNotBlank)?.let {
                    IText(it, t.body, color = p.ink2)
                }
                IText(
                    "颜色 · ${galaxy.colorKey ?: "默认"}",
                    t.bodySmall,
                    color = p.ink2,
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CardMetric("${facts.memberCount}", "STARS", Modifier.weight(1f))
                    CardMetric("${facts.nearbyDriftingCount}", "NEARBY", Modifier.weight(1f))
                    CardMetric("${facts.recallCount30d}", "RECALL 30D", Modifier.weight(1f))
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CardMetric(
                        "${(facts.dormantRatio * 100).toInt()}%",
                        "DORMANT",
                        Modifier.weight(1f),
                    )
                    CardMetric("${facts.dormantCount}", "DORMANT STARS", Modifier.weight(1f))
                    CardMetric("${galaxy.revision}", "REV", Modifier.weight(1f))
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    QuietAction(
                        "管理",
                        { onManage?.invoke() },
                        enabled = onManage != null,
                        modifier = Modifier.testTag("memory.galaxy.card.manage"),
                    )
                    QuietAction(
                        "最近变化",
                        { onViewAllChanges?.invoke() },
                        enabled = onViewAllChanges != null,
                        modifier = Modifier.testTag("memory.galaxy.card.changes"),
                    )
                }

                Spacer(Modifier.height(2.dp))
                Mono("最近变化", color = p.ink2, micro = true)
                if (facts.recentChanges.isEmpty()) {
                    IText("最近没有 Galaxy 变化。", t.bodySmall, color = p.ink3)
                } else {
                    facts.recentChanges.forEach { change ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            IText(changeSummary(change), t.bodySmall, color = p.ink)
                            Mono(
                                Instant.ofEpochMilli(change.createdAt)
                                    .atZone(zone)
                                    .toLocalDate()
                                    .toString(),
                                color = p.ink3,
                                micro = true,
                            )
                        }
                    }
                }
                QuietAction(
                    "查看全部变化",
                    { onViewAllChanges?.invoke() },
                    enabled = onViewAllChanges != null,
                    modifier = Modifier.testTag("memory.galaxy.card.changes.all"),
                )

                Mono("PENDING PROPOSAL", color = p.ink2, micro = true)
                if (facts.pendingProposals.isEmpty()) {
                    IText("暂无待决提议。", t.bodySmall, color = p.ink3)
                } else {
                    facts.pendingProposals.forEach { proposal ->
                        IText(
                            "${proposal.kind} · score ${"%.2f".format(proposal.score)}",
                            t.bodySmall,
                            color = p.ink,
                        )
                    }
                }
                if (facts.pendingProposals.isNotEmpty()) {
                    QuietAction(
                        "查看待决提议",
                        { onOpenPendingProposals?.invoke() },
                        enabled = onOpenPendingProposals != null,
                        modifier = Modifier.testTag("memory.galaxy.card.proposals"),
                    )
                }

                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun CardMetric(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(p.base.copy(alpha = .48f))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IText(value, t.title, color = p.ink)
        Mono(label, color = p.ink3, micro = true)
    }
}
