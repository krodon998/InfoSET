package me.rerere.rikkahub.ui.pages.reading

import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.rikkahub.ui.components.ui.GlassNotice
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ShelfScene(
    repository: ReadingRepository,
    actor: String,
    notice: SnackbarHostState,
    onOpenBook: (String, Int, String?, Int?) -> Unit,
    pickFile: () -> Unit,
    back: @Composable () -> Unit,
    source: Modifier,
    lens: Modifier,
    rail: @Composable (Modifier) -> Unit,
    initialView: BindingView = BindingView.Flat,
    dockBackdrop: dev.chrisbanes.haze.HazeState? = null,
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val p = Infoset.palette
    val env = Infoset.env
    val quiet = env.lowGpu || env.thermalSevere || env.reducedMotion
    val lift = rememberSaveable(saver = BookLift.saver(scope, quiet)) { BookLift(scope, quiet) }
    SideEffect { lift.quiet = quiet }
    LaunchedEffect(repository) {
        try { repository.recoverSeries() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { notice.showSnackbar("部分系列未能恢复，请在搬家中心核对来源") }
    }
    // Null means Room is still loading. An empty first frame must not dismiss restored detail.
    val itemsSnapshot by remember(repository) { repository.observeItems() }.collectAsState(null)
    val trashSnapshot by remember(repository) { repository.observeRemovedIds(owner) }.collectAsState(null)
    val all = itemsSnapshot.orEmpty()
    val removed = trashSnapshot.orEmpty()
    val ownMemberships by remember(repository) { repository.observeOwnedGroupMemberships(owner) }.collectAsState(emptyList())
    val grouped = remember(ownMemberships) { ownMemberships.mapTo(hashSetOf()) { it.readingItemId } }
    val ownMembershipByGroup = remember(ownMemberships) {
        ownMemberships.groupBy { it.groupId }.mapValues { (_, rows) -> rows.mapTo(hashSetOf()) { it.readingItemId } }
    }
    var showGroups by rememberSaveable { mutableStateOf(false) }
    val availableGroups by remember(repository) { repository.observeGroups() }.collectAsState(emptyList())
    var managingPartner by rememberSaveable(actor) { mutableStateOf(false) }
    val groups = remember(availableGroups, actor, managingPartner) {
        availableGroups.filter { it.ownerActorId == owner || (managingPartner && it.ownerActorId == actor) }
    }
    val series by remember(repository) { repository.observeSeries() }.collectAsState(emptyList())
    val titles = remember(series) { series.associate { it.seriesId to it.title } }
    val activity by remember(repository) { repository.observeSeriesActivity() }.collectAsState(emptyList())
    val labels = remember(activity) {
        val format = DateTimeFormatter.ofPattern("M/d").withZone(ZoneId.systemDefault())
        activity.associate { row ->
            row.seriesId to "${row.chapterCount}章 · ${format.format(Instant.ofEpochMilli(row.latestAt))} 更新"
        }
    }
    val marks by
        remember(repository, actor) { repository.shelfMarks(actor) }.collectAsState(emptyList())
    val byBook = remember(marks) { marks.groupBy { it.readingItemId } }
    var view by rememberSaveable { mutableStateOf(initialView) }
    var tab by rememberSaveable { mutableStateOf("all") }
    var surfaceTab by rememberSaveable { mutableIntStateOf(0) }
    val settingsState = rememberSaveableStateHolder()
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var edit by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var panel by rememberSaveable { mutableStateOf("") }
    var expandedSearch by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var migrating by remember { mutableStateOf(false) }
    val position = rememberLazyListState()
    val group = groups.find { it.groupId == tab }
    var category by remember { mutableStateOf<ReadingGroupEntity?>(null) }
    var partnerUnlink by remember(actor) { mutableStateOf<Pair<ReadingGroupEntity, List<String>>?>(null) }
    var sourceBrowser by rememberSaveable { mutableStateOf(false) }
    // Same immutable origin keys and directory membership used by infoset_reading.
    var sourceFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    val visibleSources by produceState(emptyMap<String, ReadingSourceLocation>(), repository, all, removed, sourceBrowser) {
        value = if (sourceBrowser) repository.sourceLocations(all.filterNot { it.readingItemId in removed }) else emptyMap()
    }
    val sourceFolders = remember(visibleSources) { readingSourceFolders(visibleSources.values) }
    if (sourceBrowser) {
        val folder = sourceFolders.keys.firstOrNull { it.id == sourceFolderId }
        val children = sourceFolders.entries.filter { it.key.parent() == folder }
            .sortedWith(compareBy({ it.key.repository }, { it.key.path }, { it.key.bindingId }))
        val direct = if (folder == null) emptyList() else all.filter {
            visibleSources[it.readingItemId]?.parentFolder() == folder && it.readingItemId !in removed
        }.sortedBy { it.sourcePath }
        me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
            onDismissRequest = { sourceBrowser = false; sourceFolderId = null },
            title = { Text(folder?.name ?: "来源文件夹") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    item {
                        Text(if (folder == null) "已迁入书籍的原始目录 · 只读" else folder.repository + "/" + folder.path,
                            style = MaterialTheme.typography.bodySmall, color = p.ink2)
                    }
                    if (folder != null) item {
                        TextButton(onClick = { sourceFolderId = folder.parent()?.id }) { Text("上一级") }
                    }
                    items(children, key = { it.key.id }) { entry ->
                        Row(Modifier.fillMaxWidth().testTag("reading.source.${entry.key.id}")
                            .clickable { sourceFolderId = entry.key.id }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(entry.key.name, Modifier.weight(1f), color = p.ink)
                            Text("${entry.value} 项", color = p.ink2, fontSize = 12.sp)
                        }
                    }
                    items(direct, key = { it.readingItemId }) { item ->
                        Text(item.title, Modifier.fillMaxWidth().testTag("reading.source.item.${item.readingItemId}")
                            .clickable {
                                sourceBrowser = false; sourceFolderId = null
                                onOpenBook(item.readingItemId, item.documentVersion, null, null)
                            }.padding(vertical = 12.dp), color = p.ink)
                    }
                }
            },
            confirmButton = { TextButton({ sourceBrowser = false; sourceFolderId = null }) { Text("关闭") } },
        )
    }

    val mine = groups.filter { it.ownerActorId == owner }
    val inside by
        remember(repository, group) {
                group?.let { repository.observeGroupItemIds(it.groupId) } ?: flowOf(emptySet())
            }
            .collectAsState(emptySet())
    val needle = query.trim()
    var hits by remember(needle, all, titles) { mutableStateOf<List<ReadingSearchHit>>(emptyList()) }
    var searching by remember(needle, all, titles) { mutableStateOf(needle.isNotEmpty()) }
    LaunchedEffect(repository, needle, all, titles) {
        if (needle.isEmpty()) return@LaunchedEffect
        delay(260)
        try {
            hits = repository.search(needle)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notice.showSnackbar("搜索失败 · " + (e.message ?: "请重试"))
        } finally {
            searching = false
        }
    }
    // Metadata is available immediately, even during the delayed full-text scan.
    val found = remember(all, titles, needle, hits) {
        buildMap<String, ReadingSearchHit> {
            if (needle.isNotEmpty()) {
                for (item in all) {
                    val title = item.seriesId?.let(titles::get)
                    item.matchReadingMetadata(needle, title)?.let { put(item.readingItemId, it) }
                }
                for (hit in hits) put(hit.item.readingItemId, hit)
            }
        }
    }
    val localHits = remember(found, needle) {
        found.filterValues { hit -> hit.seriesTitle?.contains(needle, true) != true }
    }
    val tray = tab == "removed"
    val shelfReady = itemsSnapshot != null && trashSnapshot != null
    val books =
        remember(all, tab, sort, group, grouped, inside, removed, needle, found, byBook, titles, shelfReady) {
            val active = all.filterNot { it.readingItemId in removed }
            val groupedBooks = shelfBookKeys(active, grouped)
            val insideBooks = shelfBookKeys(active, inside)
            val starBooks = shelfBookKeys(active, active.filter { it.favorite }.mapTo(hashSetOf()) { it.readingItemId })
            val recentBooks = shelfBookKeys(active, active.filter { it.lastOpenedAt != null || byBook[it.readingItemId]?.any { mark -> mark.actorId == owner } == true }.mapTo(hashSetOf()) { it.readingItemId })
            val data = all.filter { b ->
                val id = b.readingItemId
                shelfReady && ((id in removed) == tray) &&
                    (needle.isEmpty() || id in found) &&
                    when (tab) {
                        "loose" -> b.shelfKey !in groupedBooks
                        "star" -> b.shelfKey in starBooks
                        "recent" -> b.shelfKey in recentBooks
                        "all", "removed" -> true
                        else -> if (group != null) b.shelfKey in insideBooks else b.seriesId == tab
                    }
            }
            val sorted = when {
                tab in titles -> data.sortedBy { it.seriesOrder }
                tab == "recent" -> data.sortedByDescending { b ->
                    max(
                        b.lastOpenedAt ?: 0L,
                        byBook[b.readingItemId]?.find { it.actorId == owner }?.updatedAt ?: 0L,
                    )
                }
                sort == 2 -> data.sortedByDescending { it.createdAt }
                else -> data
            }
            // The trash still restores individual items. In every shelf view a series is one book.
            val cards = if (tray) sorted else readingShelfCards(sorted, titles, active)
            if (sort == 1 && tab != "recent" && tab !in titles) cards.sortedBy { it.title } else cards
        }
    val ids = remember(books) { books.mapTo(hashSetOf()) { it.readingItemId } }
    fun finish() {
        panel = ""
        edit = false
        chosen = arrayListOf()
    }
    fun select(key: String) {
        tab = key
        finish()
        scope.launch { position.scrollToItem(0) }
    }
    fun update(task: suspend () -> Unit) {
        panel = ""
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
    category?.let { selectedGroup ->
        if (selectedGroup.ownerActorId != owner) {
            val currentPartner = selectedGroup.ownerActorId == actor && actor != owner
            var copyName by remember(selectedGroup) { mutableStateOf(selectedGroup.name + "（我的副本）") }
            var deletingPartner by remember(selectedGroup, actor) { mutableStateOf(false) }
            if (deletingPartner && currentPartner) {
                me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
                    onDismissRequest = { deletingPartner = false },
                    title = { Text("删除 Aire 的分类「" + selectedGroup.name + "」？") },
                    text = { Text("仅删除这一分类及其书籍归属关系。所有书本、原文、双方阅读位置、批注及其他分类全部保留。") },
                    confirmButton = { TextButton(onClick = {
                        category = null
                        update {
                            repository.humanRemovePartnerGroup(owner, actor, selectedGroup.groupId)
                            if (tab == selectedGroup.groupId) select("all")
                            notice.showSnackbar("分类已删除，全部书籍和阅读记录保留")
                        }
                    }) { Text("确认删除分类（保留书籍）", color = p.signal) } },
                    dismissButton = { TextButton({ deletingPartner = false }) { Text("取消") } },
                )
                return@let
            }
            me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
                onDismissRequest = { category = null },
                title = { Text(if (currentPartner) "Aire 的分类" else "其他读者的分类") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(selectedGroup.name, color = p.ink)
                        Text(if (currentPartner) "由 Aire 创建。你可以查看、复制或明确删除这个分类；书籍和阅读记录不受影响。" else "由另一位读者管理。可查看原分类，不能改动对方的归属或阅读记录。",
                            style = MaterialTheme.typography.bodySmall, color = p.ink2)
                        if (currentPartner) {
                            OutlinedTextField(copyName, { copyName = it }, singleLine = true,
                                label = { Text("我的分类名称") })
                            Text("复制书籍归属到自己的独立分类，不复制原书、批注或进度，也不会恢复已移除的书。",
                                style = MaterialTheme.typography.bodySmall, color = p.ink2)
                        }
                    }
                },
                confirmButton = {
                    if (currentPartner) TextButton(enabled = copyName.isNotBlank(), onClick = {
                        category = null
                        update {
                            val copied = repository.copyPartnerGroupToMyShelf(owner, actor,
                                selectedGroup.groupId, copyName)
                            select(copied.groupId)
                            notice.showSnackbar("已复制为我的分类，原分类未改动")
                        }
                    }) { Text("复制为我的分类") }
                    else TextButton({ category = null; select(selectedGroup.groupId) }) { Text("查看分类") }
                },
                dismissButton = { Row {
                    if (currentPartner) {
                        TextButton({ deletingPartner = true }) { Text("删除分类", color = p.signal) }
                        TextButton({ category = null; select(selectedGroup.groupId) }) { Text("查看分类") }
                    }
                    TextButton({ category = null }) { Text("取消") }
                } },
            )
            return@let
        }
        var draft by remember(selectedGroup) { mutableStateOf(selectedGroup.name) }
        var deleting by remember(selectedGroup) { mutableStateOf(false) }
        var withBooks by remember(selectedGroup) { mutableStateOf(false) }
        me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
            onDismissRequest = { category = null },
            title = { Text(if (deleting) "删除「${selectedGroup.name}」？" else "编辑分类") },
            text = {
                if (!deleting) OutlinedTextField(draft, { draft = it }, singleLine = true, label = { Text("分类名称") })
                else Column {
                    listOf("书本保留在总书架", "书本一起移入已移除").forEachIndexed { index, label ->
                        Row(Modifier.fillMaxWidth().clickable { withBooks = index == 1 },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(withBooks == (index == 1), { withBooks = index == 1 })
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(enabled = deleting || draft.isNotBlank(), onClick = {
                category = null
                update {
                    if (deleting) {
                        repository.deleteGroup(owner, selectedGroup.groupId, withBooks)
                        if (tab == selectedGroup.groupId) select("all")
                    } else repository.renameGroup(owner, selectedGroup.groupId, draft)
                }
            }) { Text(if (deleting) "确认删除" else "保存") } },
            dismissButton = { Row {
                if (!deleting) TextButton({ deleting = true }) { Text("删除分类", color = p.signal) }
                TextButton({ category = null }) { Text("取消") }
            } },
        )
    }
    partnerUnlink?.let { (sourceGroup, items) ->
        me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
            onDismissRequest = { partnerUnlink = null },
            title = { Text("从 Aire 的分类移出？") },
            text = { Text("仅解除选中书籍在「" + sourceGroup.name + "」中的归属关系，保留原书、其他分类、双方阅读进度和批注。") },
            confirmButton = { TextButton(onClick = {
                partnerUnlink = null
                update {
                    repository.humanUnlinkPartnerGroupBooks(owner, actor, sourceGroup.groupId, items)
                    finish()
                    notice.showSnackbar("已移出此分类，书籍与阅读记录保留")
                }
            }) { Text("确认移出", color = p.signal) } },
            dismissButton = { TextButton({ partnerUnlink = null }) { Text("取消") } },
        )
    }
    val current = if (!shelfReady) null else lift.id?.let { id ->
        resolveShelfDetail(id, lift.seriesId, books, all, removed, series)
    }
    val choices = remember(chosen, ids) { chosen.filter { it in ids } }
    val expandedChoices = remember(choices, books, all, tray, removed) {
        if (tray) choices else selectedReadingItems(choices, books, all, removed)
    }
    LaunchedEffect(lift.id, shelfReady, current?.readingItemId) {
        if (lift.id != null && shelfReady) {
            if (current == null) lift.settle(false) else lift.trackChapter(current.readingItemId)
        }
    }
    BackHandler(
        panel.isNotEmpty() || lift.id != null || edit || surfaceTab != 0 || tab != "all" || query.isNotEmpty()
    ) {
        when {
            lift.id != null -> lift.settle(false)
            panel.isNotEmpty() -> panel = ""
            edit -> finish()
            surfaceTab != 0 -> surfaceTab = 0
            query.isNotEmpty() -> {
                query = ""
                focus.clearFocus()
            }
            else -> select("all")
        }
    }
    val noticeSource = rememberHazeState()
    Box(Modifier.fillMaxSize().testTag("reading.shelf")) {
        Box(Modifier.fillMaxSize().hazeSource(noticeSource).background(p.base)) {
        val spine = view == BindingView.Spine
        val trayOpen = panel in setOf("new", "group", "ungroup", "remove", "purge")
        val accent = if (p.night) Color(0xffc2cdda) else Color(0xff384f67)
        Box(
            Modifier.fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            if (p.night) Color(0xff20232b) else Color(0xfff1f3f5),
                            if (p.night) Color(0xff11141a) else Color(0xfffafafa),
                        )
                    )
                )
        )
        BoxWithConstraints(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
        ) {
            val zoom = LocalDensity.current.fontScale
            val availableWidth = maxWidth.value
            val narrow = availableWidth < 264 + 72 * zoom
            val compactSpine = spine && (narrow || tray)
            val behind = if (lift.id != null) Modifier.clearAndSetSemantics {} else Modifier
            Box(
                Modifier.fillMaxSize().then(behind).graphicsLayer {
                    val a = window(lift.progress, 0f, .49f)
                    alpha = 1f - a
                }
            ) {
                Box(Modifier.fillMaxSize().then(source)) {
                    AnimatedContent(
                        targetState = surfaceTab,
                        modifier = Modifier.fillMaxSize().clipToBounds(),
                        transitionSpec = {
                            if (quiet) EnterTransition.None togetherWith ExitTransition.None
                            else {
                                val direction = if (targetState > initialState) 1 else -1
                                slideInHorizontally(animationSpec = tween(250)) { it * direction } togetherWith
                                    slideOutHorizontally(animationSpec = tween(250)) { -it * direction }
                            }
                        },
                        label = "书架同级平移",
                    ) { page ->
                        val notes = page == 1
                        val settings = page == 2
                        val secondary = page != 0
                        val title = if (settings) "设置" else if (notes) "见闻" else if (tray) "共享已移除" else group?.name ?: (if (tab == "recent") "最近阅读" else series.find { it.seriesId == tab }?.title ?: "书架")
                        val heading = if (secondary) title else "$title · " + books.size
                        val room =
                            availableWidth - 74 - (if (secondary) 0 else if (spine && !compactSpine) 2 else 1) * 46
                        val em = min(26f, room / (zoom * heading.length * 1.12f)).coerceAtLeast(14f)
                        Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(start = 4.dp, end = 14.dp, top = 6.dp)
                            .heightIn(min = 54.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!secondary) back() else Spacer(Modifier.width(14.dp))
                        Text(
                            heading,
                            Modifier.weight(1f),
                            color = p.ink,
                            fontSize = em.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        if (!secondary) {
                            if (spine && !compactSpine) {
                                ShelfButton(
                                    ShelfTool.Search,
                                    enabled = !edit,
                                    active = expandedSearch || query.isNotEmpty(),
                                ) {
                                    expandedSearch = !expandedSearch
                                    if (!expandedSearch) {
                                        query = ""
                                        focus.clearFocus()
                                    }
                                    panel = ""
                                }
                            }
                            ShelfButton(
                                ShelfTool.Tune,
                                Modifier.testTag("reading.view"),
                                enabled = !edit,
                                active = panel == "view",
                            ) {
                                panel = if (panel == "view") "" else "view"
                                focus.clearFocus()
                            }
                            if (edit) ShelfButton(ShelfTool.Done, Modifier.testTag("reading.edit")) { finish() }
                        }
                    }
                    if (settings) {
                        settingsState.SaveableStateProvider("shelf-settings") {
                            ShelfSettings(repository, embedded = true, modifier = Modifier.weight(1f).fillMaxWidth())
                        }
                    } else if (notes) {
                        ShelfNotes(repository, actor, all, onOpenBook)
                    } else {
                        androidx.compose.animation.AnimatedVisibility(panel == "view") {
                            ShelfViewTools(
                                view,
                                sort,
                                tray,
                                group?.ownerActorId == owner,
                                migrating,
                                switch = {
                                    view = it
                                    panel = ""
                                    expandedSearch = query.isNotEmpty()
                                },
                                order = { sort = it },
                                toggleTray = {
                                    query = ""
                                    select(if (tray) "all" else "removed")
                                },
                                dropGroup = { panel = "ungroup" },
                                migrate = {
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
                            )
                        }
                        if (
                            !spine ||
                                (compactSpine && panel == "view") ||
                                expandedSearch ||
                                query.isNotBlank()
                        )
                            Row(
                                Modifier.padding(
                                    start = 21.dp,
                                    end = 12.dp,
                                    top = 3.dp,
                                    bottom = 3.dp,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ShelfQuery(query, !edit, Modifier.weight(1f)) { query = it }
                                Spacer(Modifier.width(8.dp))
                                ShelfButton(
                                    if (tray) ShelfTool.Grid else ShelfTool.Plus,
                                    enabled = !edit,
                                    name = if (tray) "回到书架" else "导入",
                                ) {
                                    if (tray) select("all") else pickFile()
                                }
                            }
                        if (!spine || expandedSearch || panel == "view" || tab != "all") {
                    @Composable
                    fun choice(key: String, label: String, cell: Modifier = Modifier) {
                        val active = tab == key
                        val classification = groups.firstOrNull { it.groupId == key }
                        val touch = remember(key) { MutableInteractionSource() }
                        val down by touch.collectIsPressedAsState()
                        val halo by animateFloatAsState(if (down) .18f else if (active) .09f else 0f, label = "分组")
                        Box(cell.height(44.dp).clip(CircleShape)
                            .background(p.accent.copy(alpha = halo))
                            .then(if (classification != null) Modifier.testTag("reading.group.$key") else Modifier)
                            .semantics { selected = active }
                            .combinedClickable(enabled = !edit, interactionSource = touch, indication = null,
                                onClick = { select(key) },
                                onLongClickLabel = classification?.let { "管理分类" },
                                onLongClick = classification?.let { target -> { category = target } }),
                            contentAlignment = Alignment.Center) {
                            Text(label, Modifier.padding(horizontal = 7.dp),
                                color = if (active) accent else p.ink2, fontSize = 14.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(Modifier.padding(horizontal = 14.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (tray) {
                            if (books.isNotEmpty() && !edit) {
                                Text("点选条目后可恢复", Modifier.padding(7.dp), color = p.ink2, fontSize = 13.sp)
                            }
                        } else {
                            val total = remember(all, removed) {
                                all.filterNot { it.readingItemId in removed }.distinctBy { it.shelfKey }.size
                            }
                            choice("all", "全部 · $total", Modifier.weight(1.22f))
                            choice("star", "收藏", Modifier.weight(.82f))
                            choice("loose", "我的未分组", Modifier.weight(1f))
                            ShelfButton(if (showGroups) ShelfTool.Fold else ShelfTool.Unfold, enabled = !edit) {
                                showGroups = !showGroups
                            }
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(!tray && showGroups) {
                        FlowRow(Modifier.padding(horizontal = 14.dp).fillMaxWidth().heightIn(max = 158.dp)
                            .verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            choice("recent", "最近阅读")
                            groups.forEach { choice(it.groupId, it.name) }
                        if (actor != owner && availableGroups.any { it.ownerActorId == actor }) {
                            TextButton(enabled = !edit, modifier = Modifier.testTag("reading.partner.organize"), onClick = {
                                if (managingPartner && group?.ownerActorId == actor) {
                                    select("all")
                                    chosen = arrayListOf()
                                }
                                managingPartner = !managingPartner
                            }) { Text(if (managingPartner) "收起伙伴分类" else "整理伙伴分类") }
                        }
                            TextButton(enabled = !edit, onClick = { sourceFolderId = null; sourceBrowser = true },
                                modifier = Modifier.testTag("reading.source.directory")) { Text("来源文件夹") }
                            ShelfButton(ShelfTool.Group, enabled = !edit, name = "新建分组") {
                                name = ""
                                panel = "new"
                            }
                        }
                    }
                }
                if (!spine)
                            HorizontalDivider(
                                Modifier.padding(horizontal = 21.dp),
                                .5.dp,
                                p.ink.copy(.07f),
                            )
                        if (trayOpen) {
                            val adding = panel == "new"
                            val purge = panel == "purge"
                            val dropping = panel == "ungroup"
                            val sorting = panel == "group"
                            // Only the restore panel may expand a selection. Purge always uses explicit IDs.
                            val book = remember(panel, tray, choices, all, removed) {
                                if (tray && panel == "remove") removedBookChapters(choices, all, removed)
                                else emptyList()
                            }
                            var wholeBook by remember(choices, book, panel) { mutableStateOf(false) }
                            val message =
                                when {
                                    dropping -> "删除「" + group?.name + "」，保留书籍"
                                    purge -> "彻底删除所选 ${choices.size} 项、进度和笔记？"
                                    wholeBook -> "恢复整本 · ${book.size} 章"
                                    tray -> "恢复所选 ${choices.size} 项"
                                    expandedChoices.size > choices.size ->
                                        "移除所选 ${choices.size} 本的全部内容（${expandedChoices.size} 项），原文与笔记保留"
                                    else -> "移除 " + choices.size + " 本，原文与笔记保留"
                                }
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ShelfButton(ShelfTool.Close) { panel = "" }
                                when {
                                    adding ->
                                        BasicTextField(
                                            name,
                                            { name = it },
                                            modifier =
                                                Modifier.weight(1f).testTag("reading.group.name"),
                                            singleLine = true,
                                            textStyle = TextStyle(color = p.ink, fontSize = 15.sp),
                                            cursorBrush = SolidColor(accent),
                                            decorationBox = { inner ->
                                                Box(Modifier.heightIn(min = 44.dp).padding(horizontal = 6.dp),
                                                    contentAlignment = Alignment.CenterStart) {
                                                    if (name.isEmpty()) Text("分组名称", color = p.ink2,
                                                        style = TextStyle(fontSize = 15.sp))
                                                    inner()
                                                }
                                            },
                                        )
                                    sorting ->
                                        Row(
                                            Modifier.weight(1f)
                                                .horizontalScroll(rememberScrollState())
                                        ) {
                                            group?.takeIf { it.ownerActorId == actor && actor != owner }?.let { sourceGroup ->
                                                ShelfAction("移出 Aire 的分类", enabled = expandedChoices.isNotEmpty()) {
                                                    partnerUnlink = sourceGroup to expandedChoices.toList()
                                                }
                                            }
                                            mine.forEach { g ->
                                                val members = ownMembershipByGroup[g.groupId].orEmpty()
                                                val any = expandedChoices.any { it in members }
                                                val all = expandedChoices.isNotEmpty() && expandedChoices.all { it in members }
                                                if (!all) ShelfAction("加入 " + g.name, enabled = expandedChoices.isNotEmpty()) {
                                                    update {
                                                        repository.setGroupMembers(owner, g.groupId, expandedChoices, true)
                                                        // Always show the actual user-owned destination after adding.
                                                        select(g.groupId)
                                                        notice.showSnackbar("已加入我的分类「" + g.name + "」，对方分类保留")
                                                    }
                                                }
                                                if (any) ShelfAction("移出 " + g.name) {
                                                    update {
                                                        repository.setGroupMembers(owner, g.groupId, expandedChoices, false)
                                                        finish()
                                                        notice.showSnackbar("已从我的分类「" + g.name + "」移出，对方分类保留")
                                                    }
                                                }
                                            }
                                            ShelfAction("新建分组") {
                                                name = ""
                                                panel = "new"
                                            }
                                        }
                                    else ->
                                        Text(
                                            message,
                                            Modifier.weight(1f),
                                            fontSize = 14.sp,
                                            color = p.ink,
                                        )
                                }
                                if (book.size > choices.size) {
                                    ShelfAction(if (wholeBook) "仅选中项" else "整本恢复") {
                                        wholeBook = !wholeBook
                                    }
                                }
                                if (!sorting)
                                    ShelfButton(
                                        ShelfTool.Done,
                                        enabled = when {
                                            adding -> name.isNotBlank()
                                            dropping -> group != null
                                            else -> choices.isNotEmpty()
                                        },
                                        name = "确认",
                                        tone =
                                            if (purge || dropping || (!adding && !tray)) p.signal else p.ink,
                                    ) {
                                        update {
                                            when {
                                                adding -> {
                                                    val g = repository.createGroup(owner, name)
                                                    if (choices.isNotEmpty())
                                                        repository.setGroupMembers(
                                                            owner,
                                                            g.groupId,
                                                            expandedChoices,
                                                            true,
                                                        )
                                                    select(g.groupId)
                                                }
                                                dropping -> {
                                                    if (group != null)
                                                        repository.deleteGroup(owner, group.groupId)
                                                    select("all")
                                                }
                                                purge -> {
                                                    repository.purgeShelf(owner, choices)
                                                    finish()
                                                }
                                                else -> {
                                                    val targets = if (wholeBook) book else expandedChoices
                                                    repository.setShelfRemoved(
                                                        owner,
                                                        targets,
                                                        !tray,
                                                    )
                                                    finish()
                                                }
                                            }
                                        }
                                    }
                            }
                        }
                        if (books.isEmpty()) {
                            Column(
                                Modifier.weight(1f).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    when {
                                        !shelfReady -> "正在打开书架…"
                                        searching -> "正在查找…"
                                        query.isNotBlank() -> "没有找到相关书籍"
                                        tray -> "这里还没有移除的书"
                                        tab == "all" -> "书架上还没有书"
                                        else -> "这里还没有书"
                                    },
                                    color = p.ink2,
                                )
                                if (shelfReady && tab == "all" && query.isBlank())
                                    ShelfAction("导入第一本书") { pickFile() }
                                Spacer(Modifier.height(80.dp))
                            }
                        } else
                            ShelfRows(books, byBook, if (tray) titles else labels, tray, view, position, edit, chosen, rail, lift, hold = { id ->
                                if (!edit) { edit = true; chosen = arrayListOf(id) }
                            }) {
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
                                        panel = ""
                                        lift.take(id, bounds, view == BindingView.Spine, b.seriesId)
                                        lift.settle(true)
                                    }
                                }
                            }
                    }
                        }
                    }
                }
                ShelfDock(
                    Modifier.align(Alignment.BottomCenter),
                    lens,
                    surfaceTab == 1,
                    edit,
                    choices.size,
                    tray,
                    quiet,
                    home = { surfaceTab = 0; focus.clearFocus() },
                    journal = { surfaceTab = 1; panel = ""; focus.clearFocus() },
                    settings = { surfaceTab = 2; panel = ""; focus.clearFocus() },
                    group = { panel = "group" },
                    remove = { panel = "remove" },
                    purge = { panel = "purge" },
                    backdrop = dockBackdrop,
                    settingsSelected = surfaceTab == 2,
                )
            }
            if (current != null) {
                BookFlight(
                    current,
                    lift,
                    repository,
                    actor,
                    byBook[current.readingItemId].orEmpty(),
                    current.seriesId?.let(labels::get),
                    localHits,
                    onOpenBook,
                    notice,
                )
            }
            }
        GlassNotice(notice, noticeSource, Modifier.align(Alignment.BottomCenter).padding(bottom = 82.dp))
        }
    }
}

@Composable
internal fun ShelfAction(name: String, enabled: Boolean = true, run: () -> Unit) {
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
            .background(Brush.verticalGradient(listOf(p.ink.copy(.055f), p.ink.copy(.038f))))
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
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("搜索书架", color = p.ink2, style = TextStyle(fontSize = 14.sp))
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
    labels: Map<String, String>,
    tray: Boolean,
    view: BindingView,
    position: LazyListState,
    editing: Boolean,
    selected: List<String>,
    rail: @Composable (Modifier) -> Unit,
    lift: BookLift,
    hold: (String) -> Unit,
    tap: (ReadingItemEntity, Rect) -> Unit,
) {
    val p = Infoset.palette
    if (view == BindingView.Spine) {
        SpineShelf(books, marks, editing, selected, rail, lift, hold, tap, labels, tray)
        return
    }
    val list = view == BindingView.List
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = shelfColumns(view, maxWidth.value, fontScale)
        val gap = 18.dp
        val width = (maxWidth - 42.dp - gap * (cols - 1)) / cols
        val side =
            when {
                list -> 100.dp
                else -> width / .72f
            }
        val stacks = remember(books, cols) { books.chunked(cols) }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = position,
            userScrollEnabled = lift.id == null,
            contentPadding = PaddingValues(top = 13.dp, bottom = 105.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(stacks, key = { if (tray) it.first().readingItemId else it.first().shelfKey }) { row ->
                Box(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(horizontal = 21.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        for (b in row) key(if (tray) b.readingItemId else b.shelfKey) {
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
                            val interaction = remember(id) { MutableInteractionSource() }
                            val pressed by interaction.collectIsPressedAsState()
                            val picked = editing && id in selected
                            val tint by animateFloatAsState(if (pressed) .15f else if (picked) .075f else 0f, label = "书卡按压")
                            val still = Infoset.env.reducedMotion
                            val push by animateFloatAsState(if (still) 1f else if (pressed) .944f else if (picked) .97f else 1f, InfosetMotion.release(), label = "书卡回弹")
                            val modifier =
                                Modifier.width(width).graphicsLayer {
                                    scaleX = push; scaleY = push
                                }
                                    .drawBehind {
                                        val inset = 4.dp.toPx()
                                        val radius = 16.dp.toPx()
                                        val band = Brush.linearGradient(listOf(p.accent, Color(0xFFA78AE8), Color(0xFF46BCC5)))
                                    if (picked) drawRoundRect(band,
                                            Offset(-inset, -inset), androidx.compose.ui.geometry.Size(size.width + 2 * inset, size.height + 2 * inset),
                                            androidx.compose.ui.geometry.CornerRadius(radius, radius), style = Stroke(1.4.dp.toPx()))
                                        drawRoundRect(band, Offset(-inset, -inset),
                                            androidx.compose.ui.geometry.Size(size.width + 2 * inset, size.height + 2 * inset),
                                            androidx.compose.ui.geometry.CornerRadius(radius, radius), alpha = tint)
                                    }
                                    .testTag("reading.book." + id)
                                    .semantics(mergeDescendants = true) {
                                        if (editing) this.selected = id in selected
                                    }
                                    .combinedClickable(
                                        enabled = lift.id == null, interactionSource = interaction, indication = null,
                                        onLongClickLabel = "多选", onLongClick = { hold(id) }
                                    ) {
                                        anchor
                                            ?.takeIf { it.isAttached }
                                            ?.let { tap(b, it.jacketBounds()) }
                                    }
                            @Composable
                            fun cover() {
                                Box(
                                    Modifier.width(if (list) 80.dp else width).height(side),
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
                                            SolidVolume(b, 0f, Modifier.fillMaxSize())
                                    }
                                    if (editing) {
                                        val chosen = id in selected
                                        val c = if (chosen) p.accent else p.sheet.copy(alpha = .80f)
                                        Box(
                                            Modifier.align(Alignment.TopEnd)
                                                .padding(top = 7.dp, end = 7.dp)
                                                .size(19.dp)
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
                                    b.seriesId?.let(labels::get)?.let { label ->
                                        Text(
                                            label,
                                            color = p.ink2,
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(top = 4.dp),
                                    ) {
                                        Text(
                                            progress,
                                            color = p.ink2,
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
                                    caption()
                                }
                        }
                    }
                }
            }
        }
    }
}

internal fun travelPose(source: Rect, destination: Rect, t: Float): Rect {
    if (t <= 0f) return source
    if (t >= 1f) return destination
    val u = smooth(t)
    val center = source.center + (destination.center - source.center) * u
    val length = mix(source.width, destination.width, u)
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
    activityLabel: String?,
    matches: Map<String, ReadingSearchHit>,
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
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = window(lift.progress, .38f, .955f) }) {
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
                activityLabel,
                matches,
            )
        }
        if (slot.width > 0f && viewport.width > 0f) {
            val t = lift.progress
            val target =
                if (attached?.isAttached == true) slot
                else slot.translate(0f, viewport.top - slot.bottom)
            val pose = travelPose(lift.source, target, t)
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
                SolidVolume(
                    book,
                    t,
                    Modifier.fillMaxSize(),
                    false,
                    mix(if (lift.fromSpine) .067f else -.022f, .119f, smooth(t)),
                    mix(if (lift.fromSpine) -.025f else .015f, -.041f, smooth(t)),
                    if (lift.fromSpine) -.018f * (1f - smooth(t)) else 0f,
                )
            }
            if (t < .91f && !lift.quiet) Box(Modifier.fillMaxSize().then(handle))
        }
    }
}
