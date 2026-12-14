package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

data class CapabilitySector(val label: String, val active: Boolean, val risky: Boolean = false)

/** The inner segments reflect global grants only. Repository-specific grants stay in Connections. */
@Composable
fun CapabilityAtlas(
    sectors: List<CapabilitySector>,
    identity: String,
    auditCount: Int,
    modifier: Modifier = Modifier,
    codexConnected: Boolean = false,
    running: Boolean = false,
    onOpenPermissions: (() -> Unit)? = null,
    onOpenConnections: (() -> Unit)? = null,
) {
    ObservationSurface {
        val p = Infoset.palette
        val t = Infoset.type
        val env = Infoset.env
        val clock by rememberAmbientSeconds(.3f, paused = !running || env.lowGpu || env.thermalSevere)
        val states = sectors.map { sector ->
            animateFloatAsState(
                targetValue = if (sector.active) 1f else 0f,
                animationSpec = if (env.reducedMotion || env.lowGpu) snap() else InfosetMotion.orbit(),
                label = "capability",
            )
        }
        val active = sectors.count { it.active }
        val rim = RoundedCornerShape(26.dp)
        Column(
            modifier.fillMaxWidth().clip(rim)
                .background(Brush.verticalGradient(listOf(p.sheet, p.base, p.paper)))
                .border(.75.dp, Brush.linearGradient(listOf(p.line2, p.lineFaint, p.line)), rim)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    IText("全局授权", t.title)
                    Mono("ACTOR · AIRE / DADDY", color = p.ink2, micro = true)
                }
                IText("$active / ${sectors.size}", t.countdown, color = p.accent)
            }
            Box(
                Modifier.align(Alignment.CenterHorizontally).widthIn(max = 430.dp)
                    .fillMaxWidth().aspectRatio(1.18f)
                    .then(
                        if (onOpenPermissions != null) {
                            Modifier.clickable(role = Role.Button, onClickLabel = "查看权限", onClick = onOpenPermissions)
                        } else {
                            Modifier
                        },
                    )
                    .semantics { contentDescription = "能力图谱：${sectors.size} 项全局能力中 $active 项已授权" },
            ) {
                // The instrument plate never needs the changing frame time.
                Ornament(Modifier.fillMaxSize()) {
                    drawAtlasPlate(p, !env.lowGpu)
                }
                Ornament(Modifier.fillMaxSize()) {
                    val c = center
                    val r = size.minDimension * .438f
                    val span = 360f / sectors.size.coerceAtLeast(1)
                    val gap = minOf(span * .22f, 2.4f)
                    sectors.forEachIndexed { index, sector ->
                        val k = states[index].value.coerceIn(0f, 1f)
                        val radius = r * (.90f - .18f * k)
                        val start = -90f + index * span + gap / 2
                        val mid = (start + (span - gap) / 2) * TAU / 360f
                        val color = when {
                            sector.active && sector.risky -> p.gold
                            sector.active -> p.accent
                            else -> p.silver
                        }
                        drawArc(
                            color.copy(alpha = .32f + .68f * k),
                            start,
                            span - gap,
                            false,
                            Offset(c.x - radius, c.y - radius),
                            Size(radius * 2, radius * 2),
                            style = Stroke((1.2f + 5f * k).dp.toPx()),
                        )
                        if (k > .02f) {
                            val from = c.polar(r * .34f, mid)
                            val to = c.polar(radius - 5.dp.toPx(), mid)
                            drawLine(color.copy(alpha = .44f * k), from, lerp(from, to, k), .65.dp.toPx())
                            val pulse = if (running) (clock * .28f + index * .137f) % 1f else .76f
                            drawCircle(color.copy(alpha = .90f * k), 1.15.dp.toPx(), lerp(from, to, pulse * k))
                        }
                    }
                    if (!env.lowGpu && !env.thermalSevere) {
                        // Each authorised sector feeds one strand of the same magnetic field.
                        sectors.forEachIndexed { index, sector ->
                            val level = states[index].value.coerceIn(0f, 1f)
                            if (level <= .01f) return@forEachIndexed
                            val theta = orbitalAngle(index, sectors.size) + TAU * .5f / sectors.size
                            val light = if (sector.risky) p.gold else p.accent
                            val along = Offset(cos(theta), sin(theta))
                            val cross = Offset(-along.y, along.x)
                            val apex = c + along * (.69f * r)
                            val bend = (.10f + .04f * sin(clock * 1.7f + index)) * r * level
                            for (side in -1..1 step 2) {
                                var prev = c + along * (r * .19f)
                                for (step in 1..12) {
                                    val u = step / 12f
                                    val pos = c + along * (r * (.19f + .50f * u)) +
                                        cross * (side * bend * sin(u * TAU * .5f))
                                    drawLine(light, prev, pos, .64.dp.toPx(), alpha = .32f * level)
                                    prev = pos
                                }
                            }
                            if (running || sector.risky) {
                                halo(apex, 8.dp.toPx(), light, .47f * level)
                                fourStar(apex, 3.dp.toPx(), Color.White, level)
                            }
                        }
                    }
                    aireCore(
                        c,
                        r * .21f,
                        p,
                        spin = .4f + clock * TAU / 40f,
                        breath = sin(clock * TAU / 6f),
                        detail = if (env.lowGpu) .7f else 1f
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IdentityDot(aire = true)
                IText("最近审计 · $auditCount 条", t.label, Modifier.weight(1f))
                if (onOpenPermissions != null) QuietAction("查看权限", onOpenPermissions)
            }
            AtlasConnection("GitHub", identity, onOpenConnections)
            AtlasConnection("ChatGPT / Codex", if (codexConnected) "已连接" else "未连接", onOpenConnections)
        }
    }
}

@Composable
private fun AtlasConnection(label: String, value: String, onOpen: (() -> Unit)?) {
    val t = Infoset.type
    val p = Infoset.palette
    Column(Modifier.fillMaxWidth()) {
        Ornament(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp)) {
            drawLine(p.line, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
        }
        val interaction = if (onOpen == null) {
            Modifier
        } else {
            Modifier.clickable(role = Role.Button, onClickLabel = "查看连接", onClick = onOpen)
        }
        Row(
            Modifier.fillMaxWidth().then(interaction).heightIn(min = 48.dp).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IText(label, t.title, Modifier.weight(1f))
            IText(value, t.bodySmall, Modifier.weight(1f, fill = false), color = p.ink)
            if (onOpen != null) IText("›", t.title, color = p.accent)
        }
    }
}

private fun DrawScope.drawAtlasPlate(p: InfosetPalette, detail: Boolean) {
    val c = center
    val r = size.minDimension * .438f
    if (r < 1f) return
    halo(c, r * 1.25f, p.accent, .095f)
    if (detail) {
        val step = 16.dp.toPx()
        var x = c.x % step
        while (x < size.width) {
            drawLine(p.lineFaint, Offset(x, 0f), Offset(x, size.height), .5.dp.toPx())
            x += step
        }
        var y = c.y % step
        while (y < size.height) {
            drawLine(p.lineFaint, Offset(0f, y), Offset(size.width, y), .5.dp.toPx())
            y += step
        }
    }
    val hair = Stroke(.7.dp.toPx())
    drawCircle(p.line, r * .34f, c, style = hair)
    drawCircle(p.line2, r * .55f, c, style = hair)
    drawCircle(p.line, r * .72f, c, style = hair)
    drawCircle(
        p.line2,
        r * .84f,
        c,
        style = Stroke(.8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx()))),
    )
    tickRing(c, r, p, alpha = .85f, micro = detail)
    rotate(-24f, c) {
        val orbit = Size(r * 2.24f, r * .93f)
        drawOval(p.line2, c - Offset(orbit.width / 2f, orbit.height / 2f), orbit, style = hair)
        fourStar(c + Offset(orbit.width * .5f, 0f), 4.dp.toPx(), p.gold, glow = p.gold)
    }
    val pad = 3.dp.toPx()
    surveyCorners(Rect(pad, pad, size.width - pad, size.height - pad), p.line2)
}
