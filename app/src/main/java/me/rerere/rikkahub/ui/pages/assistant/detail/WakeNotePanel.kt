package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import org.koin.compose.koinInject

@Composable
internal fun WakeNotePanel(owner: String) = key(owner) {
    val tasks = koinInject<TaskRepository>()
    val context = LocalContext.current
    val notes = remember(owner, context) { WakeNotes(context, owner, tasks) }
    val rows by remember(owner) { tasks.observeOwned(owner) }.collectAsState(initial = emptyList())
    val visible = remember(rows) { wakeRows(owner, rows) }
    val revision by WakeNotes.version.collectAsState()
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var expiresAt by remember { mutableStateOf(emptyMap<String, Long>()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var editing by remember { mutableStateOf<WakeRef?>(null) }
    var error by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(10) }
    val scope = rememberCoroutineScope()
    val t = Infoset.type
    val p = Infoset.palette
    LaunchedEffect(revision, rows, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                while (true) {
                    val view = notes.selection()
                    selected = view.rows.mapTo(hashSetOf()) { it.id }
                    expiresAt = view.expiresAt
                    val next = view.expiresAt.values.minOrNull() ?: break
                    delay((next - System.currentTimeMillis()).coerceAtLeast(1L))
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { selected = emptySet(); expiresAt = emptyMap(); error = "便签读取失败" }
        }
    }
    fun setDeadline(ref: WakeRef, until: Long?) {
        scope.launch {
            try {
                notes.change(ref.id, true, expected = ref, editExpiry = true, until = until, requirePinned = true)
                error = ""
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { error = "请选择未来的时间，并确认这条便签仍被选中。" }
        }
    }
    editing?.let { ref ->
        if (ref.id in selected) WakeExpiryChooser(expiresAt[ref.id], { editing = null }) { until ->
            editing = null
            setDeadline(ref, until)
        } else LaunchedEffect(ref) { editing = null }
    }
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IText("给醒来的我", t.title, Modifier.weight(1f))
        IText("${selected.size} / 6", t.label)
    }
    if (!expanded) visible.filter { it.id in selected }.take(6).forEach { row ->
        IText("· " + row.title, t.bodySmall, color = p.ink2)
    }
    if (expanded) {
        IText("将选中的公开待办在下一个压缩检查点带进主叙说。撤销、完成、归档、变更或便签到期会撤下；不改变待办本身的截止时间。", t.bodySmall, color = p.ink2)
        if (visible.isEmpty()) IText("还没有可选的待办", t.bodySmall)
        visible.sortedByDescending { it.id in selected }.take(limit).forEach { row ->
            key(row.id) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    IText(row.title, t.bodySmall, Modifier.weight(1f))
                    SetGlassSwitch(row.id in selected, { include ->
                        scope.launch {
                            try { notes.change(row.id, include, row.wakeRef()); error = "" }
                            catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { error = "待办已变动或常亮位置已满" }
                        }
                    }, enabled = row.id in selected || selected.size < 6)
                }
                if (row.id in selected) Row(verticalAlignment = Alignment.CenterVertically) {
                    val until = expiresAt[row.id]
                    TextButton({ editing = row.wakeRef() }) {
                        val text = until?.let { DateTimeFormatter.ofPattern("M月d日 HH:mm").format(
                            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) }
                        IText(if (text == null) "设置便签期限" else "撤下时间 · $text", t.label)
                    }
                    if (until != null) TextButton({ setDeadline(row.wakeRef(), null) }) { IText("不设期限", t.label) }
                }
            }
        }
        if (visible.size > limit) TextButton({ limit += 12 }) { IText("更多待办", t.label) }
        if (error.isNotBlank()) IText(error, t.bodySmall)
    }
}


/** Explicit wall time in the device zone; cancellation does not save. No background timer or task is scheduled. */
@Composable
private fun WakeExpiryChooser(previous: Long?, dismiss: () -> Unit, save: (Long) -> Unit) {
    val context = LocalContext.current
    val onDismiss by rememberUpdatedState(dismiss)
    val onSave by rememberUpdatedState(save)
    DisposableEffect(context, previous) {
        val zone = ZoneId.systemDefault()
        val initial = previous?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: ZonedDateTime.now(zone).plusDays(1)
        var time: android.app.TimePickerDialog? = null
        val date = android.app.DatePickerDialog(context, { _, year, month, day ->
            time = android.app.TimePickerDialog(context, { _, hour, minute ->
                val local = LocalDate.of(year, month + 1, day).atTime(LocalTime.of(hour, minute))
                onSave(local.atZone(zone).toInstant().toEpochMilli())
            }, initial.hour, initial.minute, true).also { it.setOnCancelListener { onDismiss() }; it.show() }
        }, initial.year, initial.monthValue - 1, initial.dayOfMonth)
        date.setOnCancelListener { onDismiss() }
        date.show()
        onDispose { date.dismiss(); time?.dismiss() }
    }
}
