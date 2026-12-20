package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import me.rerere.rikkahub.ui.pages.software.visual.*

internal enum class ShelfTool(val label: String, val geometry: String) {
    Fold("收起分组", "M6 15l6-6 6 6"),
    Unfold("展开分组", "M6 9l6 6 6-6"),
    Grid("平铺", "M3 4h7v7H3ZM14 4h7v7h-7ZM3 15h7v5H3ZM14 15h7v5h-7Z"),
    Pair("大封面", "M3 5Q4 3 10 5v15Q5 18 3 20ZM14 5Q19 3 21 5v15Q18 18 14 20Z"),
    Rows("列表", "M3 4h5v6H3ZM12 5h9M12 9h6M3 14h5v6H3ZM12 15h9m-9 4h7"),
    Stack("书脊", "M3 5q0-1 1-1h2q1 0 1 1v15H3ZM11 4v16M14 6l3-1 4 14-3 1ZM4 16h2"),
    Edit("编辑书架", "M4 6q0-2 2-2h5m9 9v5q0 2-2 2H6q-2 0-2-2V6M9 15l1-4 8-8q1-1 2.5.5T21 6l-8 8Z"),
    Done("完成编辑", LeafGlyph.Save.geometry),
    Plus("导入", "M4 12h16M12 4v16"),
    Search("搜索书架", LeafGlyph.Search.geometry),
    Close("取消", LeafGlyph.Close.geometry),
    Library("书架", "M2.5 5Q6 3 12 6Q17 3 21.5 5v14q-4-1.8-9.5 1-5.5-2.8-9.5-1ZM12 6v14"),
    Journal("见闻", LeafGlyph.Notes.geometry),
    Settings("设置", LeafGlyph.Tune.geometry),
    Group("归类", "M3 18V6q0-2 2-2h5l2 3h7q2 0 2 2v9q0 2-2 2H5q-2 0-2-2ZM9 13.5h6m-3-3v6"),
    Trash("删除", "M3 6h18M9 6V3h6v3M6 6l1 14h10l1-14M10 10v6m4-6v6"),
    Restore("恢复", "M3 10a9 9 0 1 1 2 8M3 4v6h6M12 8v5l3 1"),
    Tune("视图与排序", "M3 5h18M3 12h13M3 19h7M16 16l3 4 3-4M19 11v9"),
    Transfer("迁入旧作品", "M3 15v4q0 2 2 2h14q2 0 2-2v-4M12 3v13m-5-5 5 5 5-5"),
    SortTitle("书名排序", "M2 18 8 5l6 13m-9-5h6M17 6h5M17 12h4M17 18h3"),
    SortTime("最近加入", "M12 3a9 9 0 1 1-.01 0ZM12 7v6l4 2"),
    More("更多", "M4 12h1m6 0h1m6 0h1"),
}

@Composable
internal fun DrawTool(tool: ShelfTool, tone: Color, side: Dp = 22.dp) {
    val path = remember(tool) { PathParser().parsePathString(tool.geometry).toPath() }
    Canvas(Modifier.size(side)) {
        scale(size.minDimension / 24f, Offset.Zero) {
            drawPath(
                path,
                tone,
                style =
                    Stroke(
                        if (tool == ShelfTool.More) 3.4f else 1.64f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
            )
        }
    }
}

@Composable
internal fun ShelfButton(
    tool: ShelfTool,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    name: String = tool.label,
    tone: Color = Infoset.palette.ink,
    action: () -> Unit,
) {
    val p = Infoset.palette
    Box(
        modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(if (active) p.ink.copy(.075f) else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = action)
            .semantics {
                contentDescription = name
                selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        DrawTool(tool, if (enabled) tone else p.ink3)
    }
}

internal fun Modifier.wetEdge(night: Boolean): Modifier = drawWithCache {
    val d = 1.dp.toPx()
    val white = Color.White.copy(if (night) .44f else .95f)
    val silver = Color(0x55798494)
    val rim =
        Brush.linearGradient(
            0f to white,
            .22f to silver,
            .52f to white,
            .82f to silver,
            1f to white,
        )
    val fold =
        Brush.verticalGradient(
            listOf(
                white.copy(alpha = .12f),
                Color.Transparent,
                Color.Transparent,
                white.copy(alpha = .18f),
            )
        )
    val curve = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
    onDrawWithContent {
        drawRoundRect(fold, cornerRadius = curve)
        drawContent()
        drawRoundRect(rim, cornerRadius = curve, style = Stroke(d * 1.6f))
    }
}

@Composable
internal fun ShelfDock(
    modifier: Modifier,
    lens: Modifier,
    notes: Boolean,
    edit: Boolean,
    count: Int,
    tray: Boolean,
    quiet: Boolean,
    home: () -> Unit,
    journal: () -> Unit,
    settings: () -> Unit,
    group: () -> Unit,
    remove: () -> Unit,
    purge: () -> Unit,
) {
    val p = Infoset.palette
    val shape = CircleShape
    var drag by remember { mutableStateOf<Float?>(null) }
    val actions by rememberUpdatedState(listOf(home, journal, settings))
    BoxWithConstraints(
        modifier
            .padding(bottom = 15.dp)
            .widthIn(max = if (edit) 306.dp else 224.dp)
            .fillMaxWidth(.92f)
            .height(58.dp)
            .shadow(9.dp, shape, ambientColor = p.ink, spotColor = p.ink.copy(.34f))
            .clip(shape)
            .then(lens)
            .background(p.sheet.copy(if (p.night) .26f else .31f))
            .wetEdge(p.night)
            .pointerInput(edit) {
                if (!edit) detectHorizontalDragGestures(
                    onDragStart = { drag = (it.x * 3 / size.width - .5f).coerceIn(0f, 2f) },
                    onDragCancel = { drag = null },
                    onDragEnd = { val end = drag; drag = null; if (end != null) actions[end.roundToInt()]() },
                ) { change, _ ->
                    change.consume()
                    drag = (change.position.x * 3 / size.width - .5f).coerceIn(0f, 2f)
                }
            }
            .padding(5.dp)
    ) {
        val third = maxWidth / 3
        val target = drag ?: if (notes) 1f else 0f
        val x by animateFloatAsState(target, InfosetMotion.release(), label = "moving glass")
        if (!edit)
            Box(
                Modifier.offset(x = third * if (quiet) target else x)
                    .width(third)
                    .fillMaxHeight()
                    .clip(shape)
                    .background(Brush.linearGradient(listOf(p.ink.copy(.1f), p.ink.copy(.045f))))
                    .wetEdge(p.night)
            )
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (edit) {
                androidx.compose.material3.Text(
                    "已选 " + count,
                    Modifier.weight(1f).padding(start = 18.dp),
                    maxLines = 1,
                    color = p.ink,
                    fontSize = 14.sp,
                )
                if (tray) ShelfButton(ShelfTool.Trash, name = "彻底删除", tone = p.signal, enabled = count > 0, action = purge)
                if (!tray) ShelfButton(ShelfTool.Group, enabled = count > 0, action = group)
                ShelfButton(
                    if (tray) ShelfTool.Restore else ShelfTool.Trash,
                    enabled = count > 0,
                    tone = if (tray) p.ink else p.signal,
                    action = remove,
                )
            } else {
                listOf(ShelfTool.Library, ShelfTool.Journal, ShelfTool.Settings).forEachIndexed {
                    i,
                    tool ->
                    val active = target.roundToInt() == i
                    val size by animateFloatAsState(if (active && drag != null && !quiet) 1.18f else 1f, InfosetMotion.release(), label = "书架滑选")
                    Box(
                        Modifier.weight(1f)
                            .fillMaxHeight()
                            .clip(shape)
                            .clickable(
                                role = Role.Tab,
                                onClick =
                                    when (i) {
                                        0 -> home
                                        1 -> journal
                                        else -> settings
                                    },
                            )
                            .testTag("reading.dock." + tool.name)
                            .semantics {
                                contentDescription = tool.label
                                selected = active
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        DrawTool(tool, if (active) p.ink else p.ink2, 23.dp * size)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ShelfViewTools(
    view: BindingView,
    sort: Int,
    tray: Boolean,
    canDrop: Boolean,
    importing: Boolean,
    switch: (BindingView) -> Unit,
    order: (Int) -> Unit,
    toggleTray: () -> Unit,
    dropGroup: () -> Unit,
    migrate: () -> Unit,
) {
    val p = Infoset.palette
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        fun lineModifier() =
            Modifier.padding(horizontal = 7.dp).size(1.dp, 19.dp).background(p.ink4)
        BindingView.entries.forEachIndexed { i, v ->
            ShelfButton(
                listOf(ShelfTool.Grid, ShelfTool.Pair, ShelfTool.Rows, ShelfTool.Stack)[i],
                Modifier.testTag("reading.view." + v.name),
                active = v == view,
            ) {
                switch(v)
            }
        }
        Spacer(lineModifier())
        ShelfButton(
            listOf(ShelfTool.Tune, ShelfTool.SortTitle, ShelfTool.SortTime)[sort],
            name = listOf("默认顺序", "书名排序", "最近加入")[sort] + "，切换排序",
        ) {
            order((sort + 1) % 3)
        }
        ShelfButton(
            ShelfTool.Trash,
            active = tray,
            name = if (tray) "回到书架" else "已移除",
            action = toggleTray,
        )
        ShelfButton(ShelfTool.Transfer, enabled = !importing, action = migrate)
        if (canDrop) ShelfButton(ShelfTool.Trash, name = "删除当前分组", action = dropGroup)
    }
}
