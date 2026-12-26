package me.rerere.rikkahub.ui.components.intelligent

import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.intelligent.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion

@Composable
internal fun VectorView(scene: UiScene, node: UiNode, label: String) {
    val src = node.fields.str("svg") ?: return
    val result by produceState<Result<UiVector>?>(null, src) {
        value = null
        value = withContext(Dispatchers.Default) { runCatching { parseUiVector(src) } }
    }
    val data = result?.getOrNull()
    if (data == null) {
        if (result != null) Text("这幅图使用了不支持的 SVG 内容", style = MaterialTheme.typography.bodySmall)
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val paths = remember(data) { data.shapes.associateWith { it.toPath() } }
    val env = Infoset.env
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere || systemReducedMotion()
    var playing by remember(data, still) { mutableStateOf(!still) }
    val elapsed = remember(data) { mutableDoubleStateOf(0.0) }
    if (data.animated && playing) LaunchedEffect(data) {
        val previous = elapsed.doubleValue
        val start = withFrameNanos { it }
        while (true) {
            val seconds = (withFrameNanos { it } - start) / 1e9
            if (previous + seconds - elapsed.doubleValue >= 1.0 / 30.0) elapsed.doubleValue = previous + seconds
            if (seconds >= 60.0) { playing = false; break }
        }
    }
    val ink = LocalContentColor.current
    val box = data.box
    val paint = remember(data) { Paint(Paint.ANTI_ALIAS_FLAG) }
    Column {
        if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelLarge)
        Canvas(
            Modifier.fillMaxWidth().heightIn(min = 88.dp, max = 360.dp)
                .aspectRatio((box[2] / box[3]).coerceIn(.65f, 4f))
                .semantics { contentDescription = label.ifBlank { "矢量图" } },
        ) {
            val scale = minOf(size.width / box[2], size.height / box[3])
            val canvas = drawContext.canvas.nativeCanvas
            val checkpoint = canvas.save()
            try {
                canvas.clipRect(0f, 0f, size.width, size.height)
                canvas.translate((size.width - box[2] * scale) / 2f, (size.height - box[3] * scale) / 2f)
                canvas.scale(scale, scale)
                canvas.translate(-box[0], -box[1])
                val v = scene.vars.copy(t = elapsed.doubleValue)
                data.shapes.forEach { shape -> shape.paint(canvas, paths[shape], paint, v, ink) }
            } finally { canvas.restoreToCount(checkpoint) }
        }
        if (data.animated) {
            TextButton(onClick = {
                if (!playing) elapsed.doubleValue = 0.0
                playing = !playing
            }) { Text(if (playing) "暂停动画" else "播放动画") }
        }
    }
}

private fun UiShape.toPath(): Path? {
    if (path.isEmpty()) return null
    val result = Path()
    var x = 0f
    var y = 0f
    var startX = 0f
    var startY = 0f
    for ((op, p) in path) {
        val dx = if (op.isLowerCase()) x else 0f
        val dy = if (op.isLowerCase()) y else 0f
        when (op.uppercaseChar()) {
            'M' -> {
                x = p[0] + dx; y = p[1] + dy
                startX = x; startY = y
                result.moveTo(x, y)
            }
            'H' -> { x = p[0] + dx; result.lineTo(x, y) }
            'V' -> { y = p[0] + dy; result.lineTo(x, y) }
            'L' -> { x = p[0] + dx; y = p[1] + dy; result.lineTo(x, y) }
            'Q' -> {
                x = p[2] + dx; y = p[3] + dy
                result.quadTo(p[0] + dx, p[1] + dy, x, y)
            }
            'C' -> {
                x = p[4] + dx; y = p[5] + dy
                result.cubicTo(p[0] + dx, p[1] + dy, p[2] + dx, p[3] + dy, x, y)
            }
            'Z' -> { result.close(); x = startX; y = startY }
        }
    }
    return result
}

private fun UiShape.paint(canvas: android.graphics.Canvas, path: Path?, brush: Paint, v: UiVars, ink: Color) {
    fun n(key: String, fallback: Float = 0f) = number(key, v, fallback)
    fun color(key: String, fallback: Color) = if (attrs[key] == "currentColor") ink else uiColor(attrs[key], fallback)
    val fill = color("fill", ink)
    val stroke = color("stroke", if (kind == "line") ink else Color.Transparent)
    val opacity = n("opacity", 1f).coerceIn(0f, 1f)
    val checkpoint = canvas.save()
    try {
        val x = n("x")
        val y = n("y")
        val cx = n("cx", x)
        val cy = n("cy", y)
        canvas.rotate(n("rotate"), cx, cy)
        for (outline in listOf(false, true)) {
            val tint = if (outline) stroke else fill
            if (tint.alpha == 0f || (!outline && kind == "line")) continue
            brush.style = if (outline) Paint.Style.STROKE else Paint.Style.FILL
            brush.strokeWidth = n("stroke-width", 1f).coerceIn(0f, 200f)
            brush.strokeCap = if (attrs["stroke-linecap"] == "round") Paint.Cap.ROUND else Paint.Cap.BUTT
            brush.strokeJoin = Paint.Join.ROUND
            brush.color = tint.copy(alpha = tint.alpha * opacity).toArgb()
            when (kind) {
                "path", "polygon", "polyline" -> if (path != null) canvas.drawPath(path, brush)
                "line" -> canvas.drawLine(n("x1"), n("y1"), n("x2"), n("y2"), brush)
                "circle" -> canvas.drawCircle(cx, cy, n("r").coerceAtLeast(0f), brush)
                "ellipse" -> canvas.drawOval(cx - n("rx"), cy - n("ry"), cx + n("rx"), cy + n("ry"), brush)
                "rect" -> canvas.drawRoundRect(x, y, x + n("width"), y + n("height"),
                    n("rx").coerceAtLeast(0f), n("ry", n("rx")).coerceAtLeast(0f), brush)
                "text" -> {
                    brush.textSize = n("font-size", 14f).coerceIn(1f, 180f)
                    brush.textAlign = when (attrs["text-anchor"]) {
                        "middle" -> Paint.Align.CENTER
                        "end" -> Paint.Align.RIGHT
                        else -> Paint.Align.LEFT
                    }
                    brush.isFakeBoldText = attrs["font-weight"] == "bold"
                    canvas.drawText(label, x, y, brush)
                }
            }
        }
    } finally { canvas.restoreToCount(checkpoint) }
}
