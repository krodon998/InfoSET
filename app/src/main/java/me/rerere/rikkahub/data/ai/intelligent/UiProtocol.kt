package me.rerere.rikkahub.data.ai.intelligent

import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.json.*

internal const val UI_FENCE = "```infoset-ui"
internal val uiName = Regex("[a-zA-Z][a-zA-Z0-9_]{0,39}")
internal fun JsonObject.str(k: String): String? = (get(k) as? JsonPrimitive)?.contentOrNull
internal fun uiDigest(src: String): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(MessageDigest.getInstance("SHA-256").digest(src.toByteArray()))

/** Bound nesting before asking the JSON decoder to allocate a tree. */
internal fun uiObject(line: String): JsonObject {
    require(line.length <= 32768)
    var depth = 0
    var quote = false
    var escape = false
    for (ch in line) {
        if (escape) { escape = false; continue }
        if (quote && ch == '\\') { escape = true; continue }
        if (ch == '"') quote = !quote
        if (!quote) when (ch) {
            '{', '[' -> require(++depth <= 8)
            '}', ']' -> require(--depth >= 0)
        }
    }
    require(!quote && depth == 0)
    return Json.parseToJsonElement(line).jsonObject
}

internal sealed interface UiPiece {
    data class Prose(val text: String) : UiPiece
    data class Problem(val description: String) : UiPiece
    data class Patch(val token: String, val set: JsonObject) : UiPiece
    data object Pending : UiPiece
}

internal data class UiNode(val id: String, val type: String, val fields: JsonObject) {
    val parent = fields.str("parent")
    val bind = fields.str("bind")
}

internal data class UiSurface(
    val id: String, val title: String, val glass: Boolean, val accent: String?,
    val initial: JsonObject, val nodes: List<UiNode>, val signature: String, val complete: Boolean,
) : UiPiece {
    val groups = nodes.groupBy { it.parent }
    val ink = nodes.filter { it.type == "draw" }.mapNotNull { it.bind }.toSet()

    fun checked(values: JsonObject): JsonObject {
        require(values.keys == initial.keys && values.toString().length <= 24576)
        for ((key, value) in values) {
            val p = value.jsonPrimitive
            val first = initial.getValue(key).jsonPrimitive
            require(p !== JsonNull && p.isString == first.isString)
            if (p.isString) {
                if (key in ink) UiInk.read(p.content) else require(p.content.length <= 1024)
            } else if (first.booleanOrNull != null) require(p.booleanOrNull != null) else p.number()
        }
        for (node in nodes) {
            if (node.type == "select" || node.type == "tabs") {
                require(values.getValue(checkNotNull(node.bind)) in node.fields.getValue("options").jsonArray)
            }
        }
        return values
    }

    fun apply(values: JsonObject, changes: JsonObject) = checked(JsonObject(values + changes))

    fun press(node: UiNode, values: JsonObject): JsonObject {
        val v = UiVars(values)
        require(node.type == "button" && node in nodes && v.test(node.fields["show"]))
        if (node.fields["reset"] == JsonPrimitive(true)) return initial
        val edits = node.fields["set"]?.jsonObject ?: return values
        // All right-hand sides see the same snapshot.
        return apply(values, JsonObject(edits.mapValues { v.value(it.value) }))
    }

    fun outbound(button: UiNode, values: JsonObject): JsonObject {
        require(complete && button in nodes && button.type == "button" && UiVars(values).test(button.fields["show"]))
        val event = checkNotNull(button.fields.str("event"))
        require(uiName.matches(event))
        val names = button.fields["send"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
        require(names.size <= 12)
        checked(values)
        return buildJsonObject {
            put("surface", id)
            put("event", event)
            put("values", JsonObject(names.associateWith(values::getValue)))
        }.also { require(it.toString().length <= 16384) }
    }
}

private val layoutKinds = setOf("row", "column", "grid")
private val controlKinds = setOf("input", "slider", "toggle", "select", "tabs", "draw")
private val allKinds = layoutKinds + controlKinds + setOf("text", "button", "plot", "chart", "table", "svg", "meter")

private fun compileSurface(lines: List<JsonObject>, done: Boolean): UiPiece {
    if (lines.isEmpty() && !done) return UiPiece.Pending
    val header = lines.first()
    header.str("patch")?.let {
        require(lines.size == 1 && it.length in 1..64 && header.keys == setOf("patch", "set"))
        return if (done) UiPiece.Patch(it, header.getValue("set").jsonObject) else UiPiece.Pending
    }
    val id = checkNotNull(header.str("id"))
    require(uiName.matches(id))
    val state = header["state"]?.jsonObject ?: JsonObject(emptyMap())
    require(state.size <= 40 && state.keys.all { uiName.matches(it) && it !in setOf("pi", "true", "false", "t") })
    val parents = mutableMapOf<String, Int>()
    val names = hashSetOf<String>()
    val records = header["nodes"]?.jsonArray.orEmpty().map { it.jsonObject } + lines.drop(1)
    require(records.size <= 96 && (!done || records.isNotEmpty()))
    var graphics = 0
    val nodes = records.mapIndexed { i, fields ->
        val type = checkNotNull(fields.str("type"))
        require(type in allKinds)
        val key = fields.str("id") ?: "item$i"
        require(uiName.matches(key) && names.add(key))
        val item = UiNode(key, type, fields)
        val depth = item.parent?.let { parents.getValue(it) + 1 } ?: 1
        require(depth <= 6)
        if (type in layoutKinds) parents[key] = depth
        if (type in controlKinds) {
            val name = checkNotNull(item.bind)
            val value = state.getValue(name).jsonPrimitive
            when (type) {
                "slider" -> {
                    value.number()
                    val start = fields["min"]?.jsonPrimitive?.number() ?: 0.0
                    val end = fields["max"]?.jsonPrimitive?.number() ?: 100.0
                    require(start.toFloat() < end.toFloat())
                }
                "toggle" -> require(!value.isString && value.booleanOrNull != null)
                "input", "draw" -> require(value.isString)
                else -> {
                    val options = fields.getValue("options").jsonArray
                    require(options.size in 1..16 && options.all { it is JsonPrimitive && it.isString && it.content.length <= 80 })
                    require(value in options)
                }
            }
        }
        if (type in setOf("svg", "plot", "chart", "draw")) require(++graphics <= 8)
        when (type) {
            "button" -> {
                if ("event" in fields) {
                    require(uiName.matches(fields.getValue("event").jsonPrimitive.content) && "set" !in fields && "reset" !in fields)
                    for (field in listOf("send", "receive")) {
                        val keys = fields[field]?.jsonArray.orEmpty()
                        require(keys.size <= 12 && keys.all { it.jsonPrimitive.content in state })
                    }
                } else require(fields["set"]?.jsonObject?.keys?.all { it in state } == true || fields["reset"] == JsonPrimitive(true))
            }
            "table" -> require(fields.getValue("rows").jsonArray.let { rows ->
                rows.size in 1..32 && rows.all { it.jsonArray.size in 1..10 && it.jsonArray.all { c -> c is JsonPrimitive } }
            })
            "chart" -> require(fields.getValue("values").jsonArray.size in 1..128)
            "svg" -> require(checkNotNull(fields.str("svg")).length in 1..20000)
            "plot" -> UiFormula.compile(checkNotNull(fields.str("y")))
        }
        item
    }
    val surface = UiSurface(id, header.str("title").orEmpty().take(100), header.str("style") == "glass",
        header.str("accent"), state, nodes, if (done) uiDigest(lines.joinToString("\n")) else "", done)
    surface.checked(state)
    return surface
}

/** One compiler per text part. Ignore partial JSON records; cache only successfully decoded lines. */
internal class UiStream {
    private var decoded = emptyMap<String, JsonObject>()
    fun read(text: String, streaming: Boolean): List<UiPiece> {
        if (UI_FENCE !in text || text.length > 196608) return listOf(UiPiece.Prose(text))
        val output = mutableListOf<UiPiece>()
        val names = hashSetOf<String>()
        val next = mutableMapOf<String, JsonObject>()
        val lines = mutableListOf<String>()
        var plain = 0
        var start = 0
        var inUi = false
        var ordinary: String? = null
        var count = 0
        fun prose(end: Int) {
            text.substring(plain, end).trim().takeIf { it.isNotEmpty() }?.let { output += UiPiece.Prose(it) }
        }
        fun finish(done: Boolean) {
            output += try {
                require(++count <= 8 && lines.size <= 97 && lines.sumOf { it.length } <= 65536)
                val records = lines.map { raw -> (decoded[raw] ?: uiObject(raw)).also { next[raw] = it } }
                compileSurface(records, done).also { if (it is UiSurface) require(names.add(it.id)) }
            } catch (_: Exception) { UiPiece.Problem("界面格式有误，可长按查看原文") }
            lines.clear()
        }
        while (start < text.length) {
            val eol = text.indexOf('\n', start).takeIf { it >= 0 } ?: text.length
            val line = text.substring(start, eol).trim()
            val terminated = eol < text.length || !streaming
            when {
                inUi -> if (line == "```" && terminated) {
                    finish(true)
                    inUi = false
                    plain = eol + 1
                } else if (terminated && line.isNotEmpty()) lines.add(line)
                ordinary != null -> if (line == ordinary) ordinary = null
                line == UI_FENCE -> {
                    prose(start)
                    inUi = true
                }
                line.startsWith("```") || line.startsWith("~~~") -> ordinary = line.takeWhile { it == line[0] }
            }
            start = eol + 1
        }
        if (inUi) {
            if (streaming) finish(false) else output += UiPiece.Problem("界面未生成完，可长按查看原文")
        } else if (plain < text.length) prose(text.length)
        decoded = next
        return output
    }
}
