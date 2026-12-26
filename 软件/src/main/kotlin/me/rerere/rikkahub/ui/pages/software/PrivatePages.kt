package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import java.time.*
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.*
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.paperGrain

internal data class PrivateIndex(val rows: List<JournalStamp> = emptyList(), val issue: String? = null)

@Composable
internal fun journalIndex(actor: Uuid): PrivateIndex {
    val context = androidx.compose.ui.platform.LocalContext.current
    val revision by DeviceJournal.changes.collectAsState()
    return key(actor) {
        val state by produceState(PrivateIndex(issue = "正在读取…"), revision) {
            value = withContext(Dispatchers.IO) {
                try {
                    val binding = VaultBrainBinding(actor, Uuid.random(), "local", "device")
                    PrivateIndex(DeviceJournal.open(context, binding).stamps().filter { it.imported || it.kind != "JRN" })
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    PrivateIndex(issue = "本机私库读取失败，原件仍保留")
                }
            }
        }
        state
    }
}

internal fun Long.clockLabel(): String = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalTime().toString().take(5)

@Composable
internal fun PrivatePages(actor: Uuid, initial: UUID?, close: () -> Unit) = key(actor) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val index = journalIndex(actor)
    var selected by remember { mutableStateOf(initial) }
    var query by remember { mutableStateOf("") }
    var mode by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    val rows = remember(index, query, mode) {
        val term = query.trim()
        index.rows.filter { row ->
            (mode == 0 || row.kind == listOf("", "JRN", "HOF", "INT")[mode]) &&
                (
                    term.isEmpty() || row.day.contains(term) || row.tag.contains(term, true) ||
                        row.title.contains(term, true) || term == "#${row.position}"
                    )
        }.sortedBy { it.position ?: Int.MAX_VALUE }
    }
    val sequence = remember(index, mode) {
        index.rows.filter { mode == 0 || it.kind == listOf("", "JRN", "HOF", "INT")[mode] }
            .sortedBy { it.position ?: Int.MAX_VALUE }
    }
    val i = sequence.indexOfFirst { it.id == selected }
    val entry = sequence.getOrNull(i)
    LaunchedEffect(query, mode) { list.scrollToItem(0) }
    fun back() {
        if (selected != null && initial == null) selected = null else close()
    }
    Dialog(
        onDismissRequest = { back() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOff
        )
    ) {
        SoftwareVisualHost {
            val p = Infoset.palette
            val imported = index.rows.count { it.imported }
            Column(
                Modifier.fillMaxSize().background(p.paper).paperGrain(.035f, p.night)
                    .safeDrawingPadding().imePadding().padding(horizontal = 18.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundBack({ back() }, "返回")
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("迁入核对", style = Infoset.type.section)
                        Text("已迁入 $imported 条   ·   本机共 ${index.rows.size} 条", style = Infoset.type.label)
                    }
                    TextButton(onClick = close) { Text("关闭") }
                }
                if (index.issue != null) {
                    Text(index.issue, style = Infoset.type.bodySmall)
                } else if (entry == null) {
                    OutlinedTextField(
                        query,
                        { query = it },
                        Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = CircleShape,
                        placeholder = { Text("标题、日期、原编号或 #29") }
                    )
                    Spacer(Modifier.height(12.dp))
                    LifeTabs(listOf("全部", "日记", "交接", "意图"), mode, "vault.tabs") { mode = it }

                    LazyColumn(state = list, contentPadding = PaddingValues(vertical = 14.dp)) {
                        if (rows.isEmpty()) item { Text("这里还没有匹配的记录", style = Infoset.type.bodySmall) }
                        items(rows, key = { it.id.toString() }) { row ->
                            Column(Modifier.fillMaxWidth().clickable { selected = row.id }.padding(vertical = 13.dp, horizontal = 6.dp)) {
                                Text(
                                    listOfNotNull(
                                        row.position?.let { "#$it" },
                                        row.label,
                                        row.day,
                                        row.created.clockLabel(),
                                        if (row.matches == true) {
                                            "已核验"
                                        } else if (row.imported) {
                                            "待核验"
                                        } else {
                                            "本机"
                                        }
                                    ).joinToString("  ·  "),
                                    color = if (row.imported && row.matches != true) MaterialTheme.colorScheme.error else p.accent,
                                    style = Infoset.type.label
                                )
                                Text(
                                    if (row.kind == "JRN") "Aire 的私密日记" else row.title.ifBlank { row.tag },
                                    style = Infoset.type.body,
                                    maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            }
                            HorizontalDivider(color = p.lineFaint)
                        }
                    }
                } else if (entry.kind == "JRN") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Aire 的私密日记", style = Infoset.type.section)
                        Text(listOfNotNull(entry.position?.let { "#$it" }, entry.day, entry.created.clockLabel()).joinToString("  ·  "))
                        Text(if (entry.matches == true) "已迁入，正文摘要一致" else "待核验")
                        Text("在日记的合页里找到这一天，就能向 Aire 申请查看。", style = Infoset.type.body)
                        TextButton(onClick = { back() }) { Text("返回核对") }
                    }
                } else {
                    key(entry.id) {
                        var body by remember { mutableStateOf<String?>(null) }
                        var failed by remember { mutableStateOf(false) }
                        LaunchedEffect(index) {
                            try {
                                body = withContext(Dispatchers.IO) {
                                    DeviceJournal.open(context, VaultBrainBinding(actor, Uuid.random(), "local", "device")).inspect(entry.id)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            }
                        }
                        val shape = RoundedCornerShape(26.dp)
                        Column(
                            Modifier.weight(1f).fillMaxWidth().clip(shape)
                                .background(Brush.verticalGradient(listOf(Color(0xff142448), Color(0xff090f20))))
                                .paperGrain(.04f, true).padding(horizontal = 19.dp).verticalScroll(rememberScrollState())
                                .padding(vertical = 22.dp)
                        ) {
                            Text(
                                listOfNotNull(entry.position?.let { "#$it" }, entry.label, entry.day, entry.created.clockLabel())
                                    .joinToString("  ·  "),
                                style = Infoset.type.label,
                                color = Color(0xffb6ccff)
                            )
                            Spacer(Modifier.height(12.dp))
                            SelectionContainer {
                                Column {
                                    Text(entry.title.ifBlank { "未命名" + entry.label }, style = Infoset.type.section, color = Color.White)
                                    Text(entry.tag, Modifier.padding(vertical = 12.dp), style = Infoset.type.label, color = Color(0xffbac6e0))
                                    HorizontalDivider(color = Color.White.copy(.19f))
                                    Text(
                                        when {
                                            failed -> "本机记录未能通过读取校验"
                                            body == null -> "正在核对…"
                                            entry.imported -> "旧库迁入  ·  正文摘要一致"
                                            else -> "本机写入"
                                        },
                                        Modifier.padding(vertical = 12.dp),
                                        style = Infoset.type.label,
                                        color = Color(0xffefd298)
                                    )
                                    body?.let { Text(it, style = Infoset.type.bodyLong, color = Color(0xfff0f4ff)) }
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(enabled = i > 0, onClick = { selected = sequence[i - 1].id }) { Text("上一条") }
                        Text("${i + 1} / ${sequence.size}", style = Infoset.type.title)
                        TextButton(enabled = i < sequence.lastIndex, onClick = { selected = sequence[i + 1].id }) { Text("下一条") }
                    }
                }
            }
        }
    }
}
