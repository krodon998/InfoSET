package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.cos
import kotlin.math.sin

/** A tabletop seen from a movable eye. Camera drag is local; opening the paper uses the actual task route. */
@Composable
internal fun DeskView(titles: List<String>, count: Int, close: () -> Unit, open: () -> Unit) {
    val still = Infoset.env.let { it.lowGpu || it.reducedMotion || it.thermalSevere }
    val type = Infoset.type
    val palette = Infoset.palette
    val night = palette.night
    val paper = if (night) Color(0xFFDCD8C9) else Color(0xFFFFF8EA)
    val ink = Color(0xFF302D2B)
    val backdrop = if (night) Color(0xFF171B23) else Color(0xFFD9D4C8)
    val tabletop = if (night) Color(0xFF575052) else Color(0xFFB8AA95)
    val shade = if (night) Color(0xFF25242A) else Color(0xFF80766D)
    var eye by remember { mutableStateOf(Offset.Zero) }
    var held by remember { mutableStateOf(false) }
    val yaw by animateFloatAsState(eye.x, if (held || still) snap() else spring(.78f, 135f), label = "桌面转向")
    val pitch by animateFloatAsState(eye.y, if (held || still) snap() else spring(.78f, 135f), label = "桌面俯仰")
    val mesh = remember { Path() }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().testTag("habitat.desk.scene").background(backdrop)
            .pointerInput(still) {
                if (!still) detectDragGestures(onDragStart = { held = true },
                    onDragCancel = { held = false; eye = Offset.Zero },
                    onDragEnd = { held = false; eye = Offset.Zero }) { change, delta ->
                    change.consume()
                    eye = Offset((eye.x + delta.x / size.width * 1.7f).coerceIn(-.52f, .52f),
                        (eye.y + delta.y / size.height).coerceIn(-.25f, .25f))
                }
            }) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val scale = minOf(w * .57f, h * .45f)
                val cosy = cos(yaw)
                val siny = sin(yaw)
                val tilt = .88f + pitch
                val ct = cos(tilt)
                val st = sin(tilt)
                fun at(x: Float, y: Float, z: Float): Offset {
                    val d = x * siny + z * cosy
                    val f = scale * 3.8f / (3.8f - d * ct - y * st)
                    return center + Offset(x * cosy - z * siny, d * st - y * ct) * f
                }
                fun face(a: Offset, b: Offset, c: Offset, d: Offset, start: Color, end: Color) {
                    mesh.reset()
                    mesh.moveTo(a.x, a.y)
                    mesh.lineTo(b.x, b.y)
                    mesh.lineTo(c.x, c.y)
                    mesh.lineTo(d.x, d.y)
                    mesh.close()
                    drawPath(mesh, Brush.linearGradient(listOf(start, end), a, c))
                }
                val light = at(-.86f, .51f, -.68f)
                val warm = Color(0xFFFFCE7C)
                drawRect(Brush.radialGradient(listOf(if (night) Color(0xFF55504A) else Color(0xFFF1E7CF), backdrop), light, scale * 2f))
                val oak = if (night) Color(0xFF544D4B) else Color(0xFF94816C)
                face(at(-1.5f, 0f, -1.53f), at(1.5f, 0f, -1.53f), at(1.5f, 0f, 1.27f),
                    at(-1.5f, 0f, 1.27f), tabletop, shade)
                for (i in -40..35) {
                    val z = i * .036f
                    drawLine(if (i % 8 == 0) ink.copy(.27f) else Color.White.copy(.07f),
                        at(-1.5f, 0f, z), at(1.5f, 0f, z), density * .85f)
                }
                face(at(-1.5f, 0f, 1.27f), at(1.5f, 0f, 1.27f), at(1.5f, -.12f, 1.27f),
                    at(-1.5f, -.12f, 1.27f), oak, shade)
                // Project the window's jambs onto the tabletop before drawing its
                // inhabitants. Their angle changes with the desk camera.
                for (i in 0..1) {
                    val x = -.1f + i*.72f
                    face(at(x, .003f, -1.48f), at(x+.48f,.003f,-1.48f),
                        at(x-.12f,.003f,1.25f), at(x-.72f,.003f,1.25f),
                        Color(0xFFE9F0ED).copy(.35f), Color(0xFFFFEAC8).copy(.06f))
                }
                drawCircle(Brush.radialGradient(listOf(warm.copy(.46f), Color.Transparent), light, scale * 1.42f),
                    scale * 1.42f, light)
                val foot = at(-.86f, 0f, -.68f)
                drawCircle(ink, scale * .17f, foot)
                drawLine(warm, foot, light, scale * .032f)
                drawCircle(Brush.radialGradient(listOf(Color.White, warm, oak), light, scale * .17f),
                    scale * .17f, light)
                for (i in 0..2) {
                    val y = .035f + i * .08f
                    val x = .61f - i * .04f
                    face(at(x, y, -1.28f), at(x + .55f, y, -1.28f), at(x + .55f, y, -.54f),
                        at(x, y, -.54f), Color(0xFF486487), Color(0xFF1E2736))
                    face(at(x, y, -.54f), at(x + .55f, y, -.54f), at(x + .55f, y - .054f, -.54f),
                        at(x, y - .054f, -.54f), paper, Color(0xFF957E66))
                }
                drawLine(warm, at(.72f, .05f, -.33f), at(.85f, .05f, .54f), .035f * scale)
                drawLine(ink, at(.72f, .05f, -.33f), at(.82f, .05f, .34f), .042f * scale)
            }
            Column(Modifier.align(Alignment.Center).fillMaxWidth(.68f).widthIn(max = 440.dp)
                .heightIn(max = 360.dp).graphicsLayer {
                    rotationX = -12f + pitch * 35f
                    rotationY = -yaw * 42f
                    rotationZ = -4f + yaw * 20f
                    cameraDistance = 11f * density
                    shadowElevation = 16.dp.toPx()
                    shape = RoundedCornerShape(6.dp)
                    clip = true
                }.background(Brush.linearGradient(listOf(paper, Color(0xFFEEDDBB))))
                .testTag("habitat.desk.tasks").clickable(role = Role.Button, onClickLabel = "打开待办", onClick = open)
                .verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                IText("待办 · " + count, type.section, color = ink)
                if (count == 0) IText("暂无待办", type.body, color = ink)
                titles.take(4).forEach {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(ink.copy(.18f)))
                    IText(it, type.body, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IText("翻开待办", type.action, color = Color(0xFF344A70))
            }
            TextButton(onClick = close, modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp)) {
                IText("回到栖所", type.action, color = if (night) paper else ink)
            }
        }
    }
}
