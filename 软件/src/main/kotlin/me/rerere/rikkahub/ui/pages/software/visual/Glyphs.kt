package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Hairline glyphs built from the orbit grammar's basic shapes (circle, arc, dot, star, fold). */
enum class Glyph { Heart, Reply, Star, Envelope, Door, Spiral, Moment, River, Core, Book, Seal, Back, Arrow, Menu, Settings, Search, Import, Pen, Trash }

@Composable
fun GlyphIcon(glyph: Glyph, color: Color, modifier: Modifier = Modifier, size: Dp = 16.dp, filled: Boolean = false) {
    Canvas(modifier.size(size).clearAndSetSemantics { }) { drawGlyph(glyph, color, filled) }
}

fun DrawScope.drawGlyph(glyph: Glyph, color: Color, filled: Boolean = false) {
    val s = size.minDimension
    val k = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun p(x: Float, y: Float) = Offset(x * s, y * s)
    when (glyph) {
        Glyph.Settings -> {
            val outline = Path().apply {
                for (i in 0 until 6) {
                    val a = i * Math.PI / 3
                    val x = (.5f + .42f * cos(a).toFloat()) * s
                    val y = (.5f + .42f * sin(a).toFloat()) * s
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            drawPath(outline, color, style = k)
            drawCircle(color, .14f * s, p(.5f, .5f), style = k)
        }
        Glyph.Menu -> {
            for (y in listOf(.25f, .5f, .75f)) drawLine(color, p(.13f, y), p(.87f, y), k.width, StrokeCap.Round)
        }
        Glyph.Search -> {
            drawCircle(color, .28f * s, p(.42f, .41f), style = k)
            drawLine(color, p(.64f, .63f), p(.88f, .87f), k.width, StrokeCap.Round)
        }
        Glyph.Import -> {
            drawLine(color, p(.5f, .1f), p(.5f, .66f), k.width, StrokeCap.Round)
            drawLine(color, p(.28f, .46f), p(.5f, .68f), k.width, StrokeCap.Round)
            drawLine(color, p(.5f, .68f), p(.72f, .46f), k.width, StrokeCap.Round)
            drawLine(color, p(.14f, .86f), p(.86f, .86f), k.width, StrokeCap.Round)
        }
        Glyph.Trash -> {
            drawLine(color, p(.15f, .25f), p(.85f, .25f), k.width, StrokeCap.Round)
            drawLine(color, p(.39f, .12f), p(.61f, .12f), k.width, StrokeCap.Round)
            val bin = Path().apply {
                moveTo(.23f * s, .26f * s)
                lineTo(.28f * s, .88f * s)
                lineTo(.72f * s, .88f * s)
                lineTo(.77f * s, .26f * s)
            }
            drawPath(bin, color, style = k)
            for (x in listOf(.42f, .58f)) drawLine(color, p(x, .41f), p(x, .71f), k.width, StrokeCap.Round)
        }
        Glyph.Pen -> {
            val nib = Path().apply {
                moveTo(.12f * s, .88f * s)
                lineTo(.2f * s, .63f * s)
                lineTo(.69f * s, .14f * s)
                quadraticTo(.77f * s, .07f * s, .86f * s, .17f * s)
                quadraticTo(.92f * s, .25f * s, .83f * s, .33f * s)
                lineTo(.35f * s, .81f * s)
                close()
            }
            drawPath(nib, color, style = k)
        }
        Glyph.Heart -> {
            val path = Path().apply {
                moveTo(.5f * s, .84f * s)
                cubicTo(.12f * s, .58f * s, .06f * s, .34f * s, .22f * s, .22f * s)
                cubicTo(.34f * s, .13f * s, .46f * s, .2f * s, .5f * s, .32f * s)
                cubicTo(.54f * s, .2f * s, .66f * s, .13f * s, .78f * s, .22f * s)
                cubicTo(.94f * s, .34f * s, .88f * s, .58f * s, .5f * s, .84f * s)
                close()
            }
            if (filled) drawPath(path, color) else drawPath(path, color, style = k)
        }
        Glyph.Reply -> {
            val path = Path().apply {
                moveTo(.38f * s, .22f * s)
                lineTo(.14f * s, .45f * s)
                lineTo(.38f * s, .68f * s)
                moveTo(.16f * s, .45f * s)
                quadraticTo(.78f * s, .42f * s, .86f * s, .82f * s)
            }
            drawPath(path, color, style = k)
        }
        Glyph.Star -> {
            val path = Path()
            for (j in 0 until 10) {
                val a = -Math.PI / 2 + j * Math.PI / 5
                val r = if (j % 2 == 0) .42f else .18f
                val x = (.5f + cos(a).toFloat() * r) * s
                val y = (.53f + sin(a).toFloat() * r) * s
                if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            if (filled) drawPath(path, color) else drawPath(path, color, style = k)
        }
        Glyph.Envelope -> {
            drawRect(color, p(.1f, .24f), Size(.8f * s, .54f * s), style = k)
            drawPath(Path().apply {
                moveTo(.1f * s, .24f * s)
                lineTo(.5f * s, .56f * s)
                lineTo(.9f * s, .24f * s)
            }, color, style = k)
            drawCircle(color, .07f * s, p(.5f, .58f))
        }
        Glyph.Door -> {
            drawPath(Path().apply {
                moveTo(.24f * s, .88f * s)
                lineTo(.24f * s, .38f * s)
                quadraticTo(.24f * s, .12f * s, .5f * s, .12f * s)
                quadraticTo(.76f * s, .12f * s, .76f * s, .38f * s)
                lineTo(.76f * s, .88f * s)
            }, color, style = k)
            drawLine(color, p(.12f, .88f), p(.88f, .88f), k.width)
            drawCircle(color, .04f * s, p(.64f, .56f))
        }
        Glyph.Spiral -> {
            val path = Path()
            for (i in 0..60) {
                val th = i / 60f * 3.2f * Math.PI.toFloat()
                val r = .03f * exp(.22f * th)
                val x = (.5f + cos(th) * r) * s
                val y = (.5f + sin(th) * r) * s
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = k)
            drawCircle(color, .05f * s, p(.78f, .3f))
        }
        Glyph.Moment -> {
            drawLine(color, p(.22f, .5f), p(.78f, .5f), k.width)
            drawCircle(color, .1f * s, p(.22f, .5f))
            drawCircle(color, .1f * s, p(.78f, .5f), style = k)
        }
        Glyph.River -> {
            drawLine(color, p(.24f, .1f), p(.24f, .9f), k.width)
            drawCircle(color, .06f * s, p(.24f, .34f))
            drawCircle(color, .06f * s, p(.24f, .66f))
            drawLine(color, p(.4f, .34f), p(.86f, .34f), k.width)
            drawLine(color, p(.4f, .66f), p(.72f, .66f), k.width)
        }
        Glyph.Core -> {
            drawCircle(color, .2f * s, p(.5f, .5f), style = k)
            drawArc(color, 200f, 140f, false, p(.08f, .08f), Size(.84f * s, .84f * s), style = k)
            drawArc(color, 20f, 140f, false, p(.08f, .08f), Size(.84f * s, .84f * s), style = k)
            drawCircle(color, .05f * s, p(.5f, .5f))
        }
        Glyph.Book -> {
            drawPath(Path().apply {
                moveTo(.5f * s, .26f * s)
                quadraticTo(.3f * s, .16f * s, .1f * s, .22f * s)
                lineTo(.1f * s, .8f * s)
                quadraticTo(.3f * s, .74f * s, .5f * s, .84f * s)
                quadraticTo(.7f * s, .74f * s, .9f * s, .8f * s)
                lineTo(.9f * s, .22f * s)
                quadraticTo(.7f * s, .16f * s, .5f * s, .26f * s)
                lineTo(.5f * s, .84f * s)
            }, color, style = k)
        }
        Glyph.Seal -> {
            drawCircle(color, .32f * s, p(.5f, .5f), style = k)
            drawPath(Path().apply {
                moveTo(.5f * s, .3f * s)
                lineTo(.7f * s, .5f * s)
                lineTo(.5f * s, .7f * s)
                lineTo(.3f * s, .5f * s)
                close()
            }, color, style = k)
        }
        Glyph.Back -> drawPath(Path().apply {
            moveTo(.62f * s, .2f * s)
            lineTo(.32f * s, .5f * s)
            lineTo(
                .62f * s,
                .8f * s
            )
        }, color, style = k)
        Glyph.Arrow -> {
            drawLine(color, p(.24f, .76f), p(.76f, .24f), k.width)
            drawPath(Path().apply {
                moveTo(.38f * s, .24f * s)
                lineTo(.76f * s, .24f * s)
                lineTo(.76f * s, .62f * s)
            }, color, style = k)
        }
    }
}
