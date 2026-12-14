package me.rerere.rikkahub.ui.pages.software

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
internal fun MomentScheduleBox(
    vm: SoftwareHomeVM,
    authorLabel: String,
    files: FilesManager?,
    hasComposerContent: Boolean,
    onContinue: () -> Unit,
) {
    val rows by vm.scheduled.collectAsStateWithLifecycle(initialValue = emptyList())
    val editingScheduledAt by vm.editingScheduledAt.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }

    QuietAction(
        if (rows.isEmpty()) "定时发布" else "定时发布 · ${rows.size}",
        { open = true },
        enabled = !vm.scheduleBusy && !vm.publishing,
    )

    if (!open) return
    AlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = { if (!vm.scheduleBusy) open = false },
        title = { IText("定时发布", Infoset.type.title) },
        text = {
            Column {
                if (hasComposerContent) {
                    if (editingScheduledAt != null) {
                        QuietAction(
                            "保存排程修改",
                            { vm.saveScheduledChanges(files) },
                            enabled = !vm.scheduleBusy && !vm.draftBusy && !vm.publishing && !vm.importingVideo,
                        )
                    } else {
                        MomentScheduleCurrentAction(vm, authorLabel, files, hasComposerContent = true)
                    }
                }
                if (vm.scheduleFailed) IText("排程没有保存，请检查时间后重试。", Infoset.type.bodySmall)
                if (rows.isEmpty()) {
                    IText("还没有等待发布的动态。", Infoset.type.body)
                } else {
                    FadingColumn(Modifier.heightIn(max = 440.dp)) {
                        items(rows, key = { it.id }) { row ->
                            Column {
                                Mono(
                                    row.scheduledAt?.let { "计划 · " + scheduleTime.format(Date(it)) } ?: "计划时间缺失",
                                    micro = true,
                                )
                                IText(row.body?.takeIf { it.isNotBlank() } ?: "附件动态", Infoset.type.body, maxLines = 3)
                                QuietAction("编辑正文与附件", {
                                    vm.loadScheduled(row.id)
                                    open = false
                                    onContinue()
                                }, enabled = !vm.scheduleBusy && !vm.draftBusy)
                                QuietAction("修改发布时间", {
                                    pickMomentSchedule(context, row.scheduledAt) { at -> vm.reschedule(row.id, at) }
                                }, enabled = !vm.scheduleBusy)
                                QuietAction("转为草稿继续编辑", {
                                    vm.cancelScheduleToDraft(row.id, continueEditing = true)
                                    open = false
                                    onContinue()
                                }, enabled = !vm.scheduleBusy)
                                QuietAction("取消排程，留在草稿箱", {
                                    vm.cancelScheduleToDraft(row.id, continueEditing = false)
                                }, enabled = !vm.scheduleBusy)
                                QuietAction("现在发布", { vm.publishScheduledNow(row.id) }, enabled = !vm.scheduleBusy)
                                QuietAction(
                                    "删除",
                                    { vm.deleteScheduled(row.id) },
                                    enabled = !vm.scheduleBusy,
                                    color = Infoset.palette.ink3
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { QuietAction("关闭", { open = false }, enabled = !vm.scheduleBusy) },
    )
}

@Composable
internal fun MomentScheduleCurrentAction(
    vm: SoftwareHomeVM,
    authorLabel: String,
    files: FilesManager?,
    hasComposerContent: Boolean,
) {
    val editingScheduledAt by vm.editingScheduledAt.collectAsStateWithLifecycle()
    val context = LocalContext.current
    QuietAction(
        if (editingScheduledAt == null) "定时发布" else "修改发布时间",
        {
            pickMomentSchedule(context, editingScheduledAt) { at ->
                vm.scheduleCurrent(authorLabel, at, files)
            }
        },
        enabled = hasComposerContent &&
            !vm.scheduleBusy &&
            !vm.draftBusy &&
            !vm.publishing &&
            !vm.importingVideo,
    )
}

private fun pickMomentSchedule(
    context: Context,
    initial: Long? = null,
    onPicked: (Long) -> Unit,
) {
    val now = System.currentTimeMillis()
    val seed = Calendar.getInstance().apply {
        timeInMillis = initial?.takeIf { it > now } ?: (now + 60L * 60_000L)
    }
    DatePickerDialog(
        context,
        { _, year, month, day ->
            val date = Calendar.getInstance().apply {
                clear()
                set(year, month, day, seed.get(Calendar.HOUR_OF_DAY), seed.get(Calendar.MINUTE))
            }
            TimePickerDialog(
                context,
                { _, hour, minute ->
                    date.set(Calendar.HOUR_OF_DAY, hour)
                    date.set(Calendar.MINUTE, minute)
                    date.set(Calendar.SECOND, 0)
                    date.set(Calendar.MILLISECOND, 0)
                    val at = date.timeInMillis
                    if (at > System.currentTimeMillis()) onPicked(at)
                },
                seed.get(Calendar.HOUR_OF_DAY),
                seed.get(Calendar.MINUTE),
                true,
            ).show()
        },
        seed.get(Calendar.YEAR),
        seed.get(Calendar.MONTH),
        seed.get(Calendar.DAY_OF_MONTH),
    ).apply {
        datePicker.minDate = now - 1_000L
    }.show()
}

private val scheduleTime = SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.getDefault())
