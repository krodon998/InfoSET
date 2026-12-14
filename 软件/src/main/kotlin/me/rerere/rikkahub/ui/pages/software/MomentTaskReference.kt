package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.repository.MomentTaskReferences
import me.rerere.rikkahub.data.repository.ObjectAvailability
import org.koin.compose.koinInject

@Composable
internal fun MomentTaskPicker(selected: String?, enabled: Boolean, select: (String?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    TextButton(enabled = enabled, onClick = { if (selected == null) picking = true else select(null) }) {
        Text(if (selected == null) "引用待办" else "移除待办引用")
    }
    if (picking) {
        val repo = koinInject<MomentTaskReferences>()
        val choices by remember(repo) { repo.choices() }.collectAsStateWithLifecycle(initialValue = null)
        SoftwareAlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("选择待办") },
            text = {
                LazyColumn {
                    if (choices.isNullOrEmpty()) item { Text(if (choices == null) "读取中…" else "暂无可引用的待办") }
                    items(choices.orEmpty(), key = { it.id }) { row ->
                        TextButton(onClick = {
                            select(row.id)
                            picking = false
                        }) { Text(row.title) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("取消") } }
        )
    }
}

@Composable
internal fun MomentTaskCard(postId: String, id: String, open: (String) -> Unit) {
    val repo = koinInject<MomentTaskReferences>()
    val row by remember(repo, postId, id) { repo.observe(postId, id) }.collectAsStateWithLifecycle(initialValue = null)
    val current = row ?: return
    TextButton(enabled = current.availability == ObjectAvailability.AVAILABLE, onClick = { open(id) }) {
        Text(listOfNotNull("待办", current.title, current.summary).joinToString(" · "))
    }
}

@Composable
internal fun MomentTaskSource(postId: String, id: String, back: () -> Unit) {
    val repo = koinInject<MomentTaskReferences>()
    val row by remember(repo, postId, id) { repo.observe(postId, id) }.collectAsStateWithLifecycle(initialValue = null)
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
        TextButton(onClick = back) { Text("返回此刻") }
        Text("待办", style = MaterialTheme.typography.labelLarge)
        Text(row?.title ?: "读取中…", style = MaterialTheme.typography.headlineSmall)
        row?.summary?.let { Text(it) }
    }
}
