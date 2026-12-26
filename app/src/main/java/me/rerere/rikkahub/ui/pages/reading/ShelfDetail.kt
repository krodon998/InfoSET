package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

// The same hairline, 24-unit view box and touch target in the book, margin and tray.
internal enum class LeafGlyph(val geometry: String) {
    Back("M15.5 4.5 8 12l7.5 7.5"),
    Forward("M9 5l7 7-7 7"),
    Close("M5 5l14 14M5 19 19 5"),
    Pencil("M4 16l12-12 4 4-12 12-5 1zM14 6l4 4"),
    Source(
        "M9.3 7.5l3.5-3.5a5 5 0 0 1 7 7l-3.5 3.5M7.7 9.5 4.2 13a5 5 0 0 0 7 7l3.5-3.5M8.5 15.5l7-7"
    ),
    Star("M12 2.2 15 8.6 22 9.5 16.8 14.4 18.1 21.5 12 18 5.9 21.5 7.2 14.4 2 9.5 9 8.6Z"),
    Chapters("M3 5h1M8 5h13M3 12h1M8 12h13M3 19h1M8 19h9"),
    Notes("M8 4h8q5 0 5 5v4q0 5-5 5h-4l-5 3v-3q-4-.5-4-5V9q0-5 5-5ZM7.5 9.3h9m-9 4h6"),
    Search("M17 10.2a6.9 6.9 0 1 1-13.8 0 6.9 6.9 0 1 1 13.8 0ZM15 15.3l5.9 5.9"),
    Before("M5.5 5v14M18 5l-7 7 7 7"),
    After("M18.5 5v14M6 5l7 7-7 7"),
    Sun(
        "M16.5 12a4.5 4.5 0 1 1-9 0 4.5 4.5 0 1 1 9 0ZM12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.4 1.4m11.2 11.2L19 19M5 19l1.4-1.4M17.6 6.4 19 5"
    ),
    Moon("M20.8 14.6A9.2 9.2 0 0 1 9.5 3.3 9.1 9.1 0 1 0 20.8 14.6Z"),
    Tune(
        "M3 7h4m5 0h9M3 17h9m5 0h4M12 7a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0ZM17 17a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0Z"
    ),
    Expand("M10 4H4v6M14 20h6v-6M4 4l6 6m4 4 6 6"),
    Reply("M10 5l-7 6 7 6v-4q8 0 11 6-1-10-11-10Z"),
    Send("M12 20V4m-6 6 6-6 6 6"),
    Save("M4 12l5.5 5.5L20 6.5"),
    Up("M5 15l7-7 7 7"),
    Down("M5 9l7 7 7-7"),
}

@Composable
internal fun LeafIcon(glyph: LeafGlyph, ink: Color, side: Dp = 22.dp, filled: Boolean = false) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.geometry).toPath() }
    Canvas(Modifier.size(side)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            if (filled) drawPath(path, ink)
            drawPath(
                path,
                ink,
                style = Stroke(1.65f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
internal fun LeafAction(
    glyph: LeafGlyph,
    label: String,
    tint: Color,
    enabled: Boolean = true,
    active: Boolean? = null,
    action: () -> Unit,
) {
    val ink by animateColorAsState(if (enabled) tint else tint.copy(alpha = .27f))
    Box(
        Modifier.size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = action)
            .semantics {
                contentDescription = label
                if (active != null) selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        LeafIcon(glyph, ink, filled = glyph == LeafGlyph.Star && active == true)
    }
}

private val dayBinding = Color(0xff476376)
private val duskBinding = Color(0xffb4ccdb)

@Composable
internal fun ShelfDetail(
    book: ReadingItemEntity,
    repository: ReadingRepository,
    actor: String,
    marks: List<ReadingProgressEntity>,
    onOpenBook: (String, Int, String?, Int?) -> Unit,
    back: () -> Unit,
    slot: Modifier,
    grip: Modifier,
    enabled: Boolean,
    notice: SnackbarHostState,
    activityLabel: String? = null,
    matches: Map<String, ReadingSearchHit> = emptyMap(),
) {
    val p = Infoset.palette
    val blue = if (p.night) duskBinding else dayBinding
    val id = book.readingItemId
    val version = book.documentVersion
    val target = matches[id]?.takeIf { it.item.documentVersion == version }
    val chapters by remember(repository, book.seriesId) {
        repository.observeBookChapters(book.seriesId)
    }.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var doc by remember(id, version) { mutableStateOf<ReadingDocument?>(null) }
    var failed by remember(id, version) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var history by rememberSaveable(id) { mutableStateOf(false) }
    var source by rememberSaveable(id) { mutableStateOf(false) }
    var favorite by remember(id, book.favorite) { mutableStateOf(book.favorite) }
    val own =
        marks.firstOrNull {
            it.actorId == INFOSET_USER_ACTOR_ID &&
                it.readingItemId == id &&
                it.documentVersion == version
        }
    LaunchedEffect(id, version, retry) {
        failed = false
        try {
            doc = repository.openDocument(id, version, markOpened = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val excerpt =
        target?.excerpt ?: remember(doc, own) {
            val sections = doc?.sections.orEmpty()
            val section =
                sections.firstOrNull { it.id == own?.sectionId }
                    ?: sections.firstOrNull { it.text.isNotBlank() }
            val text = section?.text.orEmpty()
            val pos = (own?.anchorOffset ?: 0).coerceIn(0, text.length)
            val start = text.lastIndexOf('\n', pos - 1).plus(1).takeIf { pos - it < 80 } ?: pos
            text.substring(start, minOf(start + 260, text.length)).trim().ifBlank {
                text.take(150).trim()
            }
        }
    val threads =
        if (history) {
            val notes by
                remember(repository, actor) { repository.observeShelfNotes(actor) }
                    .collectAsState(initial = emptyList())
            remember(notes, id, actor) {
                notes.filter {
                    it.readingItemId == id &&
                        (it.actorId == actor || it.actorId == INFOSET_USER_ACTOR_ID)
                }
            }
        } else emptyList()
    if (source) BookEditor(chapters.find { it.readingItemId == id } ?: book, repository) { source = false }
    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        userScrollEnabled = enabled,
        contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 90.dp),
    ) {
        item("cover") {
            Column(grip.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LeafAction(LeafGlyph.Back, "返回存所", p.ink, enabled, action = back)
                    Spacer(Modifier.weight(1f))
                    LeafAction(
                        LeafGlyph.Star,
                        if (favorite) "取消收藏" else "收藏",
                        if (favorite) blue else p.ink2,
                        enabled,
                        favorite,
                    ) {
                        val newValue = !favorite
                        scope.launch {
                            try {
                                repository.setFavorite(id, newValue)
                                favorite = newValue
                            } catch (e: CancellationException) {
                                throw e
                            } catch (error: Exception) {
                                notice.showSnackbar(readingWriteFailure(error, "收藏"))
                            }
                        }
                    }
                    LeafAction(
                        LeafGlyph.Pencil,
                        "编辑书籍",
                        if (source) blue else p.ink2,
                        enabled,
                        source,
                    ) {
                        source = !source
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(122.dp).then(slot))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            book.title,
                            fontFamily = FontFamily.Serif,
                            fontSize = 26.sp,
                            lineHeight = 33.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.ink,
                        )
                        Spacer(Modifier.height(7.dp))
                        Text(
                            listOfNotNull(
                                    book.author?.takeIf { it.isNotBlank() },
                                    activityLabel,
                                    own?.let {
                                        "读到 ${(it.progress.coerceIn(0f,1f)*100).roundToInt()}%"
                                    } ?: "未读",
                                )
                                .joinToString("  ·  "),
                            color = p.ink,
                            fontSize = 15.sp,
                        )
                        if (excerpt.isNotEmpty()) {
                            Spacer(Modifier.height(9.dp))
                            Text(
                                excerpt,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = p.ink2,
                                fontSize = 15.sp,
                                lineHeight = 23.sp,
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(source) {
                SelectionContainer {
                    Text(
                        "${book.sourceKind.uppercase()}   ·   v$version\n${book.sourcePath}",
                        Modifier.padding(bottom = 16.dp),
                        fontSize = 14.sp,
                        color = p.ink2,
                    )
                }
            }
            Button(
                onClick = { onOpenBook(id, version, target?.sectionId, target?.anchorOffset) },
                enabled = enabled,
                modifier =
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reading.open.$id"),
                shape = RoundedCornerShape(24.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = blue,
                        contentColor = if (p.night) p.base else Color.White,
                        disabledContainerColor = blue,
                        disabledContentColor = if (p.night) p.base else Color.White,
                    ),
            ) {
                Text(
                    when {
                        target?.sectionId != null -> "读到匹配处"
                        own == null -> "开始阅读"
                        else -> "继续阅读"
                    },
                    fontWeight = FontWeight.Medium,
                    fontSize = 16.sp,
                )
            }
            Row(
                Modifier.padding(top = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                listOf("目录", "评论记录").forEachIndexed { i, label ->
                    val selected = history == (i == 1)
                    val color by animateColorAsState(if (selected) blue else p.ink2)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LeafAction(
                            if (i == 0) LeafGlyph.Chapters else LeafGlyph.Notes,
                            label,
                            color,
                            enabled,
                            selected,
                        ) {
                            history = i == 1
                        }
                        Spacer(
                            Modifier.width(25.dp)
                                .height(2.dp)
                                .background(if (selected) blue else Color.Transparent, CircleShape)
                        )
                    }
                }
            }
            HorizontalDivider(color = p.ink.copy(alpha = .085f))
        }
        if (history) {
            if (threads.isEmpty())
                item { Text("还没有评论", Modifier.padding(vertical = 22.dp), color = p.ink2) }
            items(threads, key = { it.annotationId }) { note ->
                ShelfThread(repository, actor, note, null, enabled, onOpenBook)
            }
        } else {
            if (failed)
                item { TextButton(enabled = enabled, onClick = { retry++ }) { Text("重新加载目录") } }
            else if (doc == null)
                item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = blue) }
            if (chapters.isNotEmpty()) itemsIndexed(chapters, key = { _, chapter -> chapter.readingItemId }) { i, chapter ->
                val hit = matches[chapter.readingItemId]?.takeIf { it.item.documentVersion == chapter.documentVersion }
                Row(Modifier.fillMaxWidth().clickable(enabled) {
                    onOpenBook(chapter.readingItemId, chapter.documentVersion, hit?.sectionId, hit?.anchorOffset)
                }.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("第 ${i + 1} 章", color = p.ink2, fontSize = 13.sp, modifier = Modifier.padding(end = 14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(chapter.title, color = if (chapter.readingItemId == id || hit != null) blue else p.ink)
                        hit?.excerpt?.let { text ->
                            Text(text.trim(), color = p.ink2, fontSize = 13.sp, lineHeight = 18.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (hit != null) LeafIcon(LeafGlyph.Search, blue, 16.dp)
                    if (chapter.documentVersion > 1) {
                        Text("v${chapter.documentVersion}", Modifier.padding(horizontal = 8.dp), color = p.ink2, fontSize = 12.sp)
                    }
                    LeafIcon(LeafGlyph.Forward, p.ink3, 16.dp)
                }
                HorizontalDivider(color = p.ink.copy(alpha = .085f))
            } else if (book.seriesId.isNullOrBlank()) itemsIndexed(doc?.sections.orEmpty()) { i, chapter ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled) {
                            onOpenBook(id, version, chapter.id, target?.takeIf { it.sectionId == chapter.id }?.anchorOffset ?: 0)
                        }
                        .padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        chapter.title?.takeIf { it.isNotBlank() } ?: "第 ${i+1} 节",
                        Modifier.weight(1f),
                        color = if (own?.sectionId == chapter.id) blue else p.ink,
                        fontSize = 16.sp,
                    )
                    LeafIcon(LeafGlyph.Forward, p.ink3, 16.dp)
                }
                HorizontalDivider(color = p.ink.copy(alpha = .085f))
            }
        }
    }
}

@Composable
internal fun ShelfNotes(
    repository: ReadingRepository,
    actor: String,
    books: List<ReadingItemEntity>,
    onOpenBook: (String, Int, String?, Int?) -> Unit,
) {
    val notes by
        remember(repository, actor) { repository.observeShelfNotes(actor) }
            .collectAsState(initial = emptyList())
    val map = remember(books) { books.associateBy { it.readingItemId } }
    val visible =
        remember(notes, map, actor) {
            notes.filter {
                it.readingItemId in map &&
                    (it.actorId == actor || it.actorId == INFOSET_USER_ACTOR_ID)
            }
        }
    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = 21.dp, end = 21.dp, bottom = 108.dp),
    ) {
        if (visible.isEmpty())
            item {
                Text("还没有划线或段评", Modifier.padding(vertical = 24.dp), color = Infoset.palette.ink2)
            }
        items(visible, key = { it.annotationId }) { note ->
            ShelfThread(repository, actor, note, map[note.readingItemId]?.title, true, onOpenBook)
        }
    }
}

@Composable
private fun ShelfThread(
    repository: ReadingRepository,
    actor: String,
    note: ReadingAnnotationEntity,
    title: String?,
    enabled: Boolean,
    onOpenBook: (String, Int, String?, Int?) -> Unit,
) {
    val p = Infoset.palette
    val blue = if (p.night) duskBinding else dayBinding
    val scope = rememberCoroutineScope()
    val comments by
        remember(repository, note.annotationId) { repository.observeComments(note.annotationId) }
            .collectAsState(initial = emptyList())
    var editing by rememberSaveable(actor, note.annotationId) { mutableStateOf(false) }
    var message by rememberSaveable(actor, note.annotationId) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var failure by remember(note.annotationId) { mutableStateOf<String?>(null) }
    var remove by remember(note.annotationId) { mutableStateOf(false) }
    if(remove) me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
        title={Text("删除这一条批注？")},text={Text("将一并删除此条下的回复，保留原文和其他批注。")},
        onDismissRequest={remove=false},confirmButton={
            TextButton(onClick={
                remove=false
                scope.launch {
                    try {
                        repository.removeAnnotation(INFOSET_USER_ACTOR_ID, note.annotationId)
                        failure = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failure = readingWriteFailure(e, "删除批注")
                    }
                }
            }) { Text("删除") }
        },dismissButton={TextButton(onClick={remove=false}) {Text("取消")}}
    )
    fun who(id: String) = if (id == INFOSET_USER_ACTOR_ID) "我" else "Aire"
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOfNotNull(title, "v${note.documentVersion}", who(note.actorId))
                    .joinToString("   ·   "),
                Modifier.weight(1f),
                color = p.ink2,
                fontSize = 14.sp,
            )
            if(note.actorId==INFOSET_USER_ACTOR_ID) LeafAction(LeafGlyph.Close,"删除批注",p.ink2,enabled) { remove=true }
            LeafAction(
                if (editing) LeafGlyph.Close else LeafGlyph.Reply,
                if (editing) "收起回复" else "回复",
                blue,
                enabled,
            ) {
                editing = !editing
            }
        }
        Row(
            Modifier.fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clickable(enabled) {
                    onOpenBook(
                        note.readingItemId,
                        note.documentVersion,
                        note.sectionId,
                        note.startOffset,
                    )
                }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(2.dp).fillMaxHeight().background(blue.copy(.46f), CircleShape))
            Text(
                note.quote,
                Modifier.weight(1f).padding(horizontal = 12.dp),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                color = p.ink,
                fontFamily = FontFamily.Serif,
                fontSize = 18.sp,
                lineHeight = 27.sp,
            )
            LeafIcon(LeafGlyph.Forward, p.ink3, 16.dp)
        }
        note.note?.let { Text(it, Modifier.padding(top = 7.dp), color = p.ink) }
        comments
            .filter { it.actorId == actor || it.actorId == INFOSET_USER_ACTOR_ID }
            .forEach {
                Text(
                    "${who(it.actorId)}   ${it.body}",
                    Modifier.padding(top = 7.dp),
                    color = p.ink2,
                    fontSize = 15.sp,
                )
            }
        failure?.let { Text(it, color = p.ink2, fontSize = 14.sp) }
        if (editing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    message,
                    { message = it },
                    Modifier.weight(1f)
                        .background(p.ink.copy(.045f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 15.dp, vertical = 12.dp)
                        .semantics { contentDescription = "回复正文" },
                    enabled = enabled && !sending,
                    maxLines = 5,
                    textStyle = TextStyle(color = p.ink, fontSize = 16.sp),
                    cursorBrush = SolidColor(blue),
                )
                LeafAction(
                    LeafGlyph.Send,
                    if (failure != null) "重试" else "发送",
                    blue,
                    enabled && message.isNotBlank() && !sending,
                ) {
                    sending = true
                    scope.launch {
                        try {
                            repository.reply(INFOSET_USER_ACTOR_ID, note.annotationId, message)
                            message = ""
                            editing = false
                            failure = null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failure = readingWriteFailure(e, "发送回复")
                        } finally {
                            sending = false
                        }
                    }
                }
            }
        }
    }
    HorizontalDivider(color = p.ink.copy(alpha = .085f))
}

@Composable
internal fun BookEditor(book: ReadingItemEntity, repository: ReadingRepository, close: () -> Unit) {
    key(book.readingItemId) {
        // The save precondition belongs to the version that populated this draft.
        val original = remember { book }
        BookDraft(original, repository, close)
    }
}

@Composable
private fun BookDraft(book: ReadingItemEntity, repository: ReadingRepository, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(book.title) }
    var author by remember { mutableStateOf(book.author.orEmpty()) }
    var body by remember { mutableStateOf<String?>(null) }
    var initialBody by remember { mutableStateOf<String?>(null) }
    var otherGroups by remember { mutableStateOf(listOf<ReadingGroupEntity>()) }
    var newGroupName by remember { mutableStateOf<String?>(null) }
    var groups by remember { mutableStateOf(listOf<ReadingGroupEntity>()) }
    var before by remember { mutableStateOf(setOf<String>()) }
    var after by remember { mutableStateOf(setOf<String>()) }
    var ready by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try {
            body = repository.editableText(book)
            initialBody = body
            val classification = repository.bookClassifications(book.readingItemId)
            groups = classification.ownGroups
            otherGroups = classification.otherGroups
            before = classification.selected
            after = before
            ready = true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "载入失败，原书未改动" }
    }
    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text("编辑书籍") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("书名") }, singleLine = true)
                OutlinedTextField(author, { author = it }, label = { Text("作者") }, singleLine = true)
                Text("我的分类 · 适用于整本书", style = MaterialTheme.typography.labelMedium)
                if (otherGroups.isNotEmpty()) Text("其他读者的分类（保留）：" + otherGroups.joinToString("、") { it.name },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    groups.forEach { g ->
                        val selected = g.groupId in after
                        FilterChip(selected, { after = if (selected) after - g.groupId else after + g.groupId },
                            label = { Text(g.name) })
                    }
                }
                if (newGroupName == null) TextButton({ newGroupName = "" }, enabled = ready && !saving) {
                    Text("新建我的分类")
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newGroupName.orEmpty(), { newGroupName = it }, modifier = Modifier.weight(1f),
                        singleLine = true, label = { Text("分类名称") }, enabled = !saving)
                    TextButton(enabled = !saving && !newGroupName.isNullOrBlank(), onClick = {
                        val name = newGroupName.orEmpty()
                        saving = true
                        scope.launch {
                            try {
                                val g = repository.createGroup(INFOSET_USER_ACTOR_ID, name)
                                groups = groups + g
                                after = after + g.groupId
                                newGroupName = null
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: "新建分类失败" }
                            finally { saving = false }
                        }
                    }) { Text("创建") }
                }
                body?.let { OutlinedTextField(it, { value -> body = value }, enabled = !saving, minLines = 4, maxLines = 9,
                    label = { Text("正文 · 保存新版本") }) }
                Text(book.sourcePath, style = MaterialTheme.typography.bodySmall)
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        }, dismissButton = { TextButton(enabled = !saving, onClick = close) { Text("取消") } },
        confirmButton = {
            TextButton(enabled = ready && !saving && title.isNotBlank(), onClick = {
                saving = true
                scope.launch {
                    try {
                        val metadataChanged = title.trim() != book.title || author.trim() != book.author.orEmpty() || body != initialBody
                        if (metadataChanged) repository.editBook(book, title, author, body, before, after)
                        else if (before != after) repository.updateMyBookClassifications(book.readingItemId, before, after)
                        close()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { saving = false; error = e.message ?: "保存失败，请核对原书版本与来源" }
                }
            }) { Text("保存") }
        })
}

private fun readingWriteFailure(error: Exception, action: String): String {
    val detail = when (error) {
        is IllegalArgumentException, is IllegalStateException -> error.message?.takeIf {
            it.length in 1..100 && it.any { c -> c in '一'..'龥' }
        }
        is java.io.IOException -> "无法读写本机存储，请检查可用空间"
        else -> null
    }
    return detail ?: "$action 未完成，写入时发生 ${error.javaClass.simpleName}，请刷新后再试"
}
