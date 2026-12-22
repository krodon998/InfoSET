package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.rikkahub.data.repository.DiaryStore
import me.rerere.rikkahub.data.vault.DiaryOwner
import me.rerere.rikkahub.data.vault.DiaryReceipt
import me.rerere.rikkahub.data.vault.DiaryTrashItem
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.*
import me.rerere.rikkahub.ui.theme.CustomColors

@Composable
internal fun DiaryRecycleBin(
    book: DiaryStore, revision: Long, reload: Int, busy: Boolean,
    close: () -> Unit, restore: (DiaryReceipt) -> Unit, purge: (DiaryReceipt) -> Unit,
) {
    var permanently by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var entries by remember(book) { mutableStateOf<List<DiaryTrashItem>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var confirm by remember(book, revision, reload) { mutableStateOf<DiaryTrashItem?>(null) }
    LaunchedEffect(book, revision, reload, retry) {
        failed = false
        try {
            entries = book.trash(DiaryOwner.YIN)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            entries = null
            failed = true
        }
    }
    confirm?.let { entry ->
        SoftwareAlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (permanently) "彻底删除 ${entry.record.day} 的这一篇？"
                else "恢复 ${entry.record.day} 的这一篇？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(entry.preview, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(if (permanently) "正文和附件将从本机永久删除，无法从回收站恢复。"
                        else "恢复后会回到原日期，Aire 也能重新阅读。")
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    confirm = null
                    if (permanently) purge(entry.record) else restore(entry.record)
                }) {
                    if (permanently) Text("彻底删除", color = MaterialTheme.colorScheme.error) else Text("恢复")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
    }
    val time = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("回收站") },
                navigationIcon = { LifeAction(HugeIcons.ArrowLeft01, "返回", close) },
                scrollBehavior = scroll, colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection).padding(bottom = LocalSoftwareDockInset.current),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { inset ->
        val rows = entries
        LazyColumn(
            Modifier.fillMaxSize().padding(inset), contentPadding = PaddingValues(16.dp, 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                failed -> item { TextButton(onClick = { retry++ }) { Text("读取回收站失败，点这里重试") } }
                rows == null || busy -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                rows.isEmpty() -> item { Text("回收站是空的。你删除的共享日记会留在这里。") }
                else -> {
                    item { Text("这里只显示你删除的共享日记。") }
                    items(rows, key = { it.record.receipt.toString() }) { entry ->
                        val deleted = time.format(Instant.ofEpochMilli(entry.record.deletedAt))
                        val files = if (entry.fileCount == 0) "" else " · ${entry.fileCount} 个附件"
                        CardGroup {
                            item(
                                headlineContent = { Text(entry.record.day + files) },
                                supportingContent = {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(entry.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text("$deleted 移入", style = MaterialTheme.typography.labelSmall)
                                    }
                                },
                                trailingContent = {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        IconButton(enabled = !busy,
                                            modifier = Modifier.semantics { contentDescription = "恢复" },
                                            onClick = { permanently = false; confirm = entry }) {
                                            GlyphIcon(Glyph.Reply, Infoset.palette.accent, size = 22.dp)
                                        }
                                        IconButton(enabled = !busy,
                                            modifier = Modifier.semantics { contentDescription = "彻底删除" },
                                            onClick = { permanently = true; confirm = entry }) {
                                            GlyphIcon(Glyph.Trash, MaterialTheme.colorScheme.error, size = 21.dp)
                                        }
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
