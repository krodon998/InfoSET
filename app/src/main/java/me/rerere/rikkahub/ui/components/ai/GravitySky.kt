package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

internal const val RELEASE_SECONDS = 2.16f
internal const val RELAX_SECONDS = .39f

internal data class GravityBeat(
    val mass: Float,
    val flow: Float,
    val weight: Float,
    val core: Float,
    val flash: Float,
    val emerge: Float,
    val lift: Float,
    val wave: Float,
    val opacity: Float,
    val intake: Float,
)

/**
 * Use measured context whenever available. The fallback only drives the drawing; it is never shown
 * as a token count or billed usage. A checkpoint starts a fresh window.
 */
internal fun contextMass(usage: Float?, count: Int): Float =
    usage?.takeIf { it.isFinite() && it >= 0f }?.coerceAtMost(1f)
        ?: (1f - exp(-count.coerceAtLeast(0) / 42f))

/**
 * The same well is on screen before and during the request. A long wait saturates, never advancing
 * the release. Failure and cancellation can only relax the surface.
 */
internal fun gravityBeat(
    elapsed: Float,
    outcome: Boolean?,
    since: Float,
    initial: Float = 0f,
): GravityBeat {
    val t = if (outcome == true) since else 0f
    val relaxation = if (outcome == false) window(since, 0f, RELAX_SECONDS) else 0f
    val grow = 1f - exp(-.82f * elapsed.coerceAtLeast(0f))
    val seed = initial.coerceIn(0f, 1f) * .83f
    val fill = seed + (.948f - seed) * grow
    val grip = window(t, .015f, .36f)
    val mass = fill + (1f - fill) * grip
    val weight =
        (.88f * mass * mass + .12f * grip) * (1f - window(t, .39f, .855f)) * (1f - relaxation)
    val flow = .69f * elapsed + .61f * (elapsed - grow / .82f) + .57f * grip
    return GravityBeat(
        mass,
        flow,
        weight,
        (1f + .085f * window(t, 0f, .16f)) * (1f - window(t, .18f, .454f)),
        window(t, .315f, .443f) - window(t, .475f, .89f),
        window(t, .43f, .92f) + .15f * (window(t, .52f, .81f) - window(t, .81f, 1.18f)),
        window(t, .43f, 1.46f),
        1f - (1f - ((t - .39f) / 1.17f).coerceIn(0f, 1f)).pow(2.35f),
        (1f - relaxation) * (1f - window(t, 1.65f, RELEASE_SECONDS)),
        (1f - relaxation) * (1f - window(t, .08f, .36f)),
    )
}

internal fun GravityBeat.diameterScale() = (.325f + .66f * mass) * core

internal fun GravityBeat.altitude(seconds: Float) =
    (.37f - .74f * mass) * (1f - lift) +
        .52f * lift +
        (.067f * (1f - mass) + .06f * lift) * sin(seconds * 2.49f)

private val silver = Color(0xffeff5ff)
private val iris = Color(0xffa4b1d1)
private val midnight = Color(0xff131629)
private val porcelain = Color(0xfffdf6e9)

/** Image of the far side of the gas sheet: light climbs above the silhouette
 * and joins the same returning wings rather than circling it like a planet ring.
 * The unequal limbs give the small, stationary checkpoint one readable exposure. */
private fun bentGas(at: Offset, r: Float, span: Float, sheet: Float): Path = Path().apply {
    fun x(v: Float) = at.x + r * v
    fun y(v: Float) = at.y + r * v
    val reach = span / r
    val shoulder = .13f + .13f * sheet
    val crest = 1.04f + sheet * .19f
    moveTo(x(-reach), y(-.016f))
    cubicTo(x(-1.64f),y(-.14f - shoulder), x(-1.28f),y(-.21f - shoulder), x(-1.06f),y(-.45f - shoulder))
    cubicTo(x(-.86f),y(-.88f - shoulder), x(-.53f),y(-crest), x(-.17f),y(-crest))
    cubicTo(x(.37f),y(-crest), x(.76f),y(-.88f - shoulder), x(1.01f),y(-.47f - shoulder))
    cubicTo(x(1.25f),y(-.16f - shoulder), x(1.66f),y(-.08f - shoulder), x(reach),y(-.012f))
}


/** A tilted disk in two depth passes, with a separate lensed image above the horizon.
 * All coordinates are derived from the real checkpoint radius and orientation. */
internal fun DrawScope.accretion(
    at: Offset,
    r: Float,
    a: Float,
    mass: Float,
    opacity: Float,
    tint: Color,
    longitude: Float = 0f,
    pitch: Float = 0f,
    reserve: Float = 0f,
    newborn: Float = 0f,
    small: Boolean = false,
) {
    if (r < 1f || opacity <= .01f) return
    val view = diskProjection(r, mass, a, longitude, pitch, reserve, newborn)
    val span = view.span
    val resolved = !small && r >= 11.dp.toPx()
    val ice = Color(0xffe5eefc)
    val amber = Color(0xffffebc9)
    val palePaper = tint.luminance() < .35f
    // The returning gas is dark on paper, but its muted redshift must still
    // separate from graphite chat surfaces at tiny marker sizes.
    val copper = if (palePaper) Color(0xffb16b59) else Color(0xffd6ae97)
    val steel = if (palePaper) Color(0xff4d5875) else Color(0xffa2b7d8)
    val back = Brush.horizontalGradient(
        0f to steel.copy(0f), .17f to steel, .50f to copper.copy(.65f),
        .83f to copper.copy(.91f), 1f to copper.copy(0f),
        startX = at.x - span, endX = at.x + span,
    )
    val front = Brush.horizontalGradient(
        0f to steel.copy(0f), .13f to steel, .27f to ice, .48f to porcelain,
        .78f to amber, .90f to copper, 1f to copper.copy(0f),
        startX = at.x - span, endX = at.x + span,
    )
    val lens = Brush.linearGradient(listOf(ice, steel, copper.copy(.62f)),
        at - Offset(r, r), at + Offset(r, r * .4f))
    val hair = max(.33.dp.toPx(), r * .012f)
    rotate(view.heading, at) {
        // A low-scattering halo: nearly transparent at the outside, not an extra planet.
        val haze = 1.43f * r
        drawCircle(Brush.radialGradient(
            0f to Color.Transparent, .65f to Color.Transparent,
            .72f to steel.copy(.24f), .85f to steel.copy(.065f), 1f to Color.Transparent,
            center = at, radius = haze,
        ), haze, at, opacity)
        // Far plane is physically hidden by the horizon. The optical echo is above it.
        val rear = diskStrand(at, span, view.bend * FAR_BEND)
        drawPath(rear, back, .28f * opacity, style = Stroke(r * .14f))
        drawPath(rear, back, .78f * opacity, style = Stroke(hair))
        // The low-inclination gas plane is still resolved outside both sides of the
        // shadow, even when the moving checkpoint docks to its compact marker.
        for (i in 0..(if (resolved) 3 else 2)) {
            val w = span * (.77f + .08f * i)
            val h = r * (.46f + .09f * i)
            drawArc(back, 180f, 180f, false, at - Offset(w, h), Size(w * 2f, h * 2f),
                alpha = (.82f - i * .067f) * opacity,
                style = Stroke(max(hair, r * if (resolved) .018f else .046f)))
        }
        // At 10dp the previous thin returning ellipses collapsed into a Saturn
        // outline. Give the receding sheet a broad lensed shoulder: cool-white
        // approach at the left, warm, less luminous gas returning at the right.
        val gasTone = Brush.horizontalGradient(
            0f to steel.copy(0f), .16f to steel.copy(.68f),
            .32f to (if (palePaper) Color(0xff697996) else Color(0xffc4d4ff)),
            .45f to (if (palePaper) Color(0xffa28b80) else Color(0xfffff1d6)),
            .66f to copper, .87f to copper.copy(.61f), 1f to copper.copy(0f),
            startX = at.x - span, endX = at.x + span,
        )
        val arch = bentGas(at, r, span, .32f)
        drawPath(arch, gasTone, .21f * opacity, style = Stroke(max(hair * 2.5f, r * .25f)))
        drawPath(arch, gasTone, .74f * opacity, style = Stroke(max(hair * 1.5f, r * .097f)))
        val bands = if (resolved) 4 else 2
        for (i in 0..bands) {
            val sheet = i.toFloat() / bands
            drawPath(bentGas(at, r, span, sheet), gasTone, (.74f - .36f * sheet) * opacity,
                style = Stroke(max(hair * .8f, r * .016f)))
        }
        val echo = r * 1.075f
        drawArc(lens, 191f, 148f, false, at - Offset(echo, echo), Size(echo * 2, echo * 2),
            alpha = .67f * opacity, style = Stroke(max(hair * 1.3f, r * .027f), cap = StrokeCap.Round))
        if (resolved) {
            val outer = r * 1.15f
            drawArc(lens, 213f, 101f, false, at - Offset(outer, outer), Size(outer * 2, outer * 2),
                alpha = .26f * opacity, style = Stroke(hair, cap = StrokeCap.Round))
            drawArc(back, 190f, 158f, false, at - Offset(r * 1.72f, r * .49f),
                Size(r * 3.44f, r * .98f), alpha = .31f * opacity, style = Stroke(hair))
        }
        // Opaque shadow; the subtle redshifted right limb is an edge of the shadow,
        // rather than a shaded sphere with visible surface or spinning spikes.
        drawCircle(Color(0xff03050d), r, at, opacity)
        drawCircle(Brush.radialGradient(
            .0f to Color(0xff04060e), .72f to Color(0xff050811),
            .91f to Color(0xff101629), 1f to Color(0xff292637), center = at, radius = r,
        ), r, at, opacity)
        // Keep the upper caustic resolved just inside the event horizon. Its
        // inner half is light, not an anti-aliased fringe of the opaque shadow.
        val rimRadius = r * .955f
        drawArc(lens, 174f, 196f, false, at - Offset(rimRadius, rimRadius),
            Size(rimRadius * 2f, rimRadius * 2f), alpha = .94f * opacity,
            style = Stroke(max(hair, r * .060f), cap = StrokeCap.Round))
        drawArc(copper, -29f, 102f, false, at - Offset(r, r), Size(r * 2f, r * 2f),
            alpha = .65f * opacity, style = Stroke(hair, cap = StrokeCap.Round))
        // Near plane passes in front, with a broad softened band and a single resolved
        // white-hot ribbon. At toolbar size this remains legible as one optical crossing.
        val near = diskStrand(at, span, view.bend)
        drawPath(near, front, .17f * opacity, style = Stroke(r * .30f))
        drawPath(near, front, .45f * opacity, style = Stroke(r * .12f))
        if (resolved) {
            for (i in -2..2) {
                if (i == 0) continue
                val drift = sin(a * .72f + i) * r * .006f
                val filament = diskStrand(at + Offset(0f, i * r * .031f), span,
                    view.bend + i * r * .026f + drift)
                drawPath(filament, front, (.28f - abs(i) * .06f) * opacity, style = Stroke(hair * .7f))
            }
        }
        drawPath(near, front, opacity, style = Stroke(max(r * .039f, .64.dp.toPx()), cap = StrokeCap.Round))
        val point = at + view.limbCrossing(r)
        halo(point, r * (if (resolved) .23f else .18f), amber, .70f * opacity)
    }
}

private fun DrawScope.eject(at: Offset, r: Float, p: GravityBeat, tint: Color) {
    if (p.wave <= 0f || p.wave >= 1f) return
    val a = (1f - p.wave).pow(.83f)
    val reach = (p.wave * 3.50f + .12f) * r
    drawCircle(tint, reach, at, .48f * a, style = Stroke(r * .045f))
    drawCircle(Color.White, reach * 1.015f, at, a, style = Stroke(r * .015f))
    drawCircle(tint, reach * .86f, at, .46f * a, style = Stroke(r * .005f))
    for (i in 0 until 90) {
        val z = ((i * 61) % 97) / 97f
        val phi = 2.39996f * i + p.wave * (.56f - z)
        val unit = Offset(cos(phi), sin(phi))
        val tip = at + unit * reach * (.37f + .83f * z)
        val c = if (i % 3 == 0) silver else if (i % 2 == 0) iris else tint
        drawLine(c, tip - unit * r * (.046f + .52f * z) * a, tip, .004f * r, alpha = a)
        if (i % 7 == 0) fourStar(tip, r * .094f, porcelain, .95f * a)
        else drawCircle(c, r * (.007f + .023f * z), tip, a)
    }
}

/**
 * The cast shadow stays on the writing plane as the object rises. Its footprint shrinks and
 * sharpens on contact. No scene-sized bitmap, backdrop or dialog.
 */
private fun DrawScope.depression(
    at: Offset,
    r: Float,
    beat: GravityBeat,
    obscurity: Float,
    tint: Color,
) {
    if (r < 1f) return
    val contact = beat.weight
    val ground = at + Offset(.035f * r, r * (.95f + .19f * contact))
    val width = r * (1.02f + .42f * contact)
    scale(1.23f, .145f + .21f * contact, ground) {
        halo(ground, width * 1.36f, midnight, obscurity * (.29f + .43f * contact))
        halo(ground + Offset(0f, width * .54f), width * .75f, iris, obscurity * .36f * contact)
    }
    if (contact < .01f) return
    for (i in 0..4) {
        val x = r * (1.18f + i * .22f)
        val y = x * (.41f + contact * .16f)
        val pos = ground - Offset(0f, .42f * r)
        val rect = Rect(pos - Offset(x, y), Size(2 * x, 2 * y))
        val alpha = (.39f - i * .067f) * contact * obscurity
        drawArc(
            tint,
            20f,
            144f,
            false,
            rect.topLeft,
            rect.size,
            alpha,
            style = Stroke(.56.dp.toPx()),
        )
        drawArc(
            silver,
            35f,
            126f,
            false,
            rect.topLeft + Offset(0f, .98.dp.toPx()),
            rect.size,
            alpha,
            style = Stroke(.86.dp.toPx()),
        )
    }
}

internal fun DrawScope.formStar(
    pole: Offset,
    at: Offset,
    r: Float,
    p: GravityBeat,
    angle: Float,
    tint: Color,
    longitude: Float,
    pitch: Float,
    reserve: Float,
    touch: Float,
    landing: Offset? = null,
    docking: Float = 0f,
) {
    val pulse = 1f + .011f * sin(angle * 1.6f) + .04f * touch
    val radius = p.diameterScale() * r * pulse
    depression(pole, r, p, p.core.coerceAtMost(1f), tint)
    accretion(at, radius, angle, p.mass, 1f, tint, longitude, pitch, reserve)
    eject(at, r, p, tint)
    if (p.emerge > .01f) {
        val travel = if (landing == null) 0f else docking
        val seed = mix(r * p.emerge * (.49f - .14f * p.lift), CheckpointRadius.toPx(), travel)
        val birth = orbitPoint(at, landing ?: at, travel)
        val remnant = 1f - p.lift
        halo(birth, r * (.70f + .54f * remnant), silver, .58f * remnant)
        accretion(
            birth,
            seed,
            angle * .55f * (1f - travel),
            .04f * (1f - travel),
            1f,
            tint,
            longitude * (1f - travel),
            pitch * .25f * (1f - travel),
            0f,
            remnant,
            small = travel > .93f,
        )
        // The white flare belongs to the ring. It clears to reveal a small dark centre.
        if (seed > 1f) {
            val rad = seed * (1.18f + .11f * remnant)
            drawCircle(porcelain, rad, birth, .84f * remnant, style = Stroke(.051f * rad))
            val point = birth + Offset(-.75f, -.75f) * seed
            halo(point, seed * .53f, porcelain, .79f * (1f - travel))
            fourStar(point, seed * (.17f + .35f * remnant), Color.White, .98f)
        }
    }
    if (p.flash > .001f) {
        halo(at, 2.69f * r, iris, .87f * p.flash)
        halo(at, 1.65f * r, porcelain, p.flash)
        rotate(-12f, at) {
            fourStar(at, r * 1.46f, Color.White, p.flash)
            scale(1.8f, .18f, at) { halo(at, 1.23f * r, Color.White, p.flash) }
        }
    }
}
