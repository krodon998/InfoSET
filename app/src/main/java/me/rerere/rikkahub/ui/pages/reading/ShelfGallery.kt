package me.rerere.rikkahub.ui.pages.reading

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOf
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.visual.*

internal enum class BindingView(val label: String) {
    Flat("平铺"),
    Large("大封面"),
    List("列表"),
    Spine("书脊"),
}

private const val owner = INFOSET_USER_ACTOR_ID

@Composable
internal fun ShelfScene(
    repository: ReadingRepository,
    actor: String,
    notice: SnackbarHostState,
    onOpenBook: (String, Int, String?, Int?) -> Unit,
    onOpenSettings: () -> Unit,
    pickFile: () -> Unit,
    back: @Composable () -> Unit,
    source: Modifier,
    lens: Modifier,
    rail: @Composable (Modifier) -> Unit,
    initialView: BindingView = BindingView.Flat,
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val p = Infoset.palette
    val env = Infoset.env
    val quiet = env.lowGpu || env.thermalSevere || env.reducedMotion
    val lift = remember(scope, quiet) { BookLift(scope, quiet) }
    val all by remember(repository) { repository.observeItems() }.collectAsState(emptyList())
    val removed by
        remember(repository) { repository.observeRemovedIds(owner) }.collectAsState(emptySet())
    val groups by remember(repository) { repository.observeGroups() }.collectAsState(emptyList())
    val series by remember(repository) { repository.observeSeries() }.collectAsState(emptyList())
    val marks by
        remember(repository, actor) { repository.shelfMarks(actor) }.collectAsState(emptyList())
    val byBook = remember(marks) { marks.groupBy { it.readingItemId } }
    var view by rememberSaveable { mutableStateOf(initialView) }
    var tab by rememberSaveable { mutableStateOf("all") }
    var notes by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var edit by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var popup by remember { mutableStateOf("") }
    var migrating by remember { mutableStateOf(false) }
    val position = rememberLazyListState()
    val group = groups.find { it.groupId == tab }
    val mine = groups.filter { it.ownerActorId == owner }
    val inside by
        remember(repository, group) {
                group?.let { repository.observeGroupItemIds(it.groupId) } ?: flowOf(emptySet())
            }
            .collectAsState(emptySet())
    var hits by remember { mutableStateOf<List<ReadingSearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(repository, query, all) {
        hits = emptyList()
        searching = query.isNotBlank()
        if (searching) {
            delay(260)
            try {
                hits = repository.search(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice.showSnackbar("搜索失败 · " + e.message)
            }
            searching = false
        }
    }
    val found = remember(hits) { hits.associateBy { it.item.readingItemId } }
    val books =
        remember(all, tab, sort, group, inside, removed, query, found, byBook, series) {
            val data =
                all.filter { b ->
                    val id = b.readingItemId
                    ((id in removed) == (tab == "removed")) &&
                        (query.isBlank() ||
                            id in found ||
                            b.title.contains(query, true) ||
                            b.author?.contains(query, true) == true) &&
                        when (tab) {
                            "star" -> b.favorite
                            "recent" ->
                                b.lastOpenedAt != null ||
                                    byBook[id]?.any { it.actorId == owner } == true
                            "all",
                            "removed" -> true
                            else -> if (group != null) id in inside else b.seriesId == tab
                        }
                }
            when {
                tab == "recent" ->
                    data.sortedByDescending { b ->
                        max(
                            b.lastOpenedAt ?: 0L,
                            byBook[b.readingItemId]?.find { it.actorId == owner }?.updatedAt ?: 0L,
                        )
                    }
                sort == 1 -> data.sortedBy { it.title }
                sort == 2 -> data.sortedByDescending { it.createdAt }
                group == null && series.any { it.seriesId == tab } ->
                    data.sortedBy { it.seriesOrder }
                else -> data
            }
        }
    val ids = remember(books) { books.mapTo(hashSetOf()) { it.readingItemId } }
    fun finish() {
        edit = false
        chosen = arrayListOf()
    }
    fun select(key: String) {
        tab = key
        finish()
        scope.launch { position.scrollToItem(0) }
    }
    fun update(task: suspend () -> Unit) {
        popup = ""
        scope.launch {
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice.showSnackbar(e.message ?: "操作失败")
            }
        }
    }
    val current = all.find { it.readingItemId == lift.id }
    val tray = tab == "removed"
    val choices = chosen.filter { it in ids }
    LaunchedEffect(lift.id, current) { if (lift.id != null && current == null) lift.settle(false) }
    BackHandler(lift.id != null || edit || notes || tab != "all" || query.isNotEmpty()) {
        when {
            lift.id != null -> lift.settle(false)
            edit -> finish()
            notes -> notes = false
            query.isNotEmpty() -> {
                query = ""
                focus.clearFocus()
            }
            else -> select("all")
        }
    }
    Box(Modifier.fillMaxSize().background(p.base).testTag("reading.shelf")) {
        ShelfSky(lift.progress, view == BindingView.Spine && !notes, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
            val behind = if (lift.id != null) Modifier.clearAndSetSemantics {} else Modifier
            Box(
                Modifier.fillMaxSize().then(behind).graphicsLayer {
                    val a = window(lift.progress, 0f, .33f)
                    alpha = 1f - a
                }
            ) {
                Column(Modifier.fillMaxSize().then(source)) {
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(start = 4.dp, end = 14.dp, top = 6.dp)
                            .heightIn(min = 54.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        back()
                        Text(
                            if (notes) "见闻" else if (tray) "已移除" else "存所",
                            Modifier.weight(1f),
                            color = p.ink,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        if (!notes) {
                            Box {
                                ShelfAction("视图", !edit) { popup = "view" }
                                DropdownMenu(popup == "view", { popup = "" }) {
                                    BindingView.entries.forEach { v ->
                                        DropdownMenuItem(
                                            { Text(v.label + if (v == view) "    ✓" else "") },
                                            {
                                                view = v
                                                popup = ""
                                            },
                                            modifier = Modifier.testTag("reading.view." + v.name),
                                        )
                                    }
                                    HorizontalDivider()
                                    listOf("默认顺序", "书名排序", "最近加入").forEachIndexed { i, name ->
                                        DropdownMenuItem(
                                            { Text(name + if (i == sort) "    ✓" else "") },
                                            {
                                                sort = i
                                                popup = ""
                                            },
                                        )
                                    }
                                    HorizontalDivider()
                                    if (group?.ownerActorId == owner)
                                        DropdownMenuItem({ Text("删除当前分组") }, { popup = "ungroup" })
                                    DropdownMenuItem(
                                        { Text(if (tray) "回到书架" else "已移除") },
                                        {
                                            select(if (tray) "all" else "removed")
                                            popup = ""
                                        },
                                    )
                                    DropdownMenuItem(
                                        { Text(if (migrating) "正在迁入…" else "迁入旧作品") },
                                        {
                                            update {
                                                migrating = true
                                                try {
                                                    val m = repository.importKnownAireMemoryWorks()
                                                    notice.showSnackbar(
                                                        "发现 " +
                                                            m.discovered +
                                                            " 本，新增 " +
                                                            m.imported +
                                                            "，更新 " +
                                                            m.updated +
                                                            "，失败 " +
                                                            m.failedPaths.size
                                                    )
                                                } finally {
                                                    migrating = false
                                                }
                                            }
                                        },
                                        enabled = !migrating,
                                    )
                                }
                            }
                            ShelfAction(if (edit) "完成编辑" else "编辑书架") {
                                if (edit) finish()
                                else {
                                    focus.clearFocus()
                                    edit = true
                                }
                            }
                        }
                    }
                    if (notes) {
                        ShelfNotes(repository, actor, all, onOpenBook)
                    } else {
                        Row(
                            Modifier.padding(start = 21.dp, end = 14.dp, top = 7.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ShelfQuery(query, !edit, Modifier.weight(1f)) { query = it }
                            Spacer(Modifier.width(8.dp))
                            ShelfAction(if (tray) "返回" else "导入", !edit) {
                                if (tray) select("all") else pickFile()
                            }
                        }
                        Row(
                            Modifier.padding(horizontal = 21.dp)
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(23.dp),
                        ) {
                            @Composable
                            fun choice(key: String, name: String) {
                                val selected = tab == key
                                Column(
                                    Modifier.clickable(enabled = !edit) { select(key) },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        name,
                                        Modifier.padding(vertical = 11.dp),
                                        color =
                                            if (selected) p.accent
                                            else if (p.night) p.ink.copy(.84f) else p.ink2,
                                        fontSize = 14.sp,
                                        fontWeight =
                                            if (selected) FontWeight.Bold else FontWeight.Normal,
                                    )
                                    Spacer(
                                        Modifier.size(21.dp, 2.5.dp)
                                            .background(
                                                if (selected) p.accent else Color.Transparent,
                                                CircleShape,
                                            )
                                    )
                                }
                            }
                            if (tray) choice("removed", "已移除")
                            else {
                                choice("all", "全部")
                                groups.forEach { choice(it.groupId, it.name) }
                                choice("recent", "最近阅读")
                                choice("star", "收藏")
                                series.forEach { choice(it.seriesId, it.title) }
                                ShelfAction("＋ 分组", !edit) { popup = "new" }
                            }
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 21.dp), .5.dp, p.lineFaint)
                        if (books.isEmpty()) {
                            Column(
                                Modifier.weight(1f).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    when {
                                        searching -> "正在查找…"
                                        query.isNotBlank() -> "没有找到相关书籍"
                                        tray -> "这里还没有移除的书"
                                        tab == "all" -> "书架上还没有书"
                                        else -> "这里还没有书"
                                    },
                                    color = p.ink2,
                                )
                                if (tab == "all" && query.isBlank())
                                    ShelfAction("导入第一本书") { pickFile() }
                                Spacer(Modifier.height(80.dp))
                            }
                        } else
                            ShelfRows(books, byBook, view, position, edit, chosen, rail, lift) {
                                b,
                                bounds ->
                                val id = b.readingItemId
                                when {
                                    edit ->
                                        chosen =
                                            ArrayList(
                                                if (id in chosen) chosen - id else chosen + id
                                            )
                                    tray -> {
                                        edit = true
                                        chosen = arrayListOf(id)
                                    }
                                    else -> {
                                        focus.clearFocus()
                                        lift.take(id, bounds, view == BindingView.Spine)
                                        lift.settle(true)
                                    }
                                }
                            }
                    }
                }
                ShelfDock(
                    Modifier.align(Alignment.BottomCenter),
                    lens,
                    notes,
                    edit,
                    choices.size,
                    tray,
                    quiet,
                    home = { notes = false },
                    journal = { notes = true },
                    settings = onOpenSettings,
                    group = { popup = "group" },
                    remove = { popup = "remove" },
                )
            }
            if (current != null) {
                BookFlight(
                    current,
                    lift,
                    repository,
                    actor,
                    byBook[current.readingItemId].orEmpty(),
                    onOpenBook,
                    notice,
                )
            }
            SnackbarHost(notice, Modifier.align(Alignment.BottomCenter).padding(bottom = 82.dp))
        }
    }
    if (popup in setOf("group", "new", "ungroup", "remove")) {
        var name by remember { mutableStateOf("") }
        val adding = popup == "new"
        val dropping = popup == "ungroup"
        val action =
            when {
                adding -> "新建分组"
                dropping -> "删除分组"
                popup == "group" -> "归类"
                tray -> "恢复到书架"
                else -> "从书架删除"
            }
        AlertDialog(
            onDismissRequest = { popup = "" },
            title = { Text(action) },
            text = {
                when {
                    adding ->
                        OutlinedTextField(
                            name,
                            { name = it },
                            singleLine = true,
                            label = { Text("分组名称") },
                        )
                    dropping -> Text("删除「" + group?.name + "」，保留组内书籍。")
                    popup == "group" ->
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            mine.forEach { g ->
                                val include = g.groupId != tab
                                Text(
                                    (if (include) "加入 " else "移出 ") + g.name,
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            update {
                                                repository.setGroupMembers(
                                                    owner,
                                                    g.groupId,
                                                    choices,
                                                    include,
                                                )
                                                finish()
                                            }
                                        }
                                        .padding(vertical = 14.dp),
                                    color = p.ink,
                                )
                            }
                            ShelfAction("＋ 新建分组") { popup = "new" }
                        }
                    else ->
                        Text(
                            if (tray) "把所选 " + choices.size + " 本书放回原分组。"
                            else "从我的书架移除 " + choices.size + " 本书。原文、进度和批注会保留，可在「视图」中恢复。"
                        )
                }
            },
            confirmButton = {
                if (popup != "group")
                    TextButton(
                        enabled = !adding || name.isNotBlank(),
                        onClick = {
                            update {
                                when {
                                    adding -> {
                                        val g = repository.createGroup(owner, name)
                                        if (choices.isNotEmpty())
                                            repository.setGroupMembers(
                                                owner,
                                                g.groupId,
                                                choices,
                                                true,
                                            )
                                        select(g.groupId)
                                    }
                                    dropping -> {
                                        if (group != null)
                                            repository.deleteGroup(owner, group.groupId)
                                        select("all")
                                    }
                                    else -> {
                                        repository.setShelfRemoved(owner, choices, !tray)
                                        finish()
                                    }
                                }
                            }
                        },
                    ) {
                        Text(if (adding) "创建" else action)
                    }
            },
            dismissButton = { TextButton({ popup = "" }) { Text("取消") } },
            containerColor = p.sheet,
        )
    }
}

@Composable
private fun ShelfAction(name: String, enabled: Boolean = true, run: () -> Unit) {
    val p = Infoset.palette
    Box(
        Modifier.heightIn(min = 44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = run)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name,
            color = if (!enabled) p.ink3 else if (p.night) Color(0xffafccff) else p.accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ShelfQuery(
    query: String,
    enabled: Boolean,
    modifier: Modifier,
    change: (String) -> Unit,
) {
    val p = Infoset.palette
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(p.sheet.copy(.8f), p.ice.copy(.54f))))
            .border(.8.dp, Brush.linearGradient(listOf(p.sheet, p.lineFaint, p.sheet)), shape)
            .heightIn(min = 40.dp)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(17.dp)) {
            drawCircle(p.ink2, size.width * .356f, center * .83f, style = Stroke(1.6.dp.toPx()))
            drawLine(p.ink2, center * 1.36f, center * 1.9f, 1.6.dp.toPx(), StrokeCap.Round)
        }
        Spacer(Modifier.width(9.dp))
        BasicTextField(
            query,
            change,
            modifier = Modifier.weight(1f).testTag("reading.search"),
            enabled = enabled,
            singleLine = true,
            textStyle = TextStyle(color = p.ink, fontSize = 14.sp),
            cursorBrush = SolidColor(p.accent),
            decorationBox = { inner ->
                Box {
                    if (query.isEmpty()) Text("搜索书架", color = p.ink2, fontSize = 14.sp)
                    inner()
                }
            },
        )
        if (query.isNotEmpty())
            Text(
                "×",
                Modifier.clickable(enabled = enabled) { change("") }.padding(horizontal = 6.dp),
                fontSize = 22.sp,
                color = p.ink2,
            )
    }
}

@Composable
private fun ShelfDock(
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
) {
    val p = Infoset.palette
    val shape = RoundedCornerShape(32.dp)
    BoxWithConstraints(
        modifier
            .padding(start = 18.dp, end = 18.dp, bottom = 13.dp)
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .shadow(13.dp, shape, ambientColor = p.abyss, spotColor = p.abyss)
            .clip(shape)
            .then(lens)
            .background(p.sheet.copy(.68f))
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(Color.White.copy(if (p.night) .31f else .93f), p.lineFaint, p.sheet)
                ),
                shape,
            )
            .padding(5.dp)
    ) {
        val step = maxWidth / 3
        val aim = if (notes) 1f else 0f
        val position by animateFloatAsState(aim, InfosetMotion.settle(), label = "shelf lens")
        if (!edit) {
            Box(
                Modifier.matchParentSize()
                    .wrapContentSize(Alignment.CenterStart)
                    .offset(x = step * (if (quiet) aim else position))
                    .width(step)
                    .fillMaxHeight()
                    .background(
                        Brush.linearGradient(listOf(p.accent.copy(.16f), p.glow.copy(.46f))),
                        shape,
                    )
                    .border(.6.dp, p.accent.copy(.13f), shape)
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val labels =
                if (edit)
                    listOf("已选 " + count + " 本", if (tray) "" else "归类", if (tray) "恢复" else "删除")
                else listOf("存所", "见闻", "衡准")
            labels.forEachIndexed { i, label ->
                val off = edit && (count == 0 || i == 0 || label.isEmpty())
                val selected = !edit && aim == i.toFloat()
                Box(
                    Modifier.weight(1f).heightIn(min = 46.dp).clip(shape).clickable(
                        enabled = !off
                    ) {
                        if (edit) {
                            if (i == 1) group() else remove()
                        } else
                            when (i) {
                                0 -> home()
                                1 -> journal()
                                else -> settings()
                            }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color =
                            when {
                                off -> p.ink2
                                edit && i == 2 && !tray -> p.signal
                                selected || edit -> p.accent
                                else -> p.ink2
                            },
                    )
                }
            }
        }
    }
}

internal fun shelfColumns(view: BindingView, width: Float, scale: Float): Int {
    val usable = width / scale.coerceIn(1f, 1.55f)
    return when (view) {
        BindingView.Flat -> (usable / 108).toInt().coerceIn(2, 8)
        BindingView.Large -> (usable / 166).toInt().coerceIn(2, 6)
        BindingView.Spine -> (width / 48).roundToInt().coerceIn(4, 17)
        BindingView.List -> 1
    }
}

@Composable
private fun ShelfRows(
    books: List<ReadingItemEntity>,
    marks: Map<String, List<ReadingProgressEntity>>,
    view: BindingView,
    position: LazyListState,
    editing: Boolean,
    selected: List<String>,
    rail: @Composable (Modifier) -> Unit,
    lift: BookLift,
    tap: (ReadingItemEntity, Rect) -> Unit,
) {
    val p = Infoset.palette
    val upright = view == BindingView.Spine
    val list = view == BindingView.List
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = shelfColumns(view, maxWidth.value, fontScale)
        val gap = if (upright) 0.dp else 17.dp
        val width = (maxWidth - 42.dp - gap * (cols - 1)) / cols
        val side =
            when {
                upright -> width / .177f
                list -> 100.dp
                else -> width / .72f
            }
        val stacks = remember(books, cols) { books.chunked(cols) }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = position,
            userScrollEnabled = lift.id == null,
            contentPadding = PaddingValues(top = 13.dp, bottom = 105.dp),
            verticalArrangement = Arrangement.spacedBy(if (upright) 12.dp else 17.dp),
        ) {
            items(stacks, key = { it.first().readingItemId }) { row ->
                Box(Modifier.fillMaxWidth()) {
                    if (upright)
                        rail(Modifier.fillMaxWidth().offset(y = side * .857f).height(side * .20f))
                    Row(
                        Modifier.padding(horizontal = 21.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        for (b in row) key(b.readingItemId) {
                            val id = b.readingItemId
                            val entries =
                                marks[id].orEmpty().filter {
                                    it.documentVersion == b.documentVersion
                                }
                            val mine = entries.find { it.actorId == owner }
                            val partner = entries.find { it.actorId != owner }
                            val progress =
                                when {
                                    mine == null -> "未读"
                                    mine.progress >= .9999f -> "读完"
                                    else -> (mine.progress * 100).roundToInt().toString() + "%"
                                }
                            var anchor by remember { mutableStateOf<LayoutCoordinates?>(null) }
                            val modifier =
                                Modifier.width(width)
                                    .testTag("reading.book." + id)
                                    .semantics(mergeDescendants = true) {
                                        if (upright)
                                            contentDescription =
                                                b.title +
                                                    " · " +
                                                    (b.author ?: "佚名") +
                                                    " · " +
                                                    progress
                                        if (editing) this.selected = id in selected
                                    }
                                    .clickable(enabled = lift.id == null) {
                                        anchor
                                            ?.takeIf { it.isAttached }
                                            ?.let { tap(b, it.jacketBounds()) }
                                    }
                            @Composable
                            fun cover() {
                                Box(
                                    Modifier.width(if (list) 80.dp else width)
                                        .height(if (upright) side * 1.04f else side),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    Box(
                                        Modifier.wrapContentSize(Alignment.Center, unbounded = true)
                                            .size(side)
                                            .onGloballyPositioned {
                                                anchor = it
                                                lift.trackSource(id, it.jacketBounds())
                                            }
                                    ) {
                                        if (id != lift.id || !lift.placed)
                                            SolidVolume(b, 0f, Modifier.fillMaxSize(), upright)
                                    }
                                    if (editing) {
                                        val chosen = id in selected
                                        val c = if (chosen) p.accent else p.sheet
                                        Box(
                                            Modifier.align(
                                                    if (upright) Alignment.TopCenter
                                                    else Alignment.TopEnd
                                                )
                                                .padding(
                                                    top = 8.dp,
                                                    end = if (upright) 0.dp else 4.dp,
                                                )
                                                .size(23.dp)
                                                .shadow(2.dp, CircleShape)
                                                .background(c, CircleShape)
                                                .border(
                                                    1.5.dp,
                                                    if (chosen) p.sheet else p.accent,
                                                    CircleShape,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (chosen)
                                                Canvas(Modifier.size(12.dp)) {
                                                    drawLine(
                                                        p.sheet,
                                                        Offset(0f, center.y),
                                                        Offset(
                                                            size.width * .38f,
                                                            size.height * .87f,
                                                        ),
                                                        2.dp.toPx(),
                                                        StrokeCap.Round,
                                                    )
                                                    drawLine(
                                                        p.sheet,
                                                        Offset(
                                                            size.width * .38f,
                                                            size.height * .87f,
                                                        ),
                                                        Offset(size.width, size.height * .15f),
                                                        2.dp.toPx(),
                                                        StrokeCap.Round,
                                                    )
                                                }
                                        }
                                    }
                                }
                            }
                            @Composable
                            fun caption() {
                                Column(Modifier.padding(top = 4.dp)) {
                                    Text(
                                        b.title,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = if (list) 17.sp else 14.sp,
                                        color = p.ink,
                                        maxLines = if (list) 2 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        b.author?.takeIf { it.isNotBlank() } ?: "佚名",
                                        color = p.ink2,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(top = 4.dp),
                                    ) {
                                        Text(
                                            progress,
                                            color = if (mine == null) p.ink2 else p.accent,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                        )
                                        if (partner != null) {
                                            Spacer(Modifier.width(7.dp))
                                            Canvas(Modifier.size(7.dp)) {
                                                drawCircle(p.gold, style = Stroke(1.dp.toPx()))
                                                drawCircle(p.gold, 1.dp.toPx())
                                            }
                                            Text(
                                                " " + (partner.progress * 100).roundToInt() + "%",
                                                fontSize = 11.sp,
                                                color = p.ink2,
                                                maxLines = 1,
                                                modifier =
                                                    Modifier.semantics {
                                                        contentDescription =
                                                            "共读进度 " +
                                                                (partner.progress * 100)
                                                                    .roundToInt() +
                                                                "%"
                                                    },
                                            )
                                        }
                                    }
                                }
                            }
                            if (list)
                                Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                                    cover()
                                    Spacer(Modifier.width(15.dp))
                                    caption()
                                }
                            else
                                Column(modifier) {
                                    cover()
                                    if (!upright) caption()
                                }
                        }
                    }
                }
            }
        }
    }
}

internal fun travelPose(source: Rect, destination: Rect, viewport: Rect, t: Float): Rect {
    if (t <= 0f) return source
    if (t >= 1f) return destination
    val pull = window(t, 0f, .39f)
    val returnToPage = window(t, .58f, 1f)
    val axis = Offset(viewport.center.x, viewport.top + viewport.height * .462f)
    val center =
        source.center + (axis - source.center) * pull + (destination.center - axis) * returnToPage
    val zenith = min(viewport.width * .961f, viewport.height * .78f)
    val length =
        mix(
            mix(source.width, zenith, window(t, .036f, .428f)),
            destination.width,
            window(t, .544f, 1f),
        )
    return Rect(
        center - Offset(length / 2, length / 2),
        androidx.compose.ui.geometry.Size(length, length),
    )
}

@Composable
private fun BookFlight(
    book: ReadingItemEntity,
    lift: BookLift,
    repository: ReadingRepository,
    actor: String,
    marks: List<ReadingProgressEntity>,
    open: (String, Int, String?, Int?) -> Unit,
    notice: SnackbarHostState,
) {
    var viewport by remember { mutableStateOf(Rect.Zero) }
    var slot by remember(book.readingItemId) { mutableStateOf(Rect.Zero) }
    var attached by remember { mutableStateOf<LayoutCoordinates?>(null) }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .onGloballyPositioned { viewport = it.jacketBounds() }
            .clip(androidx.compose.ui.graphics.RectangleShape)
            .testTag("reading.detail." + book.readingItemId)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
    ) {
        val density = LocalDensity.current
        val length = with(density) { (maxHeight * .39f).coerceIn(132.dp, 360.dp).toPx() }
        val handle =
            Modifier.pointerInput(lift, length) {
                if (lift.quiet) return@pointerInput
                val speed = VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = { speed.resetTracking() },
                    onDragCancel = { lift.settle(lift.progress >= .5f) },
                    onDragEnd = { lift.release(speed.calculateVelocity().y, length) },
                ) { event, dy ->
                    speed.addPosition(event.uptimeMillis, event.position)
                    lift.drag(dy, length)
                }
            }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = window(lift.progress, .74f, .985f) }) {
            ShelfDetail(
                book,
                repository,
                actor,
                marks,
                open,
                { lift.settle(false) },
                Modifier.onGloballyPositioned {
                    slot = it.jacketBounds()
                    attached = it
                    lift.placed = true
                },
                handle,
                lift.progress >= .91f,
                notice,
            )
        }
        if (slot.width > 0f && viewport.width > 0f) {
            val t = lift.progress
            val target =
                if (attached?.isAttached == true) slot
                else slot.translate(0f, viewport.top - slot.bottom)
            val pose = travelPose(lift.source, target, viewport, t)
            val sizePx = min(viewport.width, viewport.height)
            // Draw once in a full-resolution local square. Geometry stays independent of lazy
            // clipping.
            Box(
                Modifier.size(with(density) { sizePx.toDp() }).graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = pose.left - viewport.left
                    translationY = pose.top - viewport.top
                    scaleX = pose.width / sizePx
                    scaleY = scaleX
                }
            ) {
                SolidVolume(book, t, Modifier.fillMaxSize(), lift.fromSpine)
            }
            if (t < .91f && !lift.quiet) Box(Modifier.fillMaxSize().then(handle))
        }
    }
}
