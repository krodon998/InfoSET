package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.TaskRepository
import org.koin.compose.koinInject

@Composable
internal fun TaskPage(repository: TaskRepository = koinInject()) {
    val actor = INFOSET_USER_ACTOR_ID
    val tasks by remember(repository) { repository.observeOwned(actor) }.collectAsStateWithLifecycle(initialValue = null)
    var title by rememberSaveable { mutableStateOf("") }
    var draftId by rememberSaveable { mutableStateOf(UUID.randomUUID().toString()) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun submit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("待办", style = MaterialTheme.typography.headlineMedium)
            OutlinedTextField(title, { title = it }, enabled = !busy, singleLine = true, label = { Text("任务名称") })
            Button(enabled = !busy && title.isNotBlank(), onClick = {
                submit {
                    repository.create(actor, draftId, title)
                    title = ""
                    draftId = UUID.randomUUID().toString()
                }
            }) { Text("创建待办") }
            if (failed) Text("未能确认保存结果，请核对列表。")
        }
        if (tasks.isNullOrEmpty()) item { Text(if (tasks == null) "读取中…" else "暂无待办") }
        items(tasks.orEmpty(), key = { it.id }) { task ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(task.title, Modifier.weight(1f))
                if (task.completedAt != null) Text("已完成", Modifier.testTag("todo.done." + task.id))
                else TextButton(modifier = Modifier.testTag("todo.complete." + task.id), enabled = !busy, onClick = { submit { repository.complete(actor, task.id) } }) {
                    Text("完成")
                }
            }
        }
    }
}
