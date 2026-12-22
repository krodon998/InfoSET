package me.rerere.rikkahub.ui.pages.mailbox

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.MailboxDraftService
import org.koin.compose.koinInject

// Remove only the user's local placement. A sender cannot revoke a delivered
// letter, and migration receipts, references and locked originals stay intact.
internal object MailTrash {
    private val state = mutableStateOf<Set<String>?>(null)
    private fun store(context: Context) = context.getSharedPreferences("mail_local_trash", Context.MODE_PRIVATE)
    private val deleted = mutableStateOf<Set<String>?>(null)
    fun purged(context: Context) = deleted.value ?: store(context).getStringSet("purged", emptySet()).orEmpty()
    fun ids(context: Context): Set<String> = (state.value ?: store(context).getStringSet("ids", emptySet()).orEmpty()) + purged(context)
    fun purge(context: Context, id: String) {
        LetterFavorites.set(context, id, false)
        val gone = purged(context) + id
        val rest = ids(context) - gone
        store(context).edit().putStringSet("purged", gone).putStringSet("ids", rest).apply()
        deleted.value = gone
        state.value = rest
    }
    fun move(context: Context, id: String, remove: Boolean) {
        val next = if (remove) ids(context) + id else ids(context) - id
        store(context).edit().putStringSet("ids", next).apply()
        state.value = next
    }
}

internal fun shareLetter(context: Context, letter: MailboxLetterEntity) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, listOfNotNull(letter.title, letter.salutation, letter.body,
            letter.signature).joinToString("\n\n"))
    context.startActivity(Intent.createChooser(send, "分享信件"))
}

@Composable
internal fun LetterShareDialog(
    letter: MailboxLetterEntity,
    shareToChat: ((String, String) -> Unit)?,
    close: () -> Unit,
) {
    val context = LocalContext.current
    me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
        onDismissRequest = close,
        title = { Text(letter.title, maxLines = 2) },
        text = {
            Text(if (shareToChat == null) "通过系统分享信件全文" else "分享到叙说会附上全文，点发送后 Aire 才能看到。")
        },
        confirmButton = {
            if (shareToChat != null) {
                TextButton(onClick = {
                    close()
                    shareToChat(letter.id, listOfNotNull("信件 · " + letter.title, letter.salutation,
                        letter.body, letter.signature).joinToString("\n\n"))
                }) { Text("分享到叙说") }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = close) { Text("取消") }
                TextButton(onClick = { close(); shareLetter(context, letter) }) { Text("系统分享") }
            }
        },
    )
}

private data class RowInfo(val id: String, val label: String, val box: String)

@Composable
internal fun LetterManagement(padding: PaddingValues, shareToChat: ((String, String) -> Unit)?) {
    val dao = koinInject<MailboxLetterDAO>()
    val service = koinInject<MailboxDraftService>()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60000); now = System.currentTimeMillis() } }
    val upcoming by remember(now) { dao.observeUpcoming(now) }.collectAsState(emptyList())
    val ready by remember(now) { dao.observeReady(now) }.collectAsState(emptyList())
    val opened by remember(now) { dao.observeArchived(now) }.collectAsState(emptyList())
    val sent by remember { dao.observeManagementSent() }.collectAsState(emptyList())
    val drafts by remember { service.observeDrafts(INFOSET_USER_ACTOR_ID) }.collectAsState(emptyList())
    var sharing by remember { mutableStateOf<MailboxLetterEntity?>(null) }
    sharing?.let { LetterShareDialog(it, shareToChat) { sharing = null } }
    val hidden = MailTrash.ids(context)
    val rows = buildList {
        upcoming.forEach { add(RowInfo(it.id, "封存信件 · " + java.time.Instant.ofEpochMilli(it.unlockAt)
            .atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate(), "未到")) }
        ready.forEach { add(RowInfo(it.id, "待拆的信", "未拆")) }
        opened.forEach { add(RowInfo(it.id, it.title, "已拆")) }
        sent.forEach { add(RowInfo(it.id, it.title, "已寄")) }
        drafts.forEach { add(RowInfo(it.id, it.title, "未寄")) }
    }.distinctBy { it.id }
    var filter by remember { mutableStateOf("全部") }
    var selected by remember { mutableStateOf<RowInfo?>(null) }
    var deleting by remember { mutableStateOf<RowInfo?>(null) }
    val purged = MailTrash.purged(context)
    deleting?.let { row ->
        me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(onDismissRequest = { deleting = null },
            title = { Text("彻底删除？") },
            text = { Text(if (row.box == "未寄") "将永久删除本机草稿。" else "将永久移出本机信箱，无法恢复。已寄送的原件和迁入凭据保留。") },
            confirmButton = { TextButton(onClick = {
                deleting = null
                scope.launch {
                    if (row.box != "未寄" || dao.purgeOwnedDraft(row.id, INFOSET_USER_ACTOR_ID) == 1)
                        MailTrash.purge(context, row.id)
                }
            }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ deleting = null }) { Text("取消") } })
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item {
            Box(Modifier.padding(horizontal = 12.dp)) {
                me.rerere.rikkahub.ui.pages.chat.FolderStrip(
                    listOf("全部", "未拆", "已拆", "未到", "已寄", "未寄", "回收站").map { it to it },
                    filter) { filter = it }
            }
        }
        items(rows.filter { if (filter == "回收站") it.id in hidden && it.id !in purged
            else it.id !in hidden && (filter == "全部" || it.box == filter) }, key = { it.id }) { row ->
            ListItem(headlineContent = { Text(row.label) }, trailingContent = { Text(row.box) },
                modifier = Modifier.combinedClickable(onClick = { selected = row }, onLongClick = { selected = row }))
        }
    }
    selected?.let { row ->
        val remove = row.id !in hidden
        me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(onDismissRequest = { selected = null }, title = { Text(row.label) },
            text = { Text(if (remove) "从本机信箱移至回收站。保留原件及寄送记录。" else "恢复到原分类") },
            confirmButton = { TextButton(onClick = {
                MailTrash.move(context, row.id, remove)
                selected = null
            }) { Text(if (remove) "删除" else "恢复") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { selected = null }) { Text("取消") }
                    if (!remove) TextButton(onClick = { selected = null; deleting = row }) {
                        Text("彻底删除", color = MaterialTheme.colorScheme.error)
                    }
                    if (remove && row.box in setOf("已拆", "已寄", "未寄")) TextButton(onClick = {
                        selected = null
                        scope.launch {
                            val letter = when (row.box) {
                                "已寄" -> dao.getSentByUser(row.id)
                                "未寄" -> drafts.firstOrNull { it.id == row.id }
                                else -> dao.getOpened(row.id, System.currentTimeMillis())
                            }
                            sharing = letter
                        }
                    }) { Text("分享") }
                }
            })
    }
}
