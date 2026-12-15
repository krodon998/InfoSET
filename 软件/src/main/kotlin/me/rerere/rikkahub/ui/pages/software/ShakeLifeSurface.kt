package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material3.FilterChip
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolIds
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import kotlin.math.cos
import kotlin.math.sin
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
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import org.koin.compose.koinInject

@Composable
internal fun ShakeLifeSurface(
    onDismiss: () -> Unit,
    onImport: () -> Unit,
    repository: LifeRandomRepository = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val pools by remember(repository) { repository.observePools() }.collectAsState(initial = emptyList())
    val history by remember(repository) { repository.observeHistory(12) }.collectAsState(initial = emptyList())
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var initialized by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<LifeRandomDrawResult?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { repository.ensureBuiltinPools() }
    LaunchedEffect(pools) {
        if (!initialized && pools.isNotEmpty()) {
            selected = pools.filterNot(LifeRandomPoolEntity::adultOnly).map { it.poolId }.toSet()
            initialized = true
        }
    }

    var appearance by remember { mutableStateOf<String?>(null) }
    var drawing by remember { mutableStateOf(false) }
    val dial = remember { Animatable(0f) }
    val hour = remember { java.time.LocalTime.now().hour }
    val quiet = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    fun observe() {
        if (drawing || selected.isEmpty()) return
        drawing = true
        message = null
        val eligible = selected
        val previous = result?.draw?.sourceObjectId
        scope.launch {
            try {
                val pool = repository.chooseSkyPool(eligible, previous)
                appearance = null
                result = null
                val target = skyHour(pool)
                val delta = (target - hour - dial.value.toInt() % 24 + 48) % 24
                dial.animateTo(dial.value + 24 + delta, tween(if (quiet) 0 else 1750))
                appearance = skyName(pool)
                if (!quiet) kotlinx.coroutines.delay(850)
                result = repository.draw(selectedPoolIds = setOf(pool), previousSourceObjectId = previous)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: Exception) {
                message = e.message ?: "这个组合里还没有可抽的内容"
            } finally {
                drawing = false
            }
        }
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = Infoset.palette.base, contentColor = Infoset.palette.ink) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("‹  万象") }
                    IText("天象台", Infoset.type.title)
                    TextButton(onClick = onImport, enabled = !drawing) { Text("迁入") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val sky = appearance ?: result?.phenomenon()
                SkyDial(hour, dial.value, sky, quiet, ::observe)
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    IText(sky ?: if (drawing) "沿时间寻找天象…" else "点击星盘观测", Infoset.type.title)
                    pools.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                            pair.forEach { pool ->
                                val active = pool.poolId in selected
                                FilterChip(selected = active, enabled = !drawing, onClick = {
                                    selected = if (active) selected - pool.poolId else selected + pool.poolId
                                    message = null
                                }, label = { Text(skyName(pool.poolId) + " · " + if (pool.adultOnly) "私密" else pool.label) })
                            }
                        }
                    }
                    QuietAction(if (result == null) "现在观测" else "再看一次", ::observe,
                        enabled = !drawing && selected.isNotEmpty())
                }
                androidx.compose.animation.AnimatedVisibility(visible = result != null && !drawing,
                    enter = androidx.compose.animation.fadeIn(tween(if (quiet) 0 else 540)) +
                        androidx.compose.animation.expandVertically(tween(if (quiet) 0 else 460))) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                result?.let { current ->
                    Annotation(
                        category = current.phenomenon() + "  /  " + pools.filter { it.poolId in current.poolIds }.joinToString(" · ") { it.label },
                        title = current.title,
                        sub = if (current.sourceAvailable) {
                            current.sourcePath.substringAfterLast('/')
                        } else {
                            "原来源已不可用 · 完整快照仍在"
                        },
                        onClick = {},
                    )
                    IText(current.text, Infoset.type.body)
                    IText(
                        if (current.sourceAvailable) {
                            "来源 · " + current.sourcePath
                        } else {
                            "来源已不可用 · 当前显示迁入时保存的完整快照"
                        },
                        Infoset.type.bodySmall,
                        color = Infoset.palette.ink2,
                    )
                    QuietAction(if (current.draw.favorite) "已收藏这次结果" else "收藏这次结果", onClick = {
                        scope.launch {
                            val updated = repository.setFavorite(current.draw.drawId, !current.draw.favorite)
                            result = current.copy(draw = updated)
                        }
                    })
                }

                }
                }
                message?.let { IText(it, Infoset.type.bodySmall, color = Infoset.palette.ink2) }

                if (history.isNotEmpty()) {
                    IText("最近摇到", Infoset.type.bodySmall, color = Infoset.palette.ink2)
                    history.forEach { draw ->
                        Annotation(
                            category = if (draw.favorite) "历史 · 已收藏" else "历史",
                            title = java.text.SimpleDateFormat("MM.dd  HH:mm", java.util.Locale.getDefault()).format(java.util.Date(draw.drawnAt)),
                            sub = "保留观测时的原文",
                            onClick = {
                                if (!drawing) scope.launch {
                                    runCatching { repository.readDraw(draw.drawId) }
                                        .onSuccess {
                                            result = it
                                            appearance = it.phenomenon()
                                            val slot = skyHour(it.poolIds.firstOrNull().orEmpty())
                                            dial.snapTo(((slot - hour + 24) % 24).toFloat())
                                            message = null
                                        }
                                        .onFailure { message = it.message }
                                }
                            },
                        )
                    }
                }
                }
            }
        }
    }
}

private fun LifeRandomDrawResult.phenomenon() = skyName(poolIds.firstOrNull().orEmpty())
private fun skyName(pool: String) = when (pool) {
    LifeRandomPoolIds.ADULT -> "月全食"
    LifeRandomPoolIds.REWARDS -> "流星雨"
    LifeRandomPoolIds.NOTES -> "极光"
    else -> "双星合相"
}

private fun skyHour(pool: String) = when (pool) {
    LifeRandomPoolIds.ADULT -> 0
    LifeRandomPoolIds.REWARDS -> 23
    LifeRandomPoolIds.NOTES -> 3
    else -> 19
}

@Composable
private fun SkyDial(hour: Int, shift: Float, sky: String?, quiet: Boolean, onObserve: () -> Unit) {
    val clock = rememberAmbientSeconds(paused = quiet)
    val gold = Color(0xFFFFD992)
    val blue = Color(0xFF85CBFF)
    Box(Modifier.fillMaxWidth().height(300.dp).clickable(onClickLabel = "观测天象", onClick = onObserve)) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension * .45f
            val t = clock.value
            drawRoundRect(Brush.radialGradient(listOf(Color(0xFF1F4077), Color(0xFF060E22)), center, size.width * .65f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()))
            repeat(if (quiet) 65 else 170) { i ->
                val point = Offset(size.width * (.04f + .92f * (i * 53 % 179) / 179f),
                    size.height * (.05f + .9f * (i * 73 % 181) / 181f))
                drawCircle(Color.White, (.38f + i % 4 * .19f).dp.toPx(), point, .56f + .32f * sin(t * 2 + i))
            }
            repeat(if (quiet) 28 else 100) { k ->
                val phi = k * 2.39996f + shift*.058f + t*.017f
                val r = radius * (.28f + .009f*k)
                val p = center + Offset(cos(phi), sin(phi)*.52f + cos(phi)*.27f)*r
                drawCircle(if (k % 6 == 0) gold else blue, (.4f + k%4*.21f).dp.toPx(), p, .44f)
            }
            repeat(3) { index ->
                val r = radius*(.73f + .04f*index)
                val phi = shift*.043f + t * (.13f + index*.05f) + 2.1f*index
                val at = center + Offset(sin(phi),cos(phi))*r
                drawCircle(blue,r,alpha=.2f,style=Stroke(.6.dp.toPx()))
                drawCircle(Brush.radialGradient(listOf(gold,Color.Transparent),at,9.dp.toPx()),9.dp.toPx(),at)
                drawCircle(Color.White,1.8.dp.toPx(),at)
            }
            rotate(-(hour + shift) * 15f) {
                repeat(96) { i ->
                    val angle = i * 6.283185f / 96
                    val dir = Offset(sin(angle), -cos(angle))
                    drawLine(if (i % 4 == 0) gold else blue.copy(alpha = .42f),
                        center + dir * radius * (if (i % 4 == 0) .88f else .96f), center + dir * radius, 1.dp.toPx())
                }
            }
            drawCircle(blue, radius * .84f, alpha = .55f, style = Stroke(.75.dp.toPx()))
            fourStar(center - Offset(0f, radius), 6.dp.toPx(), gold)
            when (sky) {
                "流星雨" -> repeat(10) { i ->
                    val progress = (t * .55f + i * .17f) % 1f
                    val head = center + Offset(.75f - progress * 1.5f, progress - .5f + .2f * sin(i * 7f)) * radius
                    val end = head + Offset(.33f, -.22f) * radius
                    drawLine(Brush.linearGradient(listOf(gold, Color.Transparent), head, end), head, end, 2.dp.toPx())
                    fourStar(head, 3.dp.toPx(), Color.White, sin(progress * 3.14159f))
                }
                "极光" -> repeat(95) { i ->
                    val x = i / 94f - .5f
                    val point = center + Offset(x * 1.4f, .25f + .12f * sin(10 * x + t)) * radius
                    drawLine(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA5AFCE1), blue),
                        point.y - radius * .68f, point.y), point, point - Offset(0f, radius * (.55f + .14f * cos(18*x-t))), radius * .016f)
                }
                "月全食" -> {
                    drawCircle(Brush.radialGradient(listOf(gold, Color(0xFFFF764B), Color.Transparent), center, radius * .58f), radius * .58f)
                    drawCircle(Color(0xFF1B132C), radius * .35f, center + Offset(sin(t)*radius*.04f, 0f))
                }
                else -> rotate(-22f) {
                    drawOval(blue, center - Offset(.68f,.29f)*radius, Size(radius*1.36f,radius*.58f), style = Stroke(1.dp.toPx()))
                    for (side in listOf(-1f, 1f)) {
                        val theta = t*.65f + shift*.27f
                        val at = center + Offset(.58f*cos(theta),.27f*sin(theta))*radius*side
                        val ink = if (side > 0) gold else blue
                        drawCircle(Brush.radialGradient(listOf(ink, Color.Transparent),at,radius*.3f),radius*.3f,at)
                        fourStar(at, 10.dp.toPx(), Color.White)
                    }
                }
            }
        }
        Text(((hour + shift.toInt()) % 24).toString().padStart(2,'0') + ":" +
            ((shift % 1f) * 60).toInt().toString().padStart(2, '0'),
            Modifier.align(Alignment.BottomStart).padding(10.dp), color = Color.White)
    }
}
