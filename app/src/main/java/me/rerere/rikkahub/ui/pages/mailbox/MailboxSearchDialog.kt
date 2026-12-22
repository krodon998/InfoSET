package me.rerere.rikkahub.ui.pages.mailbox

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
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
) {
    val byOpening = !sent && !hasLetterDate(letter.source)
    val timestamp = if (byOpening) letter.openedAt else letter.writtenAt
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MailboxSearchDialog(
    dao: MailboxLetterDAO,
    sentRecipientId: String? = null,
    favoriteIds: Set<String>? = null,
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

    val context = LocalContext.current
    val hidden = MailTrash.ids(context)
    fun visible(id: String) = id !in hidden && (favoriteIds == null || id in favoriteIds)
    LaunchedEffect(opened, sent, now, hidden, favoriteIds, sentRecipientId) {
        val receivedRows = opened.filter { visible(it.id) }.mapNotNull { row ->
            dao.getOpened(row.id, now)?.let { SearchableLetter(it, sent = false) }
        }
        val sentRows = sent.filter { visible(it.id) }.mapNotNull { row ->
            dao.getSentByUser(row.id, sentRecipientId)?.let { SearchableLetter(it, sent = true) }
        }
        rows = (receivedRows + sentRows).sortedByDescending { it.timestamp }
    }

    selectedSent?.let { letter ->
        SoftwareAlertDialog(
            containerColor = Infoset.palette.paper,
            onDismissRequest = { selectedSent = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IText("已寄原文", Infoset.type.title, Modifier.weight(1f))
                    SentLetterStar(letter.id)
                }
            },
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
            row.timestamp?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } == date
        visible(letter.id) && keyword && sideMatch && dateMatch
    }

    SoftwareAlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = onDismiss,
        title = { IText(if (favoriteIds == null) "搜索信箱" else "搜索收藏", Infoset.type.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                IText(if (favoriteIds == null) "搜索已拆和已寄出的信" else "仅搜索收藏的信件", Infoset.type.bodySmall)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { IText("关键词", Infoset.type.bodySmall) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (choice in MailSearchSide.entries) {
                        val active = side == choice
                        val label = when (choice) {
                            MailSearchSide.All -> "全部"
                            MailSearchSide.Received -> "收信"
                            MailSearchSide.Sent -> "寄信"
                        }
                        QuietAction(
                            label,
                            { side = choice },
                            modifier = Modifier.semantics { selected = active }
                                .then(
                                    if (active) {
                                        Modifier.background(
                                            Infoset.palette.lineFaint,
                                            RoundedCornerShape(16.dp)
                                        )
                                    } else {
                                        Modifier
                                    }
                                ),
                            color = if (active) Infoset.palette.accent else Infoset.palette.ink2,
                        )
                    }
                }
                FlowRow {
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
                    else -> LazyColumn(
                        Modifier.heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(filtered, key = { (if (it.sent) "sent:" else "received:") + it.letter.id }) { row ->
                            val letter = row.letter
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(Infoset.palette.sheet)
                                    .clickable(role = Role.Button, onClickLabel = "查看信件") {
                                        if (row.sent) selectedSent = letter else onOpenReceived(letter.id)
                                    }.heightIn(min = 48.dp).padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                IText(
                                    (if (row.sent) "寄信" else "收信") + row.timestamp?.let {
                                        (if (row.byOpening) " · 拆于 " else " · ") +
                                            mailSearchDate.format(Instant.ofEpochMilli(it).atZone(zone))
                                    }.orEmpty(),
                                    Infoset.type.label,
                                )
                                letter.title.takeIf { it.isNotBlank() }?.let {
                                    IText(
                                        it,
                                        Infoset.type.title,
                                        maxLines = 1
                                    )
                                }
                                IText(
                                    letter.body.replace('\n', ' ').take(100),
                                    Infoset.type.bodySmall,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { QuietAction("关闭", onDismiss) },
    )
}

private val mailSearchDate = DateTimeFormatter.ofPattern("yyyy.MM.dd")
