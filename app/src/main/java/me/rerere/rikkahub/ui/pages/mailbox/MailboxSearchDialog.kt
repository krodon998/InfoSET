package me.rerere.rikkahub.ui.pages.mailbox

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class MailSearchSide { All, Received, Sent }

private data class SearchableLetter(
    val letter: MailboxLetterEntity,
    val sent: Boolean,
)

@Composable
internal fun MailboxSearchDialog(
    dao: MailboxLetterDAO,
    sentRecipientId: String? = null,
    onOpenReceived: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val now = remember { System.currentTimeMillis() }
    val zone = remember { ZoneId.systemDefault() }
    val opened by remember(dao, now) { dao.observeArchived(now) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val sent by remember(dao, sentRecipientId) {
        sentRecipientId?.let(dao::observeSentByUserTo) ?: dao.observeSentByUser()
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    var rows by remember { mutableStateOf<List<SearchableLetter>?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var side by rememberSaveable { mutableStateOf(MailSearchSide.All) }
    var date by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var selectedSent by remember { mutableStateOf<MailboxLetterEntity?>(null) }

    LaunchedEffect(opened, sent, now) {
        val receivedRows = opened.mapNotNull { row ->
            dao.getOpened(row.id, now)?.let { SearchableLetter(it, sent = false) }
        }
        val sentRows = sent.mapNotNull { row ->
            dao.getSentByUser(row.id, sentRecipientId)?.let { SearchableLetter(it, sent = true) }
        }
        rows = (receivedRows + sentRows).sortedByDescending { it.letter.writtenAt }
    }

    selectedSent?.let { letter ->
        AlertDialog(
            containerColor = Infoset.palette.paper,
            onDismissRequest = { selectedSent = null },
            title = { IText("已寄原文", Infoset.type.title) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    item {
                        Mono(mailSearchDate.format(Instant.ofEpochMilli(letter.writtenAt).atZone(zone)), micro = true)
                        IText(letter.body, Infoset.type.body)
                    }
                }
            },
            confirmButton = { QuietAction("返回搜索", { selectedSent = null }) },
        )
        return
    }

    val normalized = query.trim()
    val filtered = rows.orEmpty().filter { row ->
        val letter = row.letter
        val keyword = listOfNotNull(
            letter.title,
            letter.summary,
            letter.salutation,
            letter.body,
            letter.signature,
        ).any { normalized.isEmpty() || it.contains(normalized, ignoreCase = true) }
        val sideMatch = when (side) {
            MailSearchSide.All -> true
            MailSearchSide.Received -> !row.sent
            MailSearchSide.Sent -> row.sent
        }
        val dateMatch = date == null ||
            Instant.ofEpochMilli(letter.writtenAt).atZone(zone).toLocalDate() == date
        keyword && sideMatch && dateMatch
    }

    val context = LocalContext.current
    AlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = onDismiss,
        title = { IText("搜索信箱", Infoset.type.title) },
        text = {
            Column {
                IText("只搜索已经有权读取的信；未拆封收信不会进入这里。", Infoset.type.bodySmall)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { IText("关键词", Infoset.type.bodySmall) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row {
                    QuietAction(if (side == MailSearchSide.All) "· 全部 ·" else "全部", { side = MailSearchSide.All })
                    QuietAction(if (side == MailSearchSide.Received) "· 收信 ·" else "收信", { side = MailSearchSide.Received })
                    QuietAction(if (side == MailSearchSide.Sent) "· 寄信 ·" else "寄信", { side = MailSearchSide.Sent })
                }
                Row {
                    QuietAction(
                        date?.let { "日期 · $it" } ?: "日期 · 全部",
                        {
                            val seed = date ?: LocalDate.now(zone)
                            DatePickerDialog(
                                context,
                                { _, y, m, d -> date = LocalDate.of(y, m + 1, d) },
                                seed.year,
                                seed.monthValue - 1,
                                seed.dayOfMonth,
                            ).show()
                        },
                    )
                    if (date != null) QuietAction("清除日期", { date = null })
                }
                when {
                    rows == null -> IText("正在建立可读索引…", Infoset.type.bodySmall)
                    filtered.isEmpty() -> IText("没有匹配的信。", Infoset.type.bodySmall)
                    else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(filtered, key = { (if (it.sent) "sent:" else "received:") + it.letter.id }) { row ->
                            val letter = row.letter
                            QuietAction(
                                (if (row.sent) "寄信" else "收信") + " · " +
                                    mailSearchDate.format(Instant.ofEpochMilli(letter.writtenAt).atZone(zone)),
                                {
                                    if (row.sent) selectedSent = letter
                                    else onOpenReceived(letter.id)
                                },
                            )
                            IText(
                                letter.body.replace('\n', ' ').take(100),
                                Infoset.type.bodySmall,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { QuietAction("关闭", onDismiss) },
    )
}

private val mailSearchDate = DateTimeFormatter.ofPattern("yyyy.MM.dd")
