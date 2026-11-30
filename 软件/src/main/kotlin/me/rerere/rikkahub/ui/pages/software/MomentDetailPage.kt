package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun MomentDetailPage(
    postId: String,
    authorLabel: String,
    onBack: () -> Unit,
    vm: MomentDetailVM = koinViewModel(key = postId) { parametersOf(postId) },
) {
    val state by vm.detail.collectAsStateWithLifecycle()
    val text by vm.text.collectAsStateWithLifecycle()
    val target by vm.target.collectAsStateWithLifecycle()
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    val focus = LocalFocusManager.current
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val open = state as? MomentState.Open
    val comments = open?.comments.orEmpty()
    // In the list the post is item 0, followed by comments, then the editor.
    LaunchedEffect(vm.sentId, comments) {
        val id = vm.sentId ?: return@LaunchedEffect
        val index = comments.indexOfFirst { it.row.id == id }
        if (index >= 0) {
            focus.clearFocus()
            list.scrollToItem(index + 1)
            vm.acknowledged()
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth()
                .statusBarsPadding().navigationBarsPadding().imePadding()
        ) {
            TextButton(onClick = onBack) { Text("返回此间") }
            if (open == null) {
                Text(if (state == MomentState.Loading) "正在读取动态…" else "这条动态已无法查看。",
                    modifier = Modifier.padding(22.dp))
                return@Column
            }
            LazyColumn(
                modifier = Modifier.testTag("software.discussion"),
                state = list,
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "post") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("此刻", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium,
                            fontFamily = FontFamily.Serif)
                        Text(open.post.authorLabel, style = MaterialTheme.typography.titleSmall)
                        open.post.publishedAt?.let { Text(date.format(Date(it)), style = MaterialTheme.typography.labelMedium) }
                        Text(open.post.body?.takeIf { it.isNotBlank() } ?: "附件动态",
                            style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Serif)
                        HorizontalDivider()
                        Text("评论", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        if (comments.isEmpty()) Text("还没有评论。")
                    }
                }
                items(comments, key = { "comment:" + it.row.id }) { line ->
                    val row = line.row
                    Column(Modifier.fillMaxWidth().padding(start = if (line.parent == null) 0.dp else 16.dp)) {
                        val attribution = line.parent?.let { row.actorLabel + " 回复 " + it.actorLabel } ?: row.actorLabel
                        Text(attribution, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(if (row.deletedAt == null) row.value.orEmpty() else "这条评论已删除")
                        if (row.deletedAt == null) {
                            TextButton(enabled = !vm.busy, onClick = {
                                vm.choose(row.id)
                                scope.launch { list.scrollToItem(comments.size + 1) }
                            }) { Text("回复") }
                        }
                    }
                }
                item(key = "editor") {
                    val parent = comments.firstOrNull { it.row.id == target }?.row
                    val available = target == null || (parent != null && parent.deletedAt == null)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (target != null) {
                            Text(if (available) "回复 " + parent?.actorLabel.orEmpty() else "原评论已无法回复")
                            TextButton(onClick = { vm.choose(null) }, enabled = !vm.busy) { Text("取消回复") }
                        }
                        OutlinedTextField(
                            value = text,
                            onValueChange = vm::edit,
                            readOnly = vm.busy,
                            modifier = Modifier.fillMaxWidth().testTag("software.comment.editor"),
                            label = { Text(if (target == null) "写评论" else "写回复") },
                            maxLines = 5,
                        )
                        if (vm.error) Text("发送失败，文字已保留。", color = MaterialTheme.colorScheme.error)
                        Button(onClick = { vm.send(authorLabel) }, enabled = available && !vm.busy && text.isNotBlank()) {
                            Text(if (vm.busy) "发送中…" else "发送")
                        }
                    }
                }
            }
        }
    }
}
