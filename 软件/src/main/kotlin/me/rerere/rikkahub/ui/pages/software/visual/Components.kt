package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** BasicText with Infoset defaults. Material Text is avoided so nothing inherits MD3 colour. */
@Composable
fun IText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    BasicText(
        text,
        modifier,
        style = if (color != Color.Unspecified) style.copy(color = color) else style,
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else overflow,
    )
}

/** Keep the Chinese name and date/action slots intact before fitting a script signature. */
@Composable
internal fun PlateTitle(
    title: String,
    signature: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    titleModifier: Modifier = Modifier,
) {
    val type = Infoset.type
    val scale = Infoset.env.fontScale
    val name = if (compact) type.section else type.heading
    val script = if (compact) type.script.copy(fontSize = type.script.fontSize * .70f) else type.script
    BoxWithConstraints(modifier) {
        val measure =
            (title.length * name.fontSize.value + signature.length * script.fontSize.value * .55f + 16f) * scale
        val fits = maxWidth.value >= measure
        Row(verticalAlignment = Alignment.CenterVertically) {
            IText(title, name, titleModifier.semantics { heading() }, maxLines = 1)
            if (fits) {
                Spacer(Modifier.width(9.dp))
                IText(
                    signature,
                    script,
                    Modifier.clearAndSetSemantics { },
                    color = Infoset.palette.accent,
                    maxLines = 1
                )
            }
        }
    }
}

/** Uppercase mono technical caption: `AIRE · ACTIVE · SINCE 08:31`. */
@Composable
fun Mono(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, micro: Boolean = false) {
    val t = Infoset.type
    IText(text.uppercase(), if (micro) t.micro else t.mono, modifier, color, maxLines = 1)
}

/** Identity: 隐 = cobalt, Aire = gold (Atlas §2.4). */
@Composable
fun IdentityDot(aire: Boolean, modifier: Modifier = Modifier, size: Dp = 6.dp) {
    val p = Infoset.palette
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val c = if (aire) p.gold else p.accent
        drawCircle(c.copy(alpha = .28f), this.size.minDimension)
        drawCircle(c, this.size.minDimension / 2)
    }
}

/** Glass reacts to the original control's input, without changing its layout or hit area. */
@Composable
fun Modifier.pressSink(source: MutableInteractionSource): Modifier =
    indication(source, GlassPress(
        Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere ||
            me.rerere.rikkahub.ui.pages.software.systemReducedMotion(),
        Infoset.palette.accent,
    ))

/** A named return keeps the origin visible beside the circular mailbox control. */
@Composable
fun BackPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    RoundBack(onClick, "返回$label", modifier, destination = label)
}

/** One painted circle inside a separate 48dp target, shared by search and back.
 * No Material ripple, polygon shadow or indication stroke over the glass. */
@Composable
internal fun ToolFace(
    source: MutableInteractionSource,
    diameter: Dp,
    alwaysGlass: Boolean = false,
    restrainedPull: Boolean = false,
    content: @Composable () -> Unit,
) {
    val p = Infoset.palette
    val pressed by source.collectIsPressedAsState()
    val lift = animateFloatAsState(
        if (pressed) 1f else 0f,
        if (Infoset.env.reducedMotion || Infoset.env.lowGpu) snap() else spring(.78f, 650f),
        label = "Tool light",
    )
    Box(
        Modifier.size(diameter)
            .indication(source, GlassPress(
                Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere,
                p.accent,
                restrainedPull = restrainedPull,
            )).clip(CircleShape)
            .drawWithCache {
                val edge = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = if (p.night) .48f else .95f), p.line, p.accent.copy(alpha = .41f))
                )
                val pane = Brush.linearGradient(
                    listOf(p.sheet.copy(alpha = .80f), p.base.copy(alpha = .54f), p.sheet.copy(alpha = .83f))
                )
                val glow = Brush.radialGradient(
                    listOf(p.accent.copy(alpha = .20f), Color.Transparent),
                    Offset(size.width * .30f, size.height * .25f),
                    size.minDimension,
                )
                val stroke = Stroke(.82.dp.toPx())
                onDrawBehind {
                    val depth = lift.value.coerceIn(0f, 1f)
                    val glass = if (alwaysGlass) 1f else depth
                    if (glass <= .001f) return@onDrawBehind
                    drawCircle(pane, alpha = glass)
                    drawCircle(glow, alpha = depth)
                    val turn = 36f * depth
                    drawArc(
                        Color(0xFF81D9FF),
                        138f + turn,
                        49f,
                        false,
                        alpha = .9f * depth,
                        style = Stroke(2.6.dp.toPx()),
                    )
                    drawArc(
                        Color(0xFFAE99FF),
                        316f + turn,
                        42f,
                        false,
                        alpha = .82f * depth,
                        style = Stroke(2.3.dp.toPx()),
                    )
                    lensHighlights(size.width * (.43f + depth * .15f), .97f * depth)
                    drawCircle(
                        edge,
                        radius = size.minDimension * .5f - stroke.width / 2f,
                        style = stroke,
                        alpha = glass
                    )
                }
            },
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
fun RoundBack(
    onBack: () -> Unit,
    label: String = "返回",
    modifier: Modifier = Modifier,
    destination: String? = null,
    diameter: Dp = 40.dp,
    alwaysGlass: Boolean = false,
) {
    val p = Infoset.palette
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
            .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onBack)
            .semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        ToolFace(source, diameter, alwaysGlass = alwaysGlass, restrainedPull = true) { GlyphIcon(Glyph.Back, p.ink, size = 16.dp) }
        if (destination != null) {
            IText(destination, Infoset.type.label.copy(color = p.ink2), Modifier.clearAndSetSemantics { })
        }
    }
}

@Composable
internal fun RoundSearch(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.size(48.dp).clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        ToolFace(source, 40.dp) { GlyphIcon(Glyph.Search, Infoset.palette.ink, size = 20.dp) }
    }
}

@Composable
fun SurfaceSettingsButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.size(48.dp)
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(Glyph.Settings, Infoset.palette.ink, Modifier.pressSink(source), size = 22.dp)
    }
}

/** A quiet text action with a 48dp target. */
@Composable
fun QuietAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Color.Unspecified,
    onLongClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val interactionModifier = if (onLongClick == null) {
        Modifier.clickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        )
    } else {
        Modifier.combinedClickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onLongClick = onLongClick,
            onClick = onClick,
        )
    }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .pressSink(source)
            .focusRing(focused)
            .clip(RoundedCornerShape(12.dp))
            .then(interactionModifier)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading?.invoke()
        IText(label, t.action, color = if (!enabled) {
            p.ink3
        } else if (color != Color.Unspecified) {
            color
        } else {
            p.accent
        })
    }
}

/** Primary action: a filled cobalt capsule. Used once per screen at most (send / publish). */
@Composable
fun PrimaryCapsule(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .pressSink(source)
            .focusRing(focused, shape)
            .clip(shape)
            .then(
                if (enabled) {
                    Modifier.background(
                        Brush.verticalGradient(listOf(Color(0xFF395EE6), Color(0xFF284CCF), Color(0xFF1C37A6)))
                    ).border(
                        .8.dp,
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = .54f), Color.White.copy(alpha = .09f))),
                        shape
                    )
                } else {
                    Modifier.background(p.ink4)
                }
            )
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        IText(label, t.title, color = if (enabled) Color.White else p.ink2)
    }
}

/** Four-layer annotation: number (mono cobalt) → category (mono grey) → title (宋) → sub. */
@Composable
fun Annotation(
    number: String? = null,
    category: String,
    title: String,
    sub: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    accent: Color = Color.Unspecified,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        modifier
            .heightIn(min = 48.dp)
            .pressSink(source)
            .focusRing(focused)
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (onClick !=
                    null) {
                    Modifier.clickable(source, indication = null, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (number !=
            null) {
            IText(number, t.number, Modifier.width(22.dp).padding(top = 2.dp), color = if (accent !=
                Color.Unspecified) {
                accent
            } else {
                p.accent
            })
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Mono(category, micro = true)
            IText(
                title,
                t.body.copy(fontSize = t.body.fontSize * .98f, lineHeight = t.body.lineHeight * .82f),
                maxLines = 2
            )
            sub?.let { IText(it, t.mono.copy(letterSpacing = t.mono.letterSpacing * .6f), maxLines = 2) }
        }
        trailing?.let {
            Spacer(Modifier.width(8.dp))
            it()
        }
    }
}

/** Section heading: 宋体 title + mono caption, with a metal rule above. */
@Composable
fun SectionHead(
    title: String,
    caption: String,
    modifier: Modifier = Modifier,
    script: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(1.dp).clearAndSetSemantics { }) {
            metalRule(Offset(0f, size.height / 2), Offset(size.width, size.height / 2), p)
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IText(title, t.section, Modifier.semantics { heading() })
                    script?.let {
                        IText(
                            it,
                            t.script.copy(fontSize = t.script.fontSize * .78f),
                            color = p.accent,
                        )
                    }
                }
                if (caption.isNotBlank()) Mono(caption, micro = true)
            }
            trailing()
        }
    }
}

/** Decorative canvas helper that never enters the accessibility tree. */
@Composable
fun Ornament(modifier: Modifier, draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    Canvas(modifier.clearAndSetSemantics { }, onDraw = draw)
}

/** A labelled region for screen readers that hides decorative children. */
fun Modifier.described(text: String): Modifier = semantics { contentDescription = text }
