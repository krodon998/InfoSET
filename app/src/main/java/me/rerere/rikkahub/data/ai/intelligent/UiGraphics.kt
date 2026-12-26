package me.rerere.rikkahub.data.ai.intelligent

import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import kotlin.math.abs
import kotlinx.serialization.json.*
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

internal data class UiPoint(val x: Float, val y: Float)

/** Ink is normalized, bounded and replayable at any display density. */
internal object UiInk {
    fun read(raw: String): List<List<UiPoint>> {
        if (raw.isEmpty()) return emptyList()
        require(raw.length <= 12288)
        var count = 0
        return raw.split(';').also { require(it.size <= 64) }.map { stroke ->
            stroke.split(' ').map {
                require(++count <= 1400)
                val pair = it.split(',')
                require(pair.size == 2)
                fun coord(s: String) = s.toInt().also { n -> require(n in 0..1000) } / 1000f
                UiPoint(coord(pair[0]), coord(pair[1]))
            }
        }
    }

    fun add(raw: String, points: List<UiPoint>): String {
        val strokes = read(raw)
        val room = 1400 - strokes.sumOf { it.size }
        if (room <= 0 || points.isEmpty() || strokes.size >= 64) return raw
        fun coord(n: Float) = (n.coerceIn(0f, 1f) * 1000f).toInt()
        val stroke = points.take(room).joinToString(" ") { coord(it.x).toString() + "," + coord(it.y) }
        return ((if (raw.isEmpty()) "" else "$raw;") + stroke).takeIf { it.length <= 12288 } ?: raw
    }
}

internal data class UiSeries(
    val points: List<UiPoint?>, val left: Float, val right: Float, val bottom: Float, val top: Float,
) {
    fun x(v: Float) = (v - left) / (right - left)
    fun y(v: Float) = (top - v) / (top - bottom)
}

internal fun UiNode.series(v: UiVars): UiSeries {
    if (type == "chart") {
        val numbers = fields.getValue("values").jsonArray.map { v.number(it).toFloat() }
        return UiSeries(numbers.mapIndexed { i, n -> UiPoint(i + .5f, n) }, 0f, numbers.size.toFloat(),
            minOf(0f, numbers.min()), maxOf(0f, numbers.max()).let { if (it == 0f && numbers.min() == 0f) 1f else it })
    }
    val a = v.number(fields["xmin"], -5.0).toFloat()
    val b = v.number(fields["xmax"], 5.0).toFloat()
    val c = v.number(fields["ymin"], -5.0).toFloat()
    val d = v.number(fields["ymax"], 5.0).toFloat()
    require(b - a > .000001f && d - c > .000001f)
    val fn = UiFormula.compile(checkNotNull(fields.str("y")))
    val points = (0..160).map { i ->
        val x = a + (b - a) * i / 160f
        // Break the curve across singularities instead of joining the two asymptotes.
        val y = runCatching { fn(v.copy(x = x.toDouble())).number().toFloat() }.getOrNull()
        y?.takeIf { it >= c - (d - c) && it <= d + (d - c) }?.let { UiPoint(x, it) }
    }
    return UiSeries(points, a, b, c, d)
}

internal data class UiPathStep(val code: Char, val points: List<Float>)
private val pathToken = Regex("""[MLHVCQZmlhvcqz]|[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?""")
private fun coordinate(raw: String) = raw.toFloat().also { require(it.isFinite() && abs(it) <= 100000f) }

private fun pathData(raw: String): List<UiPathStep> {
    val tokens = mutableListOf<String>()
    var offset = 0
    while (offset < raw.length) {
        if (raw[offset].isWhitespace() || raw[offset] == ',') { offset++; continue }
        val token = checkNotNull(pathToken.matchAt(raw, offset)).value
        require(tokens.size < 2048)
        tokens.add(token)
        offset += token.length
    }
    var i = 0
    var command = ' '
    return buildList {
        while (i < tokens.size) {
            if (tokens[i].first().isLetter()) command = tokens[i++].first()
            val count = when (command.uppercaseChar()) {
                'M', 'L' -> 2
                'H', 'V' -> 1
                'C' -> 6
                'Q' -> 4
                'Z' -> 0
                else -> error("path")
            }
            add(UiPathStep(command, List(count) { coordinate(tokens[i++]) }))
            if (command == 'M') command = 'L'
            if (command == 'm') command = 'l'
            if (count == 0) command = ' '
        }
    }.also { require(it.first().code.uppercaseChar() == 'M') }
}

internal data class UiTween(val key: String, val from: Float, val to: Float, val seconds: Float, val repeat: Boolean) {
    fun at(t: Double): Float {
        val phase = (t / seconds).coerceAtLeast(0.0)
        return from + (to - from) * (if (repeat) phase % 1.0 else phase.coerceAtMost(1.0)).toFloat()
    }
}

internal class UiShape(val kind: String, val attrs: Map<String, String>) {
    val animations = mutableListOf<UiTween>()
    var label = ""
    val path = when (kind) {
        "path" -> pathData(attrs.getValue("d"))
        "polygon", "polyline" -> pathData("M" + attrs.getValue("points") + if (kind == "polygon") "Z" else "")
        else -> emptyList()
    }
    fun number(key: String, v: UiVars, fallback: Float = 0f): Float {
        animations.firstOrNull { it.key == key }?.let { return it.at(v.t) }
        val raw = attrs[key] ?: return fallback
        return runCatching {
            if (raw.startsWith('=')) v.number(JsonPrimitive(raw)).coerceIn(-100000.0, 100000.0).toFloat()
            else coordinate(raw.removeSuffix("px"))
        }.getOrDefault(fallback)
    }
}

internal data class UiVector(val box: List<Float>, val shapes: List<UiShape>, val animated: Boolean)

/** SVG is just geometry. No browser, CSS, external entities, URL resolution, scripts or event handlers. */
internal fun parseUiVector(source: String): UiVector {
    require(source.length in 1..20000 && "<!" !in source && "<?" !in source)
    val shapes = mutableListOf<UiShape>()
    val stack = mutableListOf<UiShape>()
    var box: List<Float>? = null
    var animated = false
    val geometry = setOf("line", "circle", "rect", "ellipse", "text", "path", "polyline", "polygon")
    val allowed = setOf("viewBox", "width", "height", "xmlns", "x", "y", "x1", "x2", "y1", "y2",
        "r", "rx", "ry", "cx", "cy", "fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin",
        "opacity", "text-anchor", "font-size", "font-weight", "d", "points", "id", "attributeName", "from", "to",
        "dur", "repeatCount", "rotate")
    val handler = object : DefaultHandler() {
        override fun resolveEntity(publicId: String?, systemId: String?): InputSource = error("external")
        override fun startElement(uri: String?, local: String?, name: String, a: Attributes) {
            require(stack.size < 8 && a.length <= 32 && shapes.size <= 192)
            val attrs = (0 until a.length).associate { i ->
                val k = a.getQName(i)
                val raw = a.getValue(i)
                require(k in allowed && !raw.contains("url(", true))
                if (k != "xmlns") require("://" !in raw)
                k to raw
            }
            val parent = stack.lastOrNull()
            val style = parent?.attrs.orEmpty().filterKeys { it in setOf("fill", "stroke", "stroke-width", "font-size", "text-anchor") }
            val item = UiShape(name, style + attrs)
            when (name) {
                "svg" -> {
                    require(parent == null && box == null)
                    val view = attrs["viewBox"]?.trim()?.split(Regex("[,\\s]+"))?.map(::coordinate)
                        ?: listOf(0f, 0f, item.number("width", UiVars(JsonObject(emptyMap())), 320f),
                            item.number("height", UiVars(JsonObject(emptyMap())), 180f))
                    require(view.size == 4 && view[2] >= 1 && view[3] >= 1)
                    box = view
                }
                "g" -> require(parent?.kind == "svg" || parent?.kind == "g")
                "animate" -> {
                    val shape = checkNotNull(parent)
                    require(shape.kind in geometry && shape.animations.size < 4)
                    val key = attrs.getValue("attributeName")
                    require(key in setOf("x", "y", "cx", "cy", "r", "rx", "ry", "x1", "x2", "y1", "y2",
                        "width", "height", "opacity", "stroke-width", "rotate"))
                    val duration = attrs.getValue("dur")
                    val seconds = if (duration.endsWith("ms")) duration.dropLast(2).toFloat() / 1000f
                        else duration.removeSuffix("s").toFloat()
                    require(seconds in .1f..600f)
                    shape.animations += UiTween(key, coordinate(attrs.getValue("from")), coordinate(attrs.getValue("to")),
                        seconds, attrs["repeatCount"] == "indefinite")
                    animated = true
                }
                in geometry -> {
                    require(parent?.kind == "svg" || parent?.kind == "g")
                    if (attrs.values.any { it.startsWith('=') && 't' in it }) animated = true
                    shapes.add(item)
                }
                else -> error("unsupported SVG")
            }
            stack.add(item)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            val item = stack.lastOrNull() ?: return
            if (item.kind == "text") item.label = (item.label + String(ch, start, length)).take(320)
        }

        override fun endElement(uri: String?, local: String?, name: String) {
            require(stack.removeAt(stack.lastIndex).kind == name)
        }
    }
    SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(source)), handler)
    require(shapes.isNotEmpty())
    return UiVector(checkNotNull(box), shapes, animated)
}
