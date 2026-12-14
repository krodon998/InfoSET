package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolEntity
import me.rerere.rikkahub.data.repository.LifeRandomDrawResult
import me.rerere.rikkahub.data.repository.LifeRandomRepository
import me.rerere.rikkahub.ui.pages.software.visual.Annotation
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.PlateTitle
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import org.koin.compose.koinInject

@Composable
internal fun ShakeLifeSurface(
    repository: LifeRandomRepository = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val pools by repository.observePools().collectAsState(initial = emptyList())
    val history by repository.observeHistory(4).collectAsState(initial = emptyList())
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var initialized by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<LifeRandomDrawResult?>(null) }
    var showResult by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        repository.ensureBuiltinPools()
    }
    LaunchedEffect(pools) {
        if (!initialized && pools.isNotEmpty()) {
            selected = pools.filterNot(LifeRandomPoolEntity::adultOnly).map { it.poolId }.toSet()
            initialized = true
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PlateTitle("摇一摇", "Wonder", compact = true)
        IText("想摸一张什么？可以单池，也可以混在一起。", Infoset.type.bodySmall)

        pools.forEach { pool ->
            val active = pool.poolId in selected
            Annotation(
                category = if (pool.adultOnly) "主动开启 · PRIVATE" else "内容池 · POOL",
                title = (if (active) "已选 · " else "") + pool.label,
                sub = if (active) "点一下排除这个池" else "点一下加入混合抽取",
                onClick = {
                    selected = if (active) selected - pool.poolId else selected + pool.poolId
                    message = null
                },
            )
        }

        QuietAction(if (result == null) "摇一下" else "再摇一次") {
            scope.launch {
                runCatching {
                    repository.draw(
                        selectedPoolIds = selected,
                        previousSourceObjectId = result?.draw?.sourceObjectId,
                    )
                }.onSuccess {
                    result = it
                    showResult = true
                    message = null
                }.onFailure {
                    message = it.message ?: "这个组合里还没有可抽的内容"
                }
            }
        }

        result?.let { current ->
            Annotation(
                category = "这一次 · DRAW",
                title = current.title,
                sub = if (current.sourceAvailable) {
                    "点开完整内容 · " + current.sourcePath.substringAfterLast('/')
                } else {
                    "来源已不可用 · 已保存快照仍可打开"
                },
                onClick = { showResult = true },
            )
            QuietAction(if (current.draw.favorite) "已收藏这次结果" else "收藏这次结果") {
                scope.launch {
                    val updated = repository.setFavorite(current.draw.drawId, !current.draw.favorite)
                    result = current.copy(draw = updated)
                }
            }
        }

        message?.let { IText(it, Infoset.type.bodySmall, color = Infoset.palette.ink2) }

        if (history.isNotEmpty()) {
            IText("最近摇到", Infoset.type.bodySmall, color = Infoset.palette.ink2)
            history.take(3).forEach { draw ->
                Annotation(
                    category = if (draw.favorite) "历史 · 已收藏" else "历史",
                    title = draw.sourceObjectId.take(18),
                    sub = "打开当时那一版快照",
                    onClick = {
                        scope.launch {
                            runCatching { repository.readDraw(draw.drawId) }
                                .onSuccess {
                                    result = it
                                    showResult = true
                                    message = null
                                }
                                .onFailure { message = it.message }
                        }
                    },
                )
            }
        }
    }

    val visible = result
    if (showResult && visible != null) {
        SoftwareAlertDialog(
            onDismissRequest = { showResult = false },
            title = { Text(visible.title) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(visible.text)
                    Text(
                        if (visible.sourceAvailable) {
                            "来源 · " + visible.sourcePath
                        } else {
                            "原来源已不可用 · 当前显示的是迁入时保存的完整快照"
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showResult = false }) { Text("收好") }
            },
        )
    }
}
