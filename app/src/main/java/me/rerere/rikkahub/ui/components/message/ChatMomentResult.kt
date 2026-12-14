package me.rerere.rikkahub.ui.components.message

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.ui.components.ui.ChainOfThoughtScope
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject

val LocalOpenChatMoment = staticCompositionLocalOf<((postId: String, messageId: String) -> Unit)?> { null }

@Composable
internal fun ChainOfThoughtScope.ChatMomentResult(postId: String?, open: (String) -> Unit) {
    if (postId == null) {
        ChainOfThoughtStep(label = { Text("动态暂不可用") })
        return
    }
    val posts = koinInject<DynamicPostRepository>()
    val state by remember(posts, postId) { posts.observeChatMoment(postId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val available = state?.state == "AVAILABLE"
    var preview by remember(postId) { mutableStateOf(false) }
    val title = when (state?.state) {
        "AVAILABLE" -> "此刻动态"
        "DELETED" -> "动态已删除"
        else -> "动态暂不可用"
    }
    ChainOfThoughtStep(label = { Text(title) }, onClick = if (available) ({ preview = true }) else null)
    if (preview) {
        SoftwareAlertDialog(
            onDismissRequest = { preview = false },
            title = { Text(title) },
            text = { if (available) Text(state?.body ?: "附件动态") },
            confirmButton = {
                if (available) {
                    TextButton(onClick = {
                        preview = false
                        open(postId)
                    }) { Text("前往此刻") }
                }
            },
            dismissButton = { TextButton(onClick = { preview = false }) { Text("关闭") } },
        )
    }
}
