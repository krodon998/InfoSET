package me.rerere.rikkahub.ui.components.intelligent

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.ai.intelligent.*

internal fun uiColor(raw: String?, fallback: Color): Color {
    if (raw == "none") return Color.Transparent
    val hex = raw?.takeIf { it.startsWith('#') }?.drop(1) ?: return fallback
    val rgb = when (hex.length) {
        3 -> hex.map { "$it$it" }.joinToString("")
        6 -> hex
        else -> return fallback
    }.toIntOrNull(16) ?: return fallback
    return Color(0xff000000.toInt() or rgb)
}

internal class UiScene(
    val ui: UiSurface, val vars: UiVars, val accent: Color, val enabled: Boolean,
    val change: (JsonObject, Boolean) -> Unit, val press: (UiNode) -> Unit, val flush: () -> Unit,
) {
    fun bind(node: UiNode, value: JsonPrimitive, commit: Boolean = true) {
        change(JsonObject(vars.values + (checkNotNull(node.bind) to value)), commit)
    }

    fun visible(node: UiNode) = runCatching { vars.test(node.fields["show"]) }.getOrDefault(false)
    fun text(raw: JsonElement?) = runCatching { vars.text(raw) }.getOrDefault("—").take(1024)
}

@Composable
internal fun UiElement(scene: UiScene, node: UiNode) {
    if (!scene.visible(node)) return
    val fields = node.fields
    val label = scene.text(fields["label"])
    val color = uiColor(fields.str("color"), scene.accent)
    val current = node.bind?.let { scene.vars.values[it]?.jsonPrimitive }
    val children = scene.ui.groups[node.id].orEmpty().filter(scene::visible)
    when (node.type) {
        "column" -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            children.forEach { child -> key(child.id) { UiElement(scene, child) } }
        }
        "row", "grid" -> {
            val columns = if (node.type == "row") children.size.coerceIn(1, 6)
                else (fields.str("columns")?.toIntOrNull() ?: 2).coerceIn(1, 6)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                children.chunked(columns).forEach { line ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        line.forEach { child ->
                            key(child.id) { Box(Modifier.weight(1f)) { UiElement(scene, child) } }
                        }
                        repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        "text" -> {
            val size = (fields.str("size")?.toIntOrNull() ?: 16).coerceIn(12, 32)
            Text(label + scene.text(fields["value"]), color = uiColor(fields.str("color"), LocalContentColor.current),
                fontSize = size.sp, lineHeight = (size * 1.35f).sp)
        }
        "button" -> {
            val title = label.ifBlank { if ("event" in fields) "发给 Aire" else "确定" }
            val modifier = Modifier.fillMaxWidth()
            if ("event" in fields) {
                Button(onClick = { scene.press(node) }, enabled = scene.enabled, modifier = modifier) { Text(title) }
            } else {
                FilledTonalButton(onClick = { scene.press(node) }, enabled = scene.enabled, modifier = modifier,
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = color.copy(alpha = .16f),
                        contentColor = LocalContentColor.current), contentPadding = PaddingValues(8.dp)) { Text(title) }
            }
        }
        "input" -> OutlinedTextField(
            value = current?.content.orEmpty(), enabled = scene.enabled, singleLine = true,
            modifier = Modifier.fillMaxWidth(), label = { Text(label.ifBlank { node.bind.orEmpty() }) },
            onValueChange = { scene.bind(node, JsonPrimitive(it.take(1024))) },
        )
        "toggle" -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Switch(checked = current?.booleanOrNull == true, enabled = scene.enabled,
                onCheckedChange = { scene.bind(node, JsonPrimitive(it)) })
        }
        "slider" -> {
            val lower = fields.str("min")?.toFloatOrNull() ?: 0f
            val upper = fields.str("max")?.toFloatOrNull() ?: 100f
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    Text(current?.display().orEmpty(), style = MaterialTheme.typography.labelLarge)
                }
                Slider(
                    value = (current?.floatOrNull ?: lower).coerceIn(lower, upper), valueRange = lower..upper,
                    steps = (fields.str("steps")?.toIntOrNull() ?: 0).coerceIn(0, 99),
                    enabled = scene.enabled, colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color),
                    onValueChange = { scene.bind(node, JsonPrimitive(it), false) },
                    onValueChangeFinished = scene.flush,
                )
            }
        }
        "tabs", "select" -> {
            val names = fields.getValue("options").jsonArray.map { it.jsonPrimitive.content }
            Column {
                if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelMedium)
                if (node.type == "tabs") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (name in names) FilterChip(selected = name == current?.content, enabled = scene.enabled,
                            onClick = { scene.bind(node, JsonPrimitive(name)) }, label = { Text(name) })
                    }
                } else {
                    var open by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(enabled = scene.enabled, onClick = { open = true }) { Text(current?.content.orEmpty() + "  ▾") }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            for (name in names) DropdownMenuItem(text = { Text(name) }, onClick = {
                                open = false
                                scene.bind(node, JsonPrimitive(name))
                            })
                        }
                    }
                }
            }
        }
        "meter" -> {
            val fraction = runCatching { scene.vars.number(fields["value"]).toFloat().coerceIn(0f, 1f) }.getOrDefault(0f)
            Column {
                if (label.isNotBlank()) Text(label)
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = color)
            }
        }
        "table" -> Column(Modifier.horizontalScroll(rememberScrollState())) {
            fields.getValue("rows").jsonArray.forEachIndexed { row, cells ->
                Row {
                    cells.jsonArray.forEach { cell ->
                        Text(scene.text(cell), Modifier.width(116.dp).padding(7.dp),
                            fontWeight = if (row == 0) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
                HorizontalDivider()
            }
        }
        "plot", "chart" -> SeriesView(scene, node, label, color)
        "svg" -> VectorView(scene, node, label)
        "draw" -> InkView(scene, node, label, color)
    }
}
