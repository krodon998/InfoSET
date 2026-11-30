package me.rerere.rikkahub.ui.pages.software

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun HomeOrbit(
    openChat: () -> Unit,
    openHabitat: () -> Unit,
    openMailbox: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < .4f
    val blue = if (dark) Color(0xFFAFBEFF) else Color(0xFF344FD1)
    val navy = if (dark) Color(0xFFA4B5EE) else Color(0xFF273469)
    val mist = if (dark) Color(0xFF1B2341) else Color(0xFFE9EDFC)
    val date = DateFormat.getDateInstance(DateFormat.FULL).format(Date())
    val glints = remember { List(24) { i -> Offset(((i * 47 + 7) % 101) / 101f, ((i * 73 + 9) % 97) / 97f) } }
    val motion = if (ValueAnimator.areAnimatorsEnabled()) {
        val movement = rememberInfiniteTransition(label = "星核")
        movement.animateFloat(0f, 1f, infiniteRepeatable(tween(48000, easing = LinearEasing)), label = "双星")
    } else null
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("此间", Modifier.weight(1f).semantics { heading() }, fontFamily = FontFamily.Serif,
                color = scheme.onSurface, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Medium)
            Text(date, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        }
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val height = (maxWidth * .83f).coerceIn(204.dp, 326.dp)
            Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val c = center
                    val outer = minOf(size.width * .43f, size.height * .455f)
                    val core = outer * (.055f / .28f)
                    val strip = core * 2.95f
                    val hair = .7.dp.toPx()
                    drawRect(Brush.verticalGradient(listOf(navy.copy(alpha = .90f), blue.copy(alpha = .27f), Color.Transparent)),
                        Offset(c.x - strip / 2, 0f), Size(strip, size.height))
                    glints.forEach { p ->
                        drawCircle(Color.White.copy(alpha = .56f * (1f - p.y)), .65.dp.toPx(), Offset(c.x + (p.x - .5f) * strip, p.y * size.height))
                    }
                    drawLine(blue.copy(alpha = .29f), Offset(c.x, 0f), Offset(c.x, size.height), hair)
                    drawLine(blue.copy(alpha = .14f), Offset(0f, c.y), Offset(size.width, c.y), hair)
                    for (f in listOf(1f, .5714f, .3571f, .25f)) drawCircle(blue.copy(alpha = if (f == 1f) .43f else .19f), outer * f, c, style = Stroke(hair))
                    for (i in 0 until 60) {
                        val a = i * PI / 30
                        val v = Offset(cos(a).toFloat(), sin(a).toFloat())
                        val len = if (i % 5 == 0) 4.dp.toPx() else 1.5.dp.toPx()
                        drawLine(blue.copy(alpha = .38f), c + v * outer, c + v * (outer + len), hair)
                    }
                    val angle = (motion?.value ?: 0f) * PI * 2
                    val dx = cos(angle).toFloat() * core * 1.84f
                    val dy = sin(angle).toFloat() * core * .71f
                    drawOval(blue.copy(alpha = .39f), Offset(c.x - core * 1.84f, c.y - core * .71f),
                        Size(core * 3.68f, core * 1.42f), style = Stroke(hair))
                    fun satellite(front: Boolean) {
                        for (s in listOf(-1, 1)) if ((dy * s >= 0) == front)
                            drawCircle(if (s > 0) blue else Color(0xFFC19F60), if (s > 0) 3.8.dp.toPx() else 2.4.dp.toPx(), c + Offset(dx * s, dy * s))
                    }
                    satellite(false)
                    drawCircle(Brush.radialGradient(listOf(blue.copy(alpha = .28f), Color.Transparent), c, core * 2.0f), core * 2.0f, c)
                    drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFB8C8FF), Color(0xFF6480D6), Color(0xFF243364)),
                        c - Offset(core * .28f, core * .32f), core * 1.5f), core, c)
                    val globe = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, core)) }
                    clipPath(globe) {
                        for (j in 1..3) {
                            val rx = core * abs(cos(angle + j * PI / 4)).toFloat().coerceAtLeast(.025f)
                            drawOval(Color.White.copy(alpha = .56f), Offset(c.x - rx, c.y - core), Size(rx * 2, core * 2), style = Stroke(hair))
                        }
                        for (j in -2..2) {
                            val yy = c.y + j * core * .38f
                            drawOval(Color.White.copy(alpha = .43f), Offset(c.x - core * 1.05f, yy - core * .12f),
                                Size(core * 2.1f, core * .24f), style = Stroke(hair))
                        }
                    }
                    val star = Path().apply {
                        for (j in 0 until 8) {
                            val a = j * PI / 4 - PI / 2
                            val rad = when { j % 2 == 1 -> core * .09f; j % 4 == 0 -> core * .69f; else -> core * .39f }
                            val x = c.x + cos(a).toFloat() * rad
                            val y = c.y + sin(a).toFloat() * rad
                            if (j == 0) moveTo(x, y) else lineTo(x, y)
                        }
                        close()
                    }
                    drawPath(star, Color.White)
                    satellite(true)
                    for (sign in listOf(-1f, 1f)) {
                        val x = c.x + sign * outer * .78f
                        val y = c.y - outer * .625f
                        drawCircle(mist, 5.dp.toPx(), Offset(x, y))
                        drawCircle(blue.copy(.6f), 5.dp.toPx(), Offset(x, y), style = Stroke(hair))
                        drawCircle(blue, 2.dp.toPx(), Offset(x, y))
                    }
                }
                Box(Modifier.size((height * .23f).coerceAtLeast(48.dp)).clip(CircleShape)
                    .clickable(role = Role.Button, onClick = openChat).semantics { contentDescription = "与 Aire 聊天" })
                Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(top = height * .19f),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    OrbitLabel("信箱", blue, scheme.surface, openMailbox)
                    OrbitLabel("栖所", blue, scheme.surface, openHabitat)
                }
            }
        }
    }
}

@Composable
private fun OrbitLabel(label: String, ink: Color, paper: Color, open: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 62.dp).clip(RoundedCornerShape(16.dp))
        .clickable(role = Role.Button, onClick = open), contentAlignment = Alignment.Center) {
        Surface(shape = CircleShape, color = paper.copy(alpha = .92f)) {
            Text(label, Modifier.padding(horizontal = 10.dp, vertical = 3.dp), color = ink,
                fontFamily = FontFamily.Serif, style = MaterialTheme.typography.labelLarge)
        }
    }
}
