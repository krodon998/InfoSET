package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * 此间 hero. One core, six Titius–Bode orbits, a graduated ring, the abyss column falling from
 * the top of the screen into the core, a halftone moon fragment and numbered nodes for the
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
    val number: String,
    val label: String,
    val ring: Int,
    val angleDeg: Float,
    val glyph: Glyph,
    val gold: Boolean = false,
    val chip: ChipSide = ChipSide.Auto,
    val badgeCount: Int = 0,
    val onClick: () -> Unit,
)

enum class ChipSide { Auto, Below }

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
) {
    val p = Infoset.palette
    val t = Infoset.type
    val env = Infoset.env
    val clock by rememberAmbientSeconds(restPhase = 0f)
    val glints = remember { List(34) { i -> Offset(((i * 47 + 7) % 101) / 101f, ((i * 73 + 9) % 97) / 97f) } }
    val density = LocalDensity.current
    // The AGSL body (if any) develops after arrival so the converter's last frame (gradient core)
    // hands over without a jump.
    val shaderIn = remember { androidx.compose.animation.core.Animatable(if (env.reducedMotion) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(env.shaders != null) {
        if (env.shaders != null) shaderIn.animateTo(1f, androidx.compose.animation.core.tween(1400, delayMillis = 700, easing = InfosetMotion.Std))
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val widthDp = maxWidth
        val heroH = HomeHeroSpec.heroHeight(widthDp)
        val heroTop = statusInset + HomeHeroSpec.HeaderHeight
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
        val sway = sin(clock * TAU / 90f) * 5f
        val large = env.fontScale >= 1.3f
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(heroTop + heroH)) {
                Ornament(Modifier.fillMaxSize()) {
                    val colTop = -columnTopFromItem.toPx()
                    abyssColumn(g.center.x, colTop, g.center.y, g.columnWidth, p, glints, twinkle = clock)
                    halftoneMoon(Offset(size.width - 44.dp.toPx(), heroTopPx + 18.dp.toPx()), 34.dp.toPx(), p, alpha = .9f)
                    // structural lines: 3 vertical / 3 horizontal, faint
                    val faint = p.lineFaint
                    drawLine(faint, Offset(0f, g.center.y), Offset(size.width, g.center.y), .7.dp.toPx())
                    drawLine(faint, Offset(22.dp.toPx(), heroTopPx), Offset(22.dp.toPx(), size.height), .7.dp.toPx())
                    drawLine(faint, Offset(size.width - 22.dp.toPx(), heroTopPx), Offset(size.width - 22.dp.toPx(), size.height), .7.dp.toPx())
                    chartFan(Offset(18.dp.toPx(), g.bottom - 8.dp.toPx()), g.farR * .55f, -.3f, p, .8f)
                    orbits(g, p)
                    tickRing(g.center, g.farR, p, micro = false)
                    // orbit nodes
                    nodes.forEach { n ->
                        val a = (n.angleDeg + if (n.ring <= 3) sway else 0f) * PI.toFloat() / 180f
                        val pos = g.center.polar(g.radii[n.ring], a)
                        orbitNode(pos, p, if (n.gold) p.gold else p.accent, lit = 0f)
                    }
                    binaryStar(g.center, g.core * 1.84f, g.core * .71f, binary, p, front = false)
                    drawOval(p.line2.copy(alpha = .5f), Offset(g.center.x - g.core * 1.84f, g.center.y - g.core * .71f),
                        androidx.compose.ui.geometry.Size(g.core * 3.68f, g.core * 1.42f), style = androidx.compose.ui.graphics.drawscope.Stroke(.75.dp.toPx()))
                    aireCore(g.center, g.core, p, spin = spin, breath = breath, body = env.shaders?.brush(ShaderKind.CoreGlobe, g.center.x - g.core, g.center.y - g.core, g.core * 2, g.core * 2, clock, p.night), bodyAlpha = shaderIn.value)
                    binaryStar(g.center, g.core * 1.84f, g.core * .71f, binary, p, front = true)
                }
                // title row
                Row(
                    Modifier.fillMaxWidth().offset(y = statusInset).height(HomeHeroSpec.HeaderHeight).padding(horizontal = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        IText("此间", t.heading, Modifier.semantics { heading() })
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        if (!large) IText("Here & Now", t.script.copy(fontSize = t.script.fontSize * .78f))
                        Mono(dateLabel, micro = true)
                    }
                }
                // core hit target
                val coreDp = with(density) { (g.core * 2.6f).toDp() }.coerceAtLeast(56.dp)
                Box(
                    Modifier
                        .offset { IntOffset((g.center.x - coreDp.toPx() / 2).roundToInt(), (g.center.y - coreDp.toPx() / 2).roundToInt()) }
                        .size(coreDp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onCore)
                        .semantics { contentDescription = "Aire 的核心 · 与 Aire 聊天" }
                )
                // node chips
                if (furniture > 0f) nodes.forEach { n ->
                    val a = n.angleDeg * PI.toFloat() / 180f
                    val pos = g.center.polar(g.radii[n.ring], a)
                    Box(Modifier.graphicsLayer { alpha = furniture }) { NodeChip(n, pos, widthPx) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Mono(caption, Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 22.dp).graphicsLayer { alpha = furniture }, micro = true)
        }
    }
}

@Composable
private fun NodeChip(n: HomeNode, pos: Offset, widthPx: Float) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(50)
    // chips sit outside the node, pushed toward the nearer screen edge but kept on-screen
    val right = pos.x > widthPx / 2
    Layout(
        content = {
            Row(
                Modifier
                    .heightIn(min = 40.dp)
                    .pressSink(source)
                    .focusRing(focused, shape)
                    .clip(shape)
                    .clickable(source, indication = null, role = Role.Button, onClick = n.onClick)
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (right && n.chip != ChipSide.Below) Spacer(Modifier.size(6.dp))
                IText(n.number, t.number, color = if (n.gold) p.gold else p.accent)
                Box(Modifier.hairlineGlass(shape, p, elevation = 0.dp).padding(horizontal = 9.dp, vertical = 3.dp)) {
                    IText(n.label, t.label.copy(color = p.ink, fontFamily = Infoset.fonts.serif))
                }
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
        },
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val margin = 6.dp.toPx()
        val gap = 6.dp.toPx()
        val below = n.chip == ChipSide.Below
        val x = when {
            below -> pos.x - placeable.width / 2f
            right -> pos.x + gap
            else -> pos.x - gap - placeable.width
        }
        val y = if (below) pos.y + 3.dp.toPx() else pos.y - placeable.height / 2f
        val clampedX = HomeHeroSpec.nodeChipLeft(x, constraints.maxWidth, placeable.width, margin)
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(clampedX, y.roundToInt())
        }
    }
}

/** Numbered annotations under the hero, two columns on phones, one at large font scale. */
@Composable
fun HomeAnnotations(items: List<Triple<HomeNode, String, String?>>, modifier: Modifier = Modifier) {
    val env = Infoset.env
    val columns = if (env.fontScale >= 1.3f) 1 else 2
    Column(modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { (node, title, sub) ->
                    Annotation(
                        number = node.number,
                        category = node.label.let { categoryOf(it) },
                        title = title,
                        sub = sub,
                        modifier = Modifier.weight(1f),
                        onClick = node.onClick,
                        accent = if (node.gold) Infoset.palette.gold else Color.Unspecified,
                    )
                }
                if (row.size < columns) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun categoryOf(label: String) = when (label) {
    "信箱" -> "MAILBOX · 未来信"
    "栖所" -> "HABITAT · 生活痕迹"
    "记忆之宇" -> "UNIVERSE · 记忆"
    "Daddy Home" -> "DADDY HOME · 执行"
    "此刻" -> "MOMENT · 动态"
    else -> label
}

@Suppress("unused")
private fun angle(a: Float) = Offset(cos(a), sin(a))

@Composable
fun ColumnSpacer(h: Dp) = Spacer(Modifier.height(h).widthIn(min = 1.dp))
