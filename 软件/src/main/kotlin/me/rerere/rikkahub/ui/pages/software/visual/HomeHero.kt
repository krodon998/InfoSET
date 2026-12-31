package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * 此间 hero. One core, six Titius–Bode orbits, a graduated ring, the abyss column falling from
 * the top of the screen into the core, a halftone moon fragment and named nodes for the
 * places one can go from home. The first frame of this composable (ambient clock at rest) is the
 * target the converter ribbon lands on; keep [HomeHeroSpec] in sync with opening.js homeFrame().
 */

object HomeHeroSpec {
    /** Height of the title row under the status bar. */
    val HeaderHeight = 64.dp
    fun heroHeight(width: Dp): Dp = (width * 1.0f).coerceIn(300.dp, 430.dp)

    /** Far orbit radius as a fraction of min(width·.41, height·.45). */
    fun farR(widthPx: Float, heroHeightPx: Float) = minOf(widthPx * .41f, heroHeightPx * .45f)
    internal fun nodeChipLeft(requestedX: Float, layoutWidth: Int, chipWidth: Int, margin: Float): Int {
        val freeWidth = (layoutWidth - chipWidth).coerceAtLeast(0).toFloat()
        val inset = minOf(margin, freeWidth / 2f)
        return requestedX.coerceIn(inset, freeWidth - inset).roundToInt()
    }

    const val CenterY = .5f

    /** Rest phases for reduced motion: the binary star split across the core, meridians at 25°. */
    const val RestBinary = .62f
    const val RestSpin = .44f
}

/** A place reachable from home, drawn as a node on one orbit and repeated as an annotation. */
data class HomeNode(
    val label: String,
    val orbit: HomeOrbit,
    val angleDeg: Float,
    val glyph: Glyph,
    val badgeCount: Int = 0,
    val onClick: () -> Unit,
) {
    val gold get() = orbit == HomeOrbit.Habitat
}

@Composable
fun HomeHero(
    dateLabel: String,
    nodes: List<HomeNode>,
    onCore: () -> Unit,
    caption: String,
    statusInset: Dp,
    modifier: Modifier = Modifier,
    columnTopFromItem: Dp = 0.dp,
    /** 0 on the frame the converter hands over (only what the WebView drew), 1 when settled. */
    furniture: Float = 1f,
    activityTitle: String? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val env = Infoset.env
    val daylight = rememberDaylight()
    val coreTouch = remember { MutableInteractionSource() }
    val pressed by coreTouch.collectIsPressedAsState()
    val focused by coreTouch.collectIsFocusedAsState()
    val pressure by animateFloatAsState(
        if (pressed) 1f else 0f,
        if (env.reducedMotion || env.thermalSevere || env.lowGpu) tween(0)
        else if (pressed) InfosetMotion.press() else InfosetMotion.release(),
    )
    var touching by remember { mutableStateOf(false) }
    var hasFocus by remember { mutableStateOf(false) }
    val ambient by rememberAmbientSeconds(paused = touching || hasFocus || env.lowGpu || env.thermalSevere)
    val clock = if (env.reducedMotion) 0f else ambient
    val glints = remember { List(34) { i -> Offset(((i * 47 + 7) % 101) / 101f, ((i * 73 + 9) % 97) / 97f) } }
    val density = LocalDensity.current
    // The AGSL body (if any) develops after arrival so the converter's last frame (gradient core)
    // hands over without a jump.
    val shaderIn = remember { androidx.compose.animation.core.Animatable(if (env.reducedMotion) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(env.shaders != null, env.reducedMotion) {
        if (env.reducedMotion) {
            shaderIn.snapTo(1f)
        } else if (env.shaders != null) {
            shaderIn.animateTo(1f, tween(1400, delayMillis = 700, easing = InfosetMotion.Std))
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Navigation lookahead can collapse the departing home to zero width for one frame.
        if (constraints.maxWidth == 0) return@BoxWithConstraints
        val widthDp = maxWidth
        val heroH = HomeHeroSpec.heroHeight(widthDp)
        val large = env.fontScale >= 1.3f || widthDp < 300.dp
        val heroTop = statusInset + HomeHeroSpec.HeaderHeight + (if (large) 22.dp else 26.dp) * furniture
        val widthPx = with(density) { widthDp.toPx() }
        val heroHPx = with(density) { heroH.toPx() }
        val heroTopPx = with(density) { heroTop.toPx() }
        val g = HeroGeometry(
            center = Offset(widthPx / 2, heroTopPx + heroHPx * HomeHeroSpec.CenterY),
            farR = HomeHeroSpec.farR(widthPx, heroHPx),
            top = heroTopPx,
            bottom = heroTopPx + heroHPx,
        )
        val spin = HomeHeroSpec.RestSpin + clock * TAU / 30f
        val binary = HomeHeroSpec.RestBinary + clock * TAU / 160f
        val breath = sin(clock * TAU / 6f)
        val core =
            g.core * mix(1f, 1.63f, furniture) * (1f + (if (env.reducedMotion || env.lowGpu) 0f else .065f) * pressure)
        val mesh = remember(p, env.lowGpu) { HomeOrbitMesh(p, env.lowGpu) }
        val radii = remember(g.farR) { g.radii }
        val planes = HomeOrbit.entries.mapIndexed { i, orbit -> OrbitPlane(g, orbit, radii[i + 1], furniture, clock) }
        val planets = nodes.map { node -> planes[node.orbit.ordinal].planet(node.angleDeg) }
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier.fillMaxWidth().height(heroTop + heroH).skyLoupe(heroTopPx)
                    .onFocusChanged { hasFocus = it.hasFocus }.focusGroup()
                    .pointerInput(Unit) {
                        try {
                            awaitPointerEventScope {
                                while (true) {
                                    touching =
                                        awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                                }
                            }
                        } finally {
                            touching = false
                        }
                    }
            ) {
                Ornament(Modifier.fillMaxSize()) {
                    val colTop = -columnTopFromItem.toPx() + (statusInset + 9.dp).toPx() * furniture
                    abyssColumn(
                        g.center.x,
                        colTop,
                        g.center.y,
                        g.columnWidth * mix(1f, 1.45f, furniture),
                        p,
                        glints,
                        twinkle = clock,
                        feather = furniture
                    )
                    if (furniture > 0f) {
                        halo(g.center, g.farR * 1.18f, p.glow.copy(alpha = if (p.night) .14f else .45f), furniture)
                        if (pressure > 0f) {
                            halo(g.center, core * 3.4f, p.accent.copy(alpha = .29f), pressure)
                        }
                    }
                    // The header, orbit and core share one registration grid.
                    val faint = p.lineFaint.copy(alpha = .055f)
                    drawLine(faint, Offset(0f, g.center.y), Offset(size.width, g.center.y), .7.dp.toPx())
                    drawLine(faint, Offset(22.dp.toPx(), heroTopPx), Offset(22.dp.toPx(), size.height), .7.dp.toPx())
                    drawLine(
                        faint,
                        Offset(size.width - 22.dp.toPx(), heroTopPx),
                        Offset(size.width - 22.dp.toPx(), size.height),
                        .7.dp.toPx()
                    )
                    drawLine(p.lineFaint, Offset(g.center.x, colTop), Offset(g.center.x, g.bottom), .8.dp.toPx())
                    drawLine(p.lineFaint, Offset(0f, heroTopPx), Offset(size.width, heroTopPx), .8.dp.toPx())
                    if (furniture < 1f) {
                        orbits(g, p, ink = 1f - furniture)
                        tickRing(g.center, g.farR, p, alpha = 1f - furniture)
                        if (furniture == 0f) {
                            nodes.forEachIndexed { i, node ->
                                orbitNode(planets[i].position, p, if (node.gold) p.gold else p.accent)
                            }
                        }
                    }
                    meridian(g.center, g.farR * 1.11f, daylight, p, furniture, pressure)
                    if (furniture > 0f && !env.lowGpu && !env.thermalSevere) {
                        for (i in nodes.indices) {
                            val body = planets[i]
                            val node = nodes[i]
                            val plane = planes[node.orbit.ordinal]
                            val color = if (node.gold) p.gold else p.accent
                            val emphasis = if (node.badgeCount > 0) 1f else .55f
                            val front = if (body.depth < 0f) .44f else .85f
                            var prev = body.position
                            for (j in 1..14) {
                                val trail = plane.planet(node.angleDeg - j * 1.54f).position
                                val glow = (1f - j / 15f) * emphasis * front * furniture
                                drawLine(color, prev, trail, (1.2f + glow * 3f).dp.toPx(), alpha = glow * .47f)
                                prev = trail
                            }
                            if (node.badgeCount > 0 || (node.gold && !activityTitle.isNullOrBlank())) {
                                val phase = .5f + .5f * sin(clock * 2.77f + i)
                                halo(body.position, (13f + phase * 9f).dp.toPx(), color, furniture * .52f)
                            }
                        }
                    }
                    mesh.update(planes, nodes, density.density)
                    mesh.draw(this, near = false, alpha = furniture)
                    binaryStar(g.center, core * 1.84f, core * .71f, binary, p, front = false)
                    drawOval(
                        p.line2.copy(alpha = .5f),
                        Offset(g.center.x - core * 1.84f, g.center.y - core * .71f),
                        Size(core * 3.68f, core * 1.42f),
                        style = Stroke(.75.dp.toPx())
                    )
                    aireCore(g.center, core, p, spin = spin, breath = breath, body = env.shaders?.brush(
                        ShaderKind.CoreGlobe,
                        g.center.x - core,
                        g.center.y - core,
                        core * 2,
                        core * 2,
                        clock,
                        p.night
                    ), ringTilt =
                        -.32f + .17f * sin(phase(clock, 42f)),
                        bodyAlpha = if (env.shaders == null) 1f else shaderIn.value,
                        detail = if (env.lowGpu) .7f else 1f,
                    )
                    binaryStar(g.center, core * 1.84f, core * .71f, binary, p, front = true)
                    val rim = core * 1.32f
                    drawArc(
                        p.accent.copy(alpha = .82f * furniture),
                        -76f + phase(clock, 28f) * 360f / TAU,
                        128f + pressure * 32f,
                        false,
                        Offset(g.center.x - rim, g.center.y - rim),
                        Size(2f * rim, 2f * rim),
                        style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round)
                    )
                    mesh.draw(this, near = true, alpha = furniture)
                }
                Row(
                    Modifier.fillMaxWidth().offset(y = statusInset).padding(horizontal = 22.dp, vertical = 4.dp)
                        .graphicsLayer { alpha = furniture },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlateTitle("此间", "Here", Modifier.weight(1f))
                    if (!large) IText(dateLabel, t.label, color = p.ink2)
                }
                if (large) {
                    IText(
                        dateLabel,
                        t.label,
                        Modifier.offset(y = statusInset + 64.dp).padding(horizontal = 22.dp),
                        color = p.ink2
                    )
                }
                // core hit target
                val coreDp = with(density) { (g.core * 2.6f * mix(1f, 1.63f, furniture)).toDp() }.coerceAtLeast(56.dp)
                Box(
                    Modifier
                        .offset {
                            IntOffset((g.center.x - coreDp.toPx() / 2).roundToInt(), (g.center.y -
                                coreDp.toPx() / 2).roundToInt())
                        }
                        .size(coreDp)
                        .focusRing(focused, CircleShape)
                        .clip(CircleShape)
                        .clickable(coreTouch, indication = null, role = Role.Button, onClick = onCore)
                        .semantics { contentDescription = "Aire 的核心 · 与 Aire 聊天" }
                )
                if (!large && furniture > 0f) {
                    HomeOrbitLabels(nodes, planets, g.center, core, heroTop, furniture)
                }
            }
            if (large) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
                    nodes.chunked(if (env.fontScale > 1.7f || widthDp < 340.dp) 1 else 2).forEach { pair ->
                        Row {
                            pair.forEach { node -> NodeLabel(node, Modifier.weight(1f)) }
                        }
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp).graphicsLayer { alpha = furniture },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (caption.isNotBlank()) IText(caption, t.label, color = p.ink2)
                val habitat = nodes.firstOrNull { it.orbit == HomeOrbit.Habitat }
                if (habitat != null && !activityTitle.isNullOrBlank()) {
                    QuietAction("去栖所 · $activityTitle", habitat.onClick)
                }
            }
        }
    }
}

@Composable
internal fun NodeLabel(n: HomeNode, modifier: Modifier = Modifier) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .heightIn(min = 48.dp)
            .pressSink(source)
            .focusRing(focused, shape)
            .clip(shape)
            .clickable(source, indication = null, role = Role.Button, onClick = n.onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val metal = if (n.gold) p.gold else p.accent
        val capsule = RoundedCornerShape(50)
        IText(
            n.label,
            t.label.copy(fontSize = 13.sp, color = p.ink, letterSpacing = 0.sp),
            Modifier.background(
                Brush.horizontalGradient(listOf(p.paper.copy(alpha = .94f), p.base.copy(alpha = .82f))),
                capsule
            )
                .border(
                    .75.dp,
                    Brush.horizontalGradient(listOf(p.gold.copy(alpha = .32f), p.line, metal.copy(alpha = .65f))),
                    capsule
                )
                .padding(horizontal = 10.dp, vertical = 5.dp),
            maxLines = 1
        )
        if (n.badgeCount > 0) {
            Box(
                Modifier.size(18.dp).clip(CircleShape).background(p.accent),
                contentAlignment = Alignment.Center,
            ) {
                IText(
                    if (n.badgeCount > 99) "99+" else n.badgeCount.toString(),
                    t.micro,
                    color = p.base,
                )
            }
        }
    }
}

/** Entry annotations under the hero, two columns on phones, one at large font scale. */
@Composable
fun HomeAnnotations(items: List<Triple<HomeNode, String, String?>>, modifier: Modifier = Modifier) {
    val env = Infoset.env
    val columns = if (env.fontScale >= 1.3f || items.size == 1) 1 else 2
    Column(modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { (node, title, sub) ->
                    Annotation(
                        category = node.label,
                        title = title,
                        sub = sub,
                        modifier = Modifier.weight(1f),
                        onClick = node.onClick,
                    )
                }
                if (row.size < columns) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Suppress("unused")
private fun angle(a: Float) = Offset(cos(a), sin(a))

@Composable
fun ColumnSpacer(h: Dp) = Spacer(Modifier.height(h).widthIn(min = 1.dp))
