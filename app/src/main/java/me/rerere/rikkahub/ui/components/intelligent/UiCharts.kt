package me.rerere.rikkahub.ui.components.intelligent

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.ai.intelligent.*

@Composable
internal fun SeriesView(scene: UiScene, node: UiNode, label: String, color: Color) {
    val data = remember(node, scene.vars) { runCatching { node.series(scene.vars) }.getOrNull() }
    if (data == null) {
        Text("请检查数值和坐标范围", style = MaterialTheme.typography.bodySmall)
        return
    }
    val ink = LocalContentColor.current
    val bars = node.type == "chart" && node.fields.str("mode") != "line"
    val labels = node.fields["labels"] as? JsonArray
    val legends = if (node.type == "chart") data.points.mapIndexed { i, point ->
        val name = labels?.getOrNull(i)?.let { scene.text(it) } ?: (i + 1).toString()
        name.take(32) + "  " + point?.y?.let { JsonPrimitive(it).display() }.orEmpty()
    } else listOf("x  ${data.left} … ${data.right}", "y  ${data.bottom} … ${data.top}")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelLarge)
        Canvas(Modifier.fillMaxWidth().height(188.dp).semantics {
            contentDescription = label.ifBlank { if (node.type == "plot") "函数图像" else "数据图表" }
        }) {
            fun x(value: Float) = data.x(value) * size.width
            fun y(value: Float) = data.y(value) * size.height
            clipRect {
                for (i in 0..8) {
                    val x = i / 8f * size.width
                    val y = i / 8f * size.height
                    drawLine(ink.copy(.07f), Offset(x, 0f), Offset(x, size.height))
                    drawLine(ink.copy(.07f), Offset(0f, y), Offset(size.width, y))
                }
                if (data.bottom <= 0f && data.top >= 0f)
                    drawLine(ink.copy(.36f), Offset(0f, y(0f)), Offset(size.width, y(0f)), 1.dp.toPx())
                if (data.left <= 0f && data.right >= 0f)
                    drawLine(ink.copy(.36f), Offset(x(0f), 0f), Offset(x(0f), size.height), 1.dp.toPx())
                val path = Path()
                var last: Float? = null
                for (point in data.points) {
                    if (point == null) { last = null; continue }
                    val px = x(point.x)
                    val py = y(point.y)
                    if (bars) {
                        val width = size.width * .67f / data.points.size
                        drawRect(color, Offset(px - width / 2f, minOf(py, y(0f))), Size(width, abs(py - y(0f))))
                    } else {
                        val previous = last
                        if (previous == null || (node.type == "plot" && abs(py - previous) > size.height)) path.moveTo(px, py)
                        else path.lineTo(px, py)
                        last = py
                        if (node.type == "chart") drawCircle(color, 3.dp.toPx(), Offset(px, py))
                    }
                }
                if (!bars) drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            legends.forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
        }
    }
}

@Composable
internal fun InkView(scene: UiScene, node: UiNode, label: String, color: Color) {
    val source = scene.vars.values.str(checkNotNull(node.bind)).orEmpty()
    val strokes = remember(source) { UiInk.read(source) }
    var drawing by remember(source) { mutableStateOf<List<UiPoint>>(emptyList()) }
    val latest by rememberUpdatedState(scene)
    val paper = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .32f)
    val full = strokes.size >= 64 || strokes.sumOf { it.size } >= 1400
    Column {
        if (label.isNotBlank()) Text(label)
        Canvas(Modifier.fillMaxWidth().height(214.dp).clip(RoundedCornerShape(16.dp)).background(paper)
            .semantics { contentDescription = label.ifBlank { "绘画画布" } }
            .pointerInput(source, scene.enabled, full) {
                if (!scene.enabled || full) return@pointerInput
                fun point(p: Offset) = UiPoint(p.x / size.width.coerceAtLeast(1), p.y / size.height.coerceAtLeast(1))
                detectDragGestures(
                    onDragStart = { drawing = listOf(point(it)) },
                    onDragCancel = { drawing = emptyList() },
                    onDragEnd = {
                        latest.bind(node, JsonPrimitive(UiInk.add(source, drawing)))
                        drawing = emptyList()
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        if (drawing.size < 1400) drawing = drawing + point(change.position)
                    },
                )
            }) {
            strokes.forEach { trace(it, color) }
            trace(drawing, color)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextButton(enabled = scene.enabled && strokes.isNotEmpty(), onClick = {
                scene.bind(node, JsonPrimitive(source.substringBeforeLast(';', "")))
            }) { Text("撤销一笔") }
            TextButton(enabled = scene.enabled && strokes.isNotEmpty(), onClick = {
                scene.bind(node, JsonPrimitive(""))
            }) { Text("清空") }
        }
        if (full) Text("画布已满，可以撤销一笔再画。", style = MaterialTheme.typography.bodySmall)
    }
}

private fun DrawScope.trace(points: List<UiPoint>, color: Color) {
    if (points.isEmpty()) return
    val path = Path()
    points.forEachIndexed { i, p ->
        if (i == 0) path.moveTo(p.x * size.width, p.y * size.height)
        else path.lineTo(p.x * size.width, p.y * size.height)
    }
    drawPath(path, color, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round))
}
