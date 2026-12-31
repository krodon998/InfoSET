package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll
import java.time.Instant
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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
    var dragTotal by remember(galaxy.id) { mutableFloatStateOf(0f) }
    var dragOrigin by remember(galaxy.id) { mutableFloatStateOf(0f) }
    var heightPx by remember { mutableFloatStateOf(1f) }
    val panelInteraction = remember { MutableInteractionSource() }
    val large = LocalDensity.current.fontScale >= 1.6f
    val collapsed = if (large) .86f else .65f
    val fraction by animateFloatAsState(
        targetValue = when {
            dragOrigin > 0f -> (dragOrigin - dragTotal / heightPx).coerceIn(.45f, 1f)
            expanded -> 1f
            else -> collapsed
        },
        animationSpec = if (dragOrigin == 0f && Infoset.env.atlasMotion) {
            tween(InfosetMotion.SHORT, easing = InfosetMotion.Std)
        } else {
            snap()
        },
        label = "Galaxy drawer",
    )

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { heightPx = it.height.coerceAtLeast(1).toFloat() }
            .background(p.base.copy(alpha = .58f))
            .clickable(onClick = onDismiss)
            .testTag("memory.galaxy.card.scrim"),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(fraction)
                .folioDrawer()
                .background(p.sheet)
                .drawBehind {
                    drawLine(p.line2, Offset.Zero, Offset(size.width, 0f), 1.25.dp.toPx())
                }
                .clickable(
                    interactionSource = panelInteraction,
                    indication = null,
                    onClick = {},
                )
                .pointerInput(galaxy.id) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragOrigin = fraction
                            dragTotal = 0f
                        },
                        onVerticalDrag = { _, amount -> dragTotal += amount },
                        onDragEnd = {
                            when {
                                dragTotal < -42f -> expanded = true
                                dragTotal > 64f && expanded -> expanded = false
                                dragTotal > 96f && !expanded -> onDismiss()
                            }
                            dragTotal = 0f
                            dragOrigin = 0f
                        },
                        onDragCancel = { dragOrigin = 0f },
                    )
                }
                .testTag("memory.galaxy.card"),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FolioAction(if (expanded) "收起" else "展开", { expanded = !expanded })
                FolioRule(Modifier.weight(1f).padding(horizontal = 8.dp))
                FolioAction("关闭", onDismiss)
            }

            Column(
                Modifier
                    .weight(1f)
                    .fadingScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MorphologyPlate(facts, Modifier.size(if (large) 70.dp else 90.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        IText(galaxy.name, t.section, color = p.ink)
                        val origin = if (galaxy.seedKey != null) "默认星系 · " else ""
                        FolioDatum(origin + facts.morphology.name + " · REV " + galaxy.revision)
                        IText("成员 ${facts.memberCount} 颗 · 休眠 ${facts.dormantCount} 颗", t.bodySmall, color = p.ink)
                        if (facts.memberCount > 0) {
                            FolioDatum("休眠占比 ${(facts.dormantRatio * 100).toInt()}%")
                        } else {
                            FolioDatum("休眠占比 —")
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FolioAction(
                        "管理",
                        { onManage?.invoke() },
                        enabled = onManage != null,
                        modifier = Modifier.testTag("memory.galaxy.card.manage"),
                    )
                    FolioAction(
                        "最近变化",
                        { onViewAllChanges?.invoke() },
                        enabled = onViewAllChanges != null,
                        modifier = Modifier.testTag("memory.galaxy.card.changes"),
                    )
                }

                galaxy.description?.takeIf(String::isNotBlank)?.let {
                    IText(it, t.body, color = p.ink)
                }
                IText("颜色 · ${galaxy.colorKey ?: "默认"}", t.bodySmall, color = p.ink2)
                FolioNote("附近的游离星　${facts.nearbyDriftingCount} 颗")
                FolioNote("近 30 天召回　${facts.recallCount30d} 次")
                FolioRule()
                IText("最近变化", t.title, color = p.ink)
                if (facts.recentChanges.isEmpty()) {
                    IText("最近没有 Galaxy 变化。", t.bodySmall, color = p.ink2)
                } else {
                    facts.recentChanges.forEach { change ->
                        Column(
                            Modifier.fillMaxWidth().ledgerEntry(p),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            IText(changeSummary(change), t.bodySmall, color = p.ink)
                            Mono(
                                Instant.ofEpochMilli(change.createdAt)
                                    .atZone(zone)
                                    .toLocalDate()
                                    .toString(),
                                color = p.ink2,
                                micro = true,
                            )
                        }
                    }
                }
                FolioAction(
                    "查看全部变化",
                    { onViewAllChanges?.invoke() },
                    enabled = onViewAllChanges != null,
                    modifier = Modifier.testTag("memory.galaxy.card.changes.all"),
                )

                FolioRule()
                IText("待决提议", t.title, color = p.ink)
                if (facts.pendingProposals.isEmpty()) {
                    IText("暂无待决提议。", t.bodySmall, color = p.ink2)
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
                    FolioAction(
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

/** The centre is a morphology symbol, not simulated member positions. The perimeter
 * measures only dormant members / all members. Never draw a ratio for an empty set. */
@Composable
private fun MorphologyPlate(facts: GalaxyCardFacts, modifier: Modifier) {
    val p = Infoset.palette
    Spacer(
        modifier.clearAndSetSemantics {}.drawWithCache {
            val r = size.minDimension * .44f
            val origin = Offset(size.width / 2f, size.height / 2f)
            val figure = Path()
            val kind = facts.morphology
            val traces = if (kind == GalaxyMorphology.SPIRAL) 2 else 3
            repeat(traces) { band ->
                for (n in 0..96) {
                    val t = n / 96f
                    val a = t * 2f * PI.toFloat()
                    val point = when (kind) {
                        GalaxyMorphology.SPIRAL -> {
                            val phi = a * 1.2f + band * PI.toFloat()
                            val scale = .07f + .66f * t
                            Offset(cos(phi) * scale, sin(phi) * scale * .75f)
                        }
                        GalaxyMorphology.ELLIPTICAL -> Offset(
                            cos(a) * (.74f - .18f * band),
                            sin(a) * (.36f - .09f * band)
                        )
                        GalaxyMorphology.RING -> Offset(cos(a), sin(a) * .76f) * (.69f - .08f * band)
                        GalaxyMorphology.DWARF -> Offset(cos(a), sin(a)) * (.36f - .10f * band)
                        GalaxyMorphology.IRREGULAR -> Offset(cos(a), sin(a)) *
                            (.52f - .10f * band + .12f * sin(3f * a) + .06f * cos(5f * a))
                    }
                    val at = origin + point * r
                    if (n == 0) figure.moveTo(at.x, at.y) else figure.lineTo(at.x, at.y)
                }
            }
            val hair = .75.dp.toPx()
            val bounds = Size(2f * r, 2f * r)
            val start = origin - Offset(r, r)
            onDrawBehind {
                drawCircle(p.lineFaint, r, origin)
                drawCircle(p.line2, r, origin, style = Stroke(hair))
                repeat(20) { tick ->
                    rotate(tick * 18f, origin) {
                        val reach = if (tick % 5 == 0) 5.dp.toPx() else 2.dp.toPx()
                        drawLine(p.ink2, origin - Offset(0f, r), origin - Offset(0f, r + reach), hair)
                    }
                }
                if (facts.memberCount > 0) {
                    drawArc(
                        p.accent,
                        -90f,
                        360f * facts.dormantRatio.toFloat(),
                        false,
                        start,
                        bounds,
                        style = Stroke(2.dp.toPx())
                    )
                }
                rotate(-26f, origin) {
                    drawPath(figure, p.accent, style = Stroke(1.25.dp.toPx()))
                    drawLine(p.line, origin - Offset(r, 0f), origin + Offset(r, 0f), hair)
                }
                if (facts.memberCount > 0 && kind != GalaxyMorphology.RING) drawCircle(p.ink, 2.dp.toPx(), origin)
            }
        },
    )
}
