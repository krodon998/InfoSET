package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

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
) {
    val p = Infoset.palette
    val blue = if (p.night) p.accent else Color(0xff316589)
    val id = book.readingItemId
    val version = book.documentVersion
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
        remember(doc, own) {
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
    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        userScrollEnabled = enabled,
        contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 90.dp),
    ) {
        item("cover") {
            Column(grip.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "‹ 存所",
                        Modifier.clickable(enabled, onClick = back)
                            .padding(vertical = 14.dp, horizontal = 2.dp),
                        color = blue,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        enabled = enabled,
                        onClick = {
                            val newValue = !favorite
                            scope.launch {
                                try {
                                    repository.setFavorite(id, newValue)
                                    favorite = newValue
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    notice.showSnackbar("收藏更新失败")
                                }
                            }
                        },
                    ) {
                        Text(
                            if (favorite) "★ 已收藏" else "☆ 收藏",
                            color = if (favorite) blue else p.ink2,
                        )
                    }
                    TextButton(enabled = enabled, onClick = { source = !source }) {
                        Text("来源", color = if (source) blue else p.ink2)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 22.dp),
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
                onClick = { onOpenBook(id, version, null, null) },
                enabled = enabled,
                modifier =
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reading.open.$id"),
                shape = RoundedCornerShape(12.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = blue,
                        contentColor = if (p.night) p.base else Color.White,
                        disabledContainerColor = blue,
                        disabledContentColor = if (p.night) p.base else Color.White,
                    ),
            ) {
                Text(
                    if (own == null) "开始阅读" else "继续阅读",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
            }
            Row(
                Modifier.padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(55.dp),
            ) {
                listOf("目录", "评论记录").forEachIndexed { i, label ->
                    val selected = history == (i == 1)
                    val color by animateColorAsState(if (selected) blue else p.ink2)
                    Column(
                        Modifier.width(IntrinsicSize.Max).clickable(enabled) { history = i == 1 }
                    ) {
                        Text(
                            label,
                            Modifier.padding(top = 14.dp, bottom = 10.dp, end = 8.dp),
                            fontSize = 16.sp,
                            color = color,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                        Spacer(
                            Modifier.fillMaxWidth()
                                .height(2.dp)
                                .background(if (selected) blue else Color.Transparent)
                        )
                    }
                }
            }
            HorizontalDivider(color = p.line)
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
            itemsIndexed(doc?.sections.orEmpty()) { i, chapter ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled) { onOpenBook(id, version, chapter.id, 0) }
                        .padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        chapter.title?.takeIf { it.isNotBlank() } ?: "第 ${i+1} 节",
                        Modifier.weight(1f),
                        color = if (own?.sectionId == chapter.id) blue else p.ink,
                        fontSize = 16.sp,
                    )
                    Text("›", color = blue, fontSize = 21.sp)
                }
                HorizontalDivider(color = p.line)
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
    val scope = rememberCoroutineScope()
    val comments by
        remember(repository, note.annotationId) { repository.observeComments(note.annotationId) }
            .collectAsState(initial = emptyList())
    var editing by rememberSaveable(actor, note.annotationId) { mutableStateOf(false) }
    var message by rememberSaveable(actor, note.annotationId) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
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
            TextButton(onClick = { editing = !editing }, enabled = enabled) {
                Text(if (editing) "收起" else "回复", color = p.accent)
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
            Spacer(Modifier.width(2.dp).fillMaxHeight().background(p.line2))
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
            Text("›", color = p.accent)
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
        if (editing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    message,
                    { message = it },
                    Modifier.weight(1f),
                    enabled = enabled && !sending,
                    maxLines = 5,
                    shape = RoundedCornerShape(14.dp),
                )
                TextButton(
                    enabled = enabled && message.isNotBlank() && !sending,
                    onClick = {
                        sending = true
                        scope.launch {
                            try {
                                repository.reply(INFOSET_USER_ACTOR_ID, note.annotationId, message)
                                message = ""
                                editing = false
                                failed = false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                sending = false
                            }
                        }
                    },
                ) {
                    Text(if (failed) "重试" else "发送", color = p.accent)
                }
            }
        }
    }
    HorizontalDivider(color = p.line)
}
