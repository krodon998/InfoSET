package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import me.rerere.rikkahub.data.datastore.InfoSetMode
import me.rerere.rikkahub.data.datastore.infoSetMode
import me.rerere.rikkahub.data.opening.*
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.pages.software.ConverterOpening
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject

private val modeLabels = mapOf(
    OpeningMode.FIXED to "固定",
    OpeningMode.RANDOM to "每次随机",
    OpeningMode.AI to "AI 自选",
    OpeningMode.REAL_WEATHER to "跟随现实天气"
)
private val sourceLabels = mapOf(
    OpeningSource.FIXED to "固定",
    OpeningSource.RANDOM to "随机",
    OpeningSource.AI to "AI 自选",
    OpeningSource.REAL_WEATHER to "现实天气",
    OpeningSource.FALLBACK to "备用"
)
private val frequencyLabels = mapOf(
    OpeningDisplayFrequency.EVERY_TIME to "每次",
    OpeningDisplayFrequency.DAILY_FIRST to "每天首次",
    OpeningDisplayFrequency.NEVER to "永不",
)
private val destinations = mapOf(
    OpeningDestination.SOFTWARE to "软件 · 此间",
    OpeningDestination.OS to "InfoOS · 锁屏",
    OpeningDestination.WORLD to "游戏 · 设定世界"
)

@Composable
internal fun OpeningSceneSettings(
    prefs: OpeningPreferences,
    update: ((OpeningPreferences) -> OpeningPreferences) -> Unit,
    enabledModes: Set<InfoSetMode> = InfoSetMode.entries.toSet(),
    resolver: OpeningSceneResolver = koinInject(),
) {
    var preview by remember { mutableStateOf<OpeningSceneConfig?>(null) }
    var editingFrequency by remember { mutableStateOf(false) }
    var confirmNever by remember { mutableStateOf(false) }
    var editingDestination by remember { mutableStateOf(false) }
    val availableDestinations = remember(enabledModes) {
        destinations.filterKeys { it.infoSetMode() in enabledModes }
    }
    Column {
        val catalog = resolver.catalog
        val selected = catalog.preferred(prefs.scene.id)
        CardGroup {
            catalog.maps.forEach { map ->
                item(
                    onClick = {
                        update {
                            it.copy(
                                scene = OpeningChoice(map.id, OpeningMode.FIXED),
                                environment = map.fit(it.environment)
                            )
                        }
                    },
                    leadingContent = {
                        AsyncImage(
                            model = "file:///android_asset/converter/scenes/${map.id}.webp",
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 76.dp, height = 90.dp).clip(RoundedCornerShape(12.dp))
                        )
                    },
                    headlineContent = { Text(map.name) },
                    trailingContent = { if (map == selected) Text("已选") }
                )
            }
        }
        if (catalog.maps.size > 1) {
            OpeningSceneMode(prefs.scene.mode) { mode -> update { it.copy(scene = it.scene.copy(mode = mode)) } }
        }
        OpeningEnvironmentGroup(prefs, selected, update)
        CardGroup {
            item(
                onClick = { editingFrequency = true },
                headlineContent = { Text("观看开屏") },
                supportingContent = { Text("控制转换器开屏的出现频率") },
                trailingContent = { Text(frequencyLabels.getValue(prefs.displayFrequency)) },
            )
            item(
                onClick = { editingDestination = true },
                headlineContent = { Text("直达模式") },
                supportingContent = { Text("跳过开屏时进入") },
                trailingContent = {
                    Text(
                        availableDestinations[prefs.directMode] ?: availableDestinations.values.firstOrNull() ?: "选择模式"
                    )
                }
            )
        }
        CardGroup { item(onClick = { preview = resolver.resolve(prefs) }, headlineContent = { Text("预览开屏") }) }
    }
    if (editingFrequency) {
        OpeningPicker(
            title = "观看开屏",
            options = frequencyLabels,
            selected = prefs.displayFrequency,
            select = { frequency ->
                if (frequency == OpeningDisplayFrequency.NEVER && prefs.directMode == null) {
                    confirmNever = true
                } else {
                    update { it.copy(displayFrequency = frequency) }
                }
            },
            dismiss = { editingFrequency = false },
        )
    }
    if (confirmNever || editingDestination) {
        OpeningPicker("直达模式", availableDestinations, prefs.directMode, { target ->
            val bindNever = confirmNever
            update {
                it.copy(
                    directMode = target,
                    displayFrequency = if (bindNever) OpeningDisplayFrequency.NEVER else it.displayFrequency
                )
            }
        }) {
            confirmNever = false
            editingDestination = false
        }
    }
    preview?.let { result ->
        Dialog(onDismissRequest = { preview = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column {
                    TextButton(onClick = { preview = null }) { Text("关闭预览") }
                    Text(listOf(
                        "${resolver.catalog.preferred(result.scene).name}（${sourceLabels[result.sceneSource]}）",
                        "${OpeningOptions.weather[result.weather]} · ${OpeningOptions.times[result.timeOfDay]}（${sourceLabels[result.weatherSource]}）",
                    ).joinToString(
                        " · "
                    ), modifier = Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                    ConverterOpening(result, enabledModes = enabledModes) { preview = null }
                }
            }
        }
    }
}

@Composable
private fun OpeningEnvironmentGroup(
    prefs: OpeningPreferences,
    map: OpeningMap,
    update: ((OpeningPreferences) -> OpeningPreferences) -> Unit
) {
    var editing by remember { mutableStateOf<String?>(null) }
    val env = map.fit(prefs.environment)
    val prefix = if (prefs.environmentMode == OpeningMode.FIXED) "" else "备用"
    CardGroup {
        item(
            onClick = { editing = "source" },
            headlineContent = { Text("开屏天气") },
            trailingContent = { Text(modeLabels.getValue(prefs.environmentMode)) }
        )
        if (prefs.environmentMode != OpeningMode.RANDOM) {
            item(
                onClick = { editing = "weather" },
                headlineContent = { Text("${prefix}天气") },
                trailingContent = { Text(OpeningOptions.weather.getValue(env.weather)) }
            )
            item(
                onClick = { editing = "time" },
                headlineContent = { Text("${prefix}时段") },
                trailingContent = { Text(OpeningOptions.times.getValue(env.timeOfDay)) }
            )
        }
    }
    val dismiss = { editing = null }
    when (editing) {
        "source" -> OpeningPicker(
            "开屏天气",
            modeLabels,
            prefs.environmentMode,
            { mode -> update { it.copy(environmentMode = mode) } },
            dismiss
        )
        "weather" -> OpeningPicker("${prefix}天气", OpeningOptions.weather.filterKeys { id ->
            map.environments.any {
                it.weather ==
                    id
            }
        }.mapValues { (id, label) ->
            val next = env.withWeather(id, map.environments)
            if (next.timeOfDay ==
                env.timeOfDay) {
                label
            } else {
                "$label · 同时切到${OpeningOptions.times.getValue(next.timeOfDay)}"
            }
        }, env.weather, { id ->
            update {
                it.copy(
                    environment = map.fit(it.environment).withWeather(id, map.environments)
                )
            }
        }, dismiss)
        "time" -> OpeningPicker("${prefix}时段", OpeningOptions.times.filterKeys { id ->
            map.environments.any {
                it.timeOfDay ==
                    id
            }
        }.mapValues { (id, label) ->
            val next = env.withTimeOfDay(id, map.environments)
            if (next.weather == env.weather) label else "$label · 同时切到${OpeningOptions.weather.getValue(next.weather)}"
        }, env.timeOfDay, { id ->
            update {
                it.copy(
                    environment = map.fit(it.environment).withTimeOfDay(id, map.environments)
                )
            }
        }, dismiss)
    }
}

@Composable
private fun OpeningSceneMode(mode: OpeningMode, select: (OpeningMode) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    CardGroup {
        item(
            onClick = { editing = true },
            headlineContent = { Text("地图来源") },
            trailingContent = { Text(modeLabels.getValue(mode)) }
        )
    }
    if (editing) {
        OpeningPicker("地图来源", modeLabels.filterKeys { it != OpeningMode.REAL_WEATHER }, mode, select) {
            editing =
                false
        }
    }
}

@Composable
private fun <T> OpeningPicker(
    title: String,
    options: Map<T, String>,
    selected: T?,
    select: (T) -> Unit,
    dismiss: () -> Unit
) {
    SoftwareAlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(options.keys.toList()) { value ->
                TextButton(onClick = {
                    select(value)
                    dismiss()
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(options.getValue(value) + if (value == selected) " ✓" else "")
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("取消") } })
}
