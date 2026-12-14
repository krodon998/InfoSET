package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.*

internal data class OrbitAction(val icon: ImageVector, val label: String, val run: () -> Unit)

/** One stationary hit target per command. Only ink and the projected orbits move. */
@Composable
internal fun OrbitMenu(
    core: OrbitAction,
    satellites: List<OrbitAction>,
    delete: OrbitAction,
    dismiss: () -> Unit,
) {
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val count = satellites.size
    val reveal = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(still) {
        if (still) reveal.snapTo(1f) else reveal.animateTo(1f, tween(355))
    }
    DropdownMenu(
        expanded = true,
        onDismissRequest = dismiss,
        modifier = Modifier.width(304.dp),
        shape = RoundedCornerShape(40.dp),
        border = BorderStroke(.8.dp, p.line),
        containerColor = p.sheet,
        tonalElevation = 0.dp,
        shadowElevation = 14.dp,
    ) {
        Box(Modifier.size(304.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val r = 112.dp.toPx()
                val u = reveal.value
                halo(center, r * 1.34f, p.accent, .14f)
                for (i in 0..2) {
                    val radius = r * (if (i == 0) 1f else .55f + i * .066f)
                    val offset = Offset(radius, radius)
                    drawArc(p.line, -90f + 109f * i, 360f * u, false, center - offset, Size(radius * 2, radius * 2), style = Stroke(.65.dp.toPx()))
                }
                for (i in 0 until 96) {
                    val radial = Offset(nodeX(i, 96), nodeY(i, 96))
                    val d = if (i % 8 == 0) .066f else .018f
                    drawLine(p.line2, center + radial * (r * .74f), center + radial * (r * (.74f + d)), .6.dp.toPx(), alpha = u)
                    if (i % 3 == 0) {
                        drawCircle(p.accent, (.45f + i % 5 * .14f).dp.toPx(), center + radial * (r * (.36f + .014f * (i * 17 % 16))), alpha = .54f * u)
                    }
                }
                val a = Offset(nodeX(0, 1), nodeY(0, 1))
                fourStar(center + a * (r * .55f), 5.dp.toPx(), p.accent, u, p.glow)
                fourStar(center - a * (r * .55f), 3.dp.toPx(), p.accent, u)
            }
            (satellites + core).forEachIndexed { i, action ->
                val primary = i == count
                val source = remember(action.label) { MutableInteractionSource() }
                val held by source.collectIsPressedAsState()
                val lift = animateFloatAsState(if (held) 1f else 0f, if (still) snap() else spring(.78f, 580f), label = "Orbit contact")
                val radial = if (primary) Offset.Zero else Offset(nodeX(i, count), nodeY(i, count))
                val tangent = Offset(-radial.y, radial.x)
                if (!primary) {
                    Canvas(Modifier.matchParentSize()) {
                        val t = lift.value.coerceIn(0f, 1f)
                        if (t < .001f) return@Canvas
                        val target = center + radial * 112.dp.toPx()
                        val bend = center + radial * 54.dp.toPx() + tangent * 48.dp.toPx()
                        val arc = Path().apply {
                            moveTo(center.x, center.y)
                            quadraticTo(bend.x, bend.y, target.x, target.y)
                        }
                        drawPath(arc, p.accent, alpha = t * .72f, style = Stroke(1.25.dp.toPx()))
                        val star = center * ((1f - t) * (1f - t)) + bend * (2f * (1f - t) * t) + target * (t * t)
                        fourStar(star, 8.dp.toPx(), p.accent, t, p.glow)
                        halo(target, 57.dp.toPx(), p.accent, t * .30f)
                    }
                }
                Box(
                    Modifier.absoluteOffset((radial.x * 112).dp, (radial.y * 112).dp)
                        .size(if (primary) 70.dp else 72.dp, if (primary) 70.dp else 58.dp)
                        .clickable(source, GlassPress(still, p.accent), role = Role.Button) {
                            dismiss()
                            action.run()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.graphicsLayer {
                            val k = if (primary) 1f else (reveal.value * 1.25f - .25f * i / count).coerceIn(0f, 1f)
                            alpha = k
                            val delta = (tangent * 24.dp.toPx() - radial * 46.dp.toPx()) * (1f - k)
                            translationX = delta.x
                            translationY = delta.y
                            scaleX = .68f + .32f * k
                            scaleY = scaleX
                        }.hairlineGlass(RoundedCornerShape(if (primary) 50 else 39), p, tint = .91f, elevation = if (primary) 6.dp else 2.dp)
                            .then(if (primary) Modifier.size(68.dp) else Modifier.size(66.dp, 54.dp)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                    ) {
                        Icon(action.icon, null, Modifier.size(if (primary) 23.dp else 19.dp), tint = p.accent)
                        Text(action.label, style = MaterialTheme.typography.labelSmall, color = p.ink, maxLines = 1)
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 22.dp), color = p.lineFaint)
        TextButton(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = {
                dismiss()
                delete.run()
            },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) {
            Icon(delete.icon, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(delete.label)
        }
    }
}
