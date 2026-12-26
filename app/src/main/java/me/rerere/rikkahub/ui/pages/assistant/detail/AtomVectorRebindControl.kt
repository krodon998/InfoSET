package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.ai.tools.ChatToolFactory
import me.rerere.rikkahub.data.ai.tools.VectorRebindPlan
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.runtime.MemoryBudgetStop
import me.rerere.rikkahub.data.runtime.RuntimeExecutionWaitingException
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject

/** Explicit user event only; simply opening a detail never creates paid embedding work. */
@Composable
internal fun AtomVectorRebindControl(library: String, atom: MemoryAtom) {
    if (atom.state == MemoryAtomState.TOMBSTONED) return
    val tools = koinInject<ChatToolFactory>()
    val scope = rememberCoroutineScope()
    var busy by remember(library, atom.id) { mutableStateOf(false) }
    var message by remember(library, atom.id) { mutableStateOf("") }
    var plan by remember(library, atom.id, atom.updatedAt) { mutableStateOf<VectorRebindPlan?>(null) }
    fun failure(e: Exception, duringRequest: Boolean): String = when (e) {
        is MemoryBudgetStop -> e.message ?: "记忆费用预算阻止了请求"
        is RuntimeExecutionWaitingException -> "当前向量模型或权限不可用；仍可使用字词召回"
        else -> if (!duringRequest) e.message?.take(160) ?: "无法核验向量配置"
            else "本次向量没有写入；原记忆与字词召回保留。若请求已发送，费用以实际回执为准。"
    }
    Column(Modifier.fillMaxWidth()) {
        TextButton(enabled = !busy, onClick = {
            busy = true
            message = ""
            scope.launch {
                try {
                    plan = tools.prepareAtomVectorRebind(library, atom.id, atom.updatedAt)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    message = failure(e, false)
                } finally { busy = false }
            }
        }, modifier = Modifier.testTag("memory.atom.vector.rebind")) {
            Text(if (busy) "正在核验…" else "重新绑定向量")
        }
        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    plan?.let { approved ->
        val amount = String.format(java.util.Locale.ROOT, "%.6f", approved.reservedMicros / 1_000_000.0)
        SoftwareAlertDialog(
            onDismissRequest = { plan = null },
            title = { Text("重新绑定此原子的向量") },
            text = { Text("使用 ${approved.model} 发送当前原子正文一次，按已配置的人民币单价预计预留 ¥$amount。实际费用须核对回执；不会重建其他原子，不会自动切换模型或重试。") },
            confirmButton = { TextButton(onClick = {
                plan = null
                busy = true
                scope.launch {
                    try {
                        tools.rebindAtomVector(approved)
                        message = "已按当前证据重新绑定此原子向量。"
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        message = failure(e, true)
                    } finally { busy = false }
                }
            }, enabled = !busy) { Text("确认请求") } },
            dismissButton = { TextButton(onClick = { plan = null }) { Text("取消") } },
        )
    }
}
