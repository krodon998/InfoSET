package me.rerere.rikkahub.ui.pages.software

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.*
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Link01
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.repository.DiaryStore
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.paperGrain

internal fun DiaryPageView.sharingLabel(now: Long, mine: Boolean): String = when {
    access.pending -> if (mine) "Aire 想看" else "已申请"
    access.until == Long.MAX_VALUE -> "一直开放"
    access.active(now) -> "开放至 " + checkNotNull(access.until).clockLabel()
    events.lastOrNull()?.action == DiaryAction.DENY -> "暂时保留"
    events.lastOrNull()?.action == DiaryAction.REVOKE -> "已收起"
    access.until != null -> "开放已到期"
    else -> if (mine) "只给自己" else "私密"
}

private fun DiaryEvent.label() = when (action) {
    DiaryAction.REQUEST -> "申请查看"
    DiaryAction.WITHDRAW -> "撤回了申请"
    DiaryAction.DENY -> "婉拒了申请"
    DiaryAction.ALLOW_HOUR -> "开放一小时"
    DiaryAction.ALLOW_ALWAYS -> "一直开放"
    DiaryAction.REVOKE -> "收起了这一页"
}

@Composable
internal fun DiarySharing(row: DiaryPageView, now: Long, busy: Boolean, choose: (DiaryAction) -> Unit) {
    val mine = row.owner == DiaryOwner.YIN
    val p = Infoset.palette
    var history by remember(row.id) { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (mine) {
            if (row.access.active(now)) {
                TextButton(enabled = !busy, onClick = { choose(DiaryAction.REVOKE) }) { Text("收回分享") }
            } else {
                TextButton(enabled = !busy, onClick = { choose(DiaryAction.ALLOW_HOUR) }) { Text("给 Aire 看一小时") }
                TextButton(enabled = !busy, onClick = { choose(DiaryAction.ALLOW_ALWAYS) }) { Text("一直给他看") }
                if (row.access.pending) TextButton(enabled = !busy, onClick = { choose(DiaryAction.DENY) }) { Text("这次不啦") }
            }
        }
        if (row.events.isNotEmpty()) TextButton(onClick = { history = !history }) { Text(if (history) "合起记录" else "分享记录") }
    }
    if (history) {
        for (event in row.events.asReversed()) {
            Text("${diaryDay(event.at)}  ${event.at.clockLabel()}  ·  " +
                (if (event.actor == DiaryOwner.YIN) "我" else "Aire") + event.label(),
                Modifier.padding(vertical = 3.dp), color = p.ink2, style = Infoset.type.label)
        }
    }
}

private fun readAttachment(context: Context, uri: Uri): DiaryFile {
    val resolver = context.contentResolver
    val label = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }.orEmpty().filterNot { it.isISOControl() || it == '/' || it == '\\' }.take(180).ifBlank { "附件" }
    val data = ByteArrayOutputStream()
    checkNotNull(resolver.openInputStream(uri)).use { input ->
        val buf = ByteArray(16384)
        while (true) {
            val n = input.read(buf)
            if (n == -1) break
            require(data.size() + n <= 4_194_304)
            data.write(buf, 0, n)
        }
    }
    return DiaryFile(label, Base64.getEncoder().encodeToString(data.toByteArray()))
}

@Composable
internal fun DiaryAttachments(book: DiaryStore, row: DiaryPageView, expanded: Boolean) {
    val files = row.content?.files.orEmpty()
    if (!expanded) {
        Text("${files.size} 个附件", Modifier.padding(top = 6.dp), style = Infoset.type.label)
        return
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var selected by remember(row.id, row.version) { mutableIntStateOf(-1) }
    var status by remember(row.id) { mutableStateOf("") }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        if (target != null) scope.launch {
            status = try {
                withContext(Dispatchers.IO) {
                    // Recheck after the picker. Its round trip can outlive a temporary grant.
                    val latest = book.page(row.id, DiaryOwner.YIN)
                    check(latest.version == row.version)
                    val file = checkNotNull(latest.content).files[selected]
                    val bytes = Base64.getDecoder().decode(file.encoded)
                    try {
                        checkNotNull(context.contentResolver.openOutputStream(target, "wt")).use { it.write(bytes) }
                    } finally { bytes.fill(0) }
                }
                "已保存附件"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { "未保存，请重新打开这一页" }
        }
    }
    files.forEachIndexed { i, file ->
        TextButton(onClick = { selected = i; save.launch(file.name) }) {
            Text("另存  ·  " + file.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (status.isNotBlank()) Text(status, style = Infoset.type.label)
}

@Composable
internal fun DiaryEditor(book: DiaryStore, previous: DiaryPageView?, close: () -> Unit, saved: (UUID) -> Unit) {
    val p = Infoset.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val old = previous?.content
    var draft by remember { mutableStateOf(old?.body.orEmpty()) }
    var tags by remember { mutableStateOf(old?.tags.orEmpty().joinToString(" ")) }
    var files by remember { mutableStateOf(old?.files.orEmpty()) }
    var privatePage by remember { mutableStateOf(previous?.visibility == DiaryVisibility.PRIVATE) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val attach = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            busy = true
            scope.launch {
                try {
                    val file = withContext(Dispatchers.IO) { readAttachment(context, uri) }
                    require(files.size < 6 && files.sumOf { it.encoded.length } + file.encoded.length <= 11_184_820)
                    files = files + file
                    error = ""
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    error = "附件未加入。每个最多 4 MiB，每页最多 6 个、共 8 MiB。"
                } finally { busy = false }
            }
        }
    }
    BackHandler { if (!busy) close() }
    Box(Modifier.fillMaxSize().background(p.paper).padding(bottom = LocalSoftwareDockInset.current),
        contentAlignment = Alignment.TopCenter) {
        Column(Modifier.safeDrawingPadding().imePadding().widthIn(max = 720.dp).fillMaxSize()
            .paperGrain(.03f, p.night).verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LifeBack { if (!busy) close() }
                Spacer(Modifier.width(10.dp))
                Text(if (previous == null) "写今天" else "修改这一段", Modifier.weight(1f), style = Infoset.type.section, color = p.ink)
                LifePress({ if (!busy && previous == null) privatePage = !privatePage }) {
                    val ink = if (privatePage) p.accent else p.ink2
                    Canvas(Modifier.size(24.dp).semantics {
                        contentDescription = if (privatePage) "私密日记" else "共享日记"
                        stateDescription = if (previous == null) "轻点切换" else "已写入"
                    }) {
                        val d = size.width / 24f
                        drawRoundRect(ink, Offset(4*d, 10*d), Size(16*d, 12*d), CornerRadius(3*d), style = Stroke(1.7f*d))
                        drawArc(ink, 180f, 180f, false, Offset((if (privatePage) 7 else 12)*d, 2*d),
                            Size(10*d, 14*d), style = Stroke(1.7f*d))
                        drawCircle(ink, 1.5f*d, Offset(12*d, 16*d))
                    }
                }
            }
            Text(if (previous != null && privatePage) previous.sharingLabel(System.currentTimeMillis(), true)
                else if (privatePage) "只给自己" else "我们都能读",
                Modifier.align(Alignment.CenterHorizontally), style = Infoset.type.label, color = p.ink2)
            OutlinedTextField(draft, { if (it.length <= 60_000) draft = it }, Modifier.fillMaxWidth(),
                minLines = 11, maxLines = 24, enabled = !busy, textStyle = Infoset.type.bodyLong,
                placeholder = { Text("把今天留在这里…") }, shape = RoundedCornerShape(19.dp))
            OutlinedTextField(tags, { tags = it }, Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                placeholder = { Text("标签，用空格分开") }, shape = CircleShape)
            files.forEachIndexed { i, file ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(file.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = p.ink)
                    TextButton(enabled = !busy, onClick = { files = files.filterIndexed { j, _ -> j != i } }) { Text("移除") }
                }
            }
            if (error.isNotEmpty()) Text(error, style = Infoset.type.bodySmall, color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                LifeAction(HugeIcons.Link01, "添加附件") { if (!busy && files.size < 6) attach.launch(arrayOf("*/*")) }
                FilledTonalButton(enabled = !busy && draft.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val visibility = if (privatePage) DiaryVisibility.PRIVATE else DiaryVisibility.SHARED
                            val id = book.write(DiaryOwner.YIN, visibility, draft, tags.split(Regex("[，,\\s]+")), files,
                                previous?.id, previous?.version)
                            saved(id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error = "没能写入。请检查日期、标签长度或这一页是否刚有改动。"
                        } finally { busy = false }
                    }
                }) { Text(if (privatePage) "收进日记" else "写入合页") }
            }
        }
    }
}
