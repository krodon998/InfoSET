package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.*

private data class RetiredPlan(val id: String, val owner: String, val title: String, val task: Boolean, val time: Long)

@Composable
internal fun AgendaTrash(db: AppDatabase, tasks: TaskRepository, scheduler: RecoverySchedulerRepository,
                         user: String, actor: String, close: () -> Unit) {
    val events by remember { db.lifeDao().removedEvents(listOf(user, actor)) }.collectAsState(emptyList())
    val mine by remember { tasks.observeManaged(user) }.collectAsState(emptyList())
    val theirs by remember { tasks.observeManaged(actor) }.collectAsState(emptyList())
    val rows = (events.map { RetiredPlan(it.id, it.owner, it.title, false, requireNotNull(it.removedAt)) } +
        (mine + theirs).mapNotNull { task -> task.archivedAt?.let {
            RetiredPlan(task.id, task.ownerId, task.title, true, it)
        } }).sortedByDescending { it.time }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<RetiredPlan?>(null) }
    var error by remember { mutableStateOf("") }
    fun applyChange(row: RetiredPlan, purge: Boolean) {
        if (busy || row !in rows) return
        busy = true
        error = ""
        target = null
        scope.launch {
            try {
                if (row.task) {
                    if (purge) tasks.purgeRetired(row.owner, row.id) else tasks.restore(row.owner, row.id)
                } else {
                    val dao = db.lifeDao()
                    check((if (purge) dao.purgeEvent(row.id, row.owner) else dao.restoreEvent(row.id, row.owner)) == 1)
                }
                try { scheduler.reconcile(RecoveryReconcileReason.APP_START) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = "已保存，提醒需重新排程" }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "请先恢复父项、清除子项，或重新检查该安排。" }
            finally { busy = false }
        }
    }
    SoftwareAlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("最近删除") },
        text = {
            Column {
                if (error.isNotEmpty()) Text(error)
                if (rows.isEmpty()) Text("没有已删除的安排")
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(rows, key = { it.task.toString() + it.id }) { row ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(row.title, Modifier.weight(1f))
                            TextButton({ applyChange(row, false) }, enabled = !busy) { Text("恢复") }
                            TextButton({ target = row }, enabled = !busy) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(close, enabled = !busy) { Text("完成") } })
    target?.let { row ->
        SoftwareAlertDialog(onDismissRequest = { target = null }, title = { Text("彻底删除？") },
            text = { Text(row.title + "\n删除后无法恢复。") },
            confirmButton = { TextButton({ applyChange(row, true) }, enabled = !busy && row in rows) { Text("彻底删除") } },
            dismissButton = { TextButton({ target = null }) { Text("取消") } })
    }
}
