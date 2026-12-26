package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/*
 * Daddy Home · capability atlas (observation surface). Aire's actor core in the middle, every
 * capability a sector of the outer ring: an active grant is a solid arc wired to the core; a
 * revoked or never-granted one retracts outward and becomes dashed. Rings from inside out read
 * 身份 (account) → 授权 (grants) → 执行 (audit trail). Purely a reading of real grant state; the
 * switches below stay the only editor.
 */

data class CapabilitySector(val label: String, val active: Boolean, val risky: Boolean = false)

@Composable
fun CapabilityAtlas(sectors: List<CapabilitySector>, identity: String, auditCount: Int, modifier: Modifier = Modifier) {
    ObservationSurface {
        val p = Infoset.palette
        val t = Infoset.type
        val clock by rememberAmbientSeconds(0f)
        val states: List<State<Float>> = sectors.map { s ->
            animateFloatAsState(if (s.active) 1f else 0f, InfosetMotion.orbit(), label = "sector")
        }
        val active = sectors.count { it.active }
        Column(
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(p.base)
                .paperGrain(.05f, true)
                .padding(16.dp)
                .semantics { contentDescription = "能力图谱：${sectors.size} 项中 $active 项已授权，审计记录 $auditCount 条" },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    IText("身份 · 授权 · 执行", t.title)
                    Mono("ACTOR · AIRE · $active / ${sectors.size} GRANTED", micro = true)
                }
                IText("Daddy Home", t.script.copy(fontSize = t.script.fontSize * .7f, color = p.gold))
            }
            Box(Modifier.fillMaxWidth().aspectRatio(1.08f)) {
                Ornament(Modifier.fillMaxSize()) {
                    val c = Offset(size.width / 2, size.height / 2)
                    val R = minOf(size.width, size.height) * .44f
                    // blueprint grid
                    var gx = 0f
                    while (gx < size.width) { drawLine(p.lineFaint, Offset(gx, 0f), Offset(gx, size.height), .5.dp.toPx()); gx += 14.dp.toPx() }
                    var gy = 0f
                    while (gy < size.height) { drawLine(p.lineFaint, Offset(0f, gy), Offset(size.width, gy), .5.dp.toPx()); gy += 14.dp.toPx() }
                    surveyCorners(Rect(4.dp.toPx(), 4.dp.toPx(), size.width - 4.dp.toPx(), size.height - 4.dp.toPx()), p.line2)
                    // three layers
                    val layers = listOf(.30f to "身份", .58f to "授权", .86f to "执行")
                    layers.forEachIndexed { i, (f, _) ->
                        drawCircle(p.line.copy(alpha = if (i == 1) .9f else .55f), R * f, c, style = Stroke(.75.dp.toPx(),
                            pathEffect = if (i == 2) PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())) else null))
                    }
                    tickRing(c, R, p, alpha = .8f, micro = true, rotation = clock * .004f)
                    // sectors
                    val n = sectors.size.coerceAtLeast(1)
                    val gap = 2.2f
                    val span = 360f / n
                    sectors.forEachIndexed { i, s ->
                        val k = states[i].value
                        val start = -90f + i * span + gap / 2
                        val rr = R * (.72f + .2f * (1f - k))
                        val color = when {
                            s.risky && s.active -> p.gold
                            s.active -> p.accent
                            else -> p.ink3
                        }
                        drawArc(
                            color.copy(alpha = .35f + .65f * k),
                            start, span - gap, false,
                            Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2),
                            style = Stroke(
                                (2f + 5f * k).dp.toPx(),
                                cap = StrokeCap.Butt,
                                pathEffect = if (k < .5f) PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())) else null,
                            ),
                        )
                        // wire to the core when granted
                        if (k > .02f) {
                            val mid = (start + (span - gap) / 2) * kotlin.math.PI.toFloat() / 180f
                            val a = c.polar(R * .34f, mid)
                            val b = c.polar(rr - 4.dp.toPx(), mid)
                            drawLine(color.copy(alpha = .45f * k), a, lerp(a, b, k), .7.dp.toPx())
                            // a light packet travelling outward on active wires
                            val u = ((clock * .35f + i * .137f) % 1f)
                            if (k > .9f) drawCircle(color.copy(alpha = .8f), 1.4.dp.toPx(), lerp(a, b, u))
                        }
                    }
                    aireCore(c, R * .17f, p, spin = clock * TAU / 40f + .4f, breath = kotlin.math.sin(clock * TAU / 6f))
                }
                Row(Modifier.align(Alignment.BottomStart), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Mono("ID · $identity", micro = true)
                    Mono("AUDIT · $auditCount", micro = true)
                }
            }
        }
    }
}
