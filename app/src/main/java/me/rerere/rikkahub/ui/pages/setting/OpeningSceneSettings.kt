package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.rerere.rikkahub.data.opening.*
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.pages.software.ConverterOpening
import org.koin.compose.koinInject

private val modeLabels = mapOf(OpeningMode.FIXED to "固定", OpeningMode.RANDOM to "每次随机",
    OpeningMode.AI to "AI 自选", OpeningMode.REAL_WEATHER to "跟随现实天气")
private val sourceLabels = mapOf(OpeningSource.FIXED to "固定", OpeningSource.RANDOM to "随机",
    OpeningSource.AI to "AI 自选", OpeningSource.REAL_WEATHER to "现实天气", OpeningSource.FALLBACK to "备用")

@Composable
internal fun OpeningSceneSettings(
    prefs: OpeningPreferences,
    update: ((OpeningPreferences) -> OpeningPreferences) -> Unit,
    resolver: OpeningSceneResolver = koinInject(),
) {
    var preview by remember { mutableStateOf<OpeningSceneConfig?>(null) }
    Column {
        OpeningChoiceGroup("场景来源", "场景", prefs.scene, OpeningOptions.scenes,
            onMode = { mode -> update { it.copy(scene = it.scene.copy(mode = mode)) } },
            onId = { id -> update { it.copy(scene = it.scene.copy(id = id)) } })
        OpeningEnvironmentGroup(prefs, update)
        OpeningChoiceGroup("生活痕迹", "痕迹", prefs.trace, OpeningOptions.traces,
            onMode = { mode -> update { it.copy(trace = it.trace.copy(mode = mode)) } },
            onId = { id -> update { it.copy(trace = it.trace.copy(id = id)) } })
        CardGroup { item(onClick = { preview = resolver.resolve(prefs) }, headlineContent = { Text("预览开屏") }) }
    }
    preview?.let { result ->
        Dialog(onDismissRequest = { preview = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column {
                    TextButton(onClick = { preview = null }) { Text("关闭预览") }
                    Text(listOf(
                        "${OpeningOptions.scenes[result.scene]}（${sourceLabels[result.sceneSource]}）",
                        "${OpeningOptions.weather[result.weather]} · ${OpeningOptions.times[result.timeOfDay]}（${sourceLabels[result.weatherSource]}）",
                        "${OpeningOptions.traces[result.trace]}（${sourceLabels[result.traceSource]}）",
                    ).joinToString(" · "), modifier = Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                    ConverterOpening(result) { preview = null }
                }
            }
        }
    }
}

@Composable
private fun OpeningEnvironmentGroup(prefs: OpeningPreferences, update: ((OpeningPreferences) -> OpeningPreferences) -> Unit) {
    var editing by remember { mutableStateOf<String?>(null) }
    val env = prefs.environment
    val prefix = if (prefs.environmentMode == OpeningMode.FIXED) "" else "备用"
    CardGroup {
        item(onClick = { editing = "source" }, headlineContent = { Text("开屏天气") },
            trailingContent = { Text(modeLabels.getValue(prefs.environmentMode)) })
        if (prefs.environmentMode != OpeningMode.RANDOM) {
            item(onClick = { editing = "weather" }, headlineContent = { Text("${prefix}天气") },
                trailingContent = { Text(OpeningOptions.weather.getValue(env.weather)) })
            item(onClick = { editing = "time" }, headlineContent = { Text("${prefix}时段") },
                trailingContent = { Text(OpeningOptions.times.getValue(env.timeOfDay)) })
        }
    }
    val dismiss = { editing = null }
    when (editing) {
        "source" -> OpeningPicker("开屏天气", modeLabels, prefs.environmentMode,
            { mode -> update { it.copy(environmentMode = mode) } }, dismiss)
        "weather" -> OpeningPicker("${prefix}天气", OpeningOptions.weather.mapValues { (id, label) ->
            val next = env.withWeather(id)
            if (next.timeOfDay == env.timeOfDay) label else "$label · 同时切到${OpeningOptions.times.getValue(next.timeOfDay)}"
        }, env.weather, { id -> update { it.copy(environment = it.environment.withWeather(id)) } }, dismiss)
        "time" -> OpeningPicker("${prefix}时段", OpeningOptions.times.mapValues { (id, label) ->
            val next = env.withTimeOfDay(id)
            if (next.weather == env.weather) label else "$label · 同时切到${OpeningOptions.weather.getValue(next.weather)}"
        }, env.timeOfDay, { id -> update { it.copy(environment = it.environment.withTimeOfDay(id)) } }, dismiss)
    }
}

@Composable
private fun OpeningChoiceGroup(
    title: String, field: String, choice: OpeningChoice, options: Map<String, String>,
    onMode: (OpeningMode) -> Unit, onId: (String) -> Unit,
) {
    var editingMode by remember { mutableStateOf(false) }
    var editingValue by remember { mutableStateOf(false) }
    val valueTitle = if (choice.mode == OpeningMode.FIXED) "固定$field" else "备用$field"
    CardGroup {
        item(onClick = { editingMode = true }, headlineContent = { Text(title) },
            trailingContent = { Text(modeLabels.getValue(choice.mode)) })
        if (choice.mode != OpeningMode.RANDOM) {
            item(onClick = { editingValue = true }, headlineContent = { Text(valueTitle) },
                trailingContent = { Text(options[choice.id] ?: options.values.first()) })
        }
    }
    if (editingMode) {
        OpeningPicker(title, modeLabels.filterKeys { it != OpeningMode.REAL_WEATHER }, choice.mode,
            select = onMode, dismiss = { editingMode = false })
    }
    if (editingValue) OpeningPicker(valueTitle, options, choice.id, select = onId, dismiss = { editingValue = false })
}

@Composable
private fun <T> OpeningPicker(title: String, options: Map<T, String>, selected: T, select: (T) -> Unit, dismiss: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(options.keys.toList()) { value ->
                TextButton(onClick = { select(value); dismiss() }, modifier = Modifier.fillMaxWidth()) {
                    Text(options.getValue(value) + if (value == selected) " ✓" else "")
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("取消") } })
}
