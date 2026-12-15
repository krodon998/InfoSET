package me.rerere.rikkahub.ui.pages.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.ui.components.message.ChatMessageToolStep
import me.rerere.rikkahub.ui.components.ui.ChainOfThought

@Composable
internal fun PendingDecisions(chat: Conversation, vm: ChatVM, locate: (RequestFocus) -> Unit) {
    val replies = remember(chat.id, chat.messageNodes) { pendingReplies(chat) }
    if (replies.isEmpty()) return
    var open by remember(chat.id) { mutableStateOf(false) }
    BackHandler(enabled = open) { open = false }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val count = replies.filter { it.current }.sumOf { it.calls.size }
    val heading =
        when {
            count > 0 -> "等你确认 · ${count} 项"
            replies.first().latest -> "已失效的请求"
            else -> "较早的请求"
        }
    val onLocate: (RequestFocus) -> Unit = {
        open = false
        locate(it)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = colors.surfaceContainerHigh.copy(alpha = .97f),
        contentColor = colors.onSurface,
    ) {
        Column {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .testTag("chat.pendingRequests")
                        .semantics { stateDescription = if (open) "已展开" else "已收起" }
                        .clickable { open = !open }
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    heading,
                    style = type.labelLarge,
                    color = if (count > 0) colors.primary else colors.onSurfaceVariant,
                )
                Text(
                    replies.first().calls.first().name,
                    Modifier.weight(1f),
                    style = type.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    if (open) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
                    null,
                    Modifier.size(18.dp),
                )
            }
            if (open)
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = 264.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp)
                        .padding(bottom = 6.dp)
                ) {
                    replies.forEach { reply ->
                        key(reply.id) {
                            HorizontalDivider(color = colors.outlineVariant)
                            if (reply.current) {
                                ActiveRequests(reply, vm, onLocate)
                            } else {
                                Text(
                                    if (reply.latest) "已失效的请求" else "较早的请求",
                                    modifier = Modifier.padding(top = 10.dp),
                                    style = type.labelMedium,
                                    color = colors.onSurfaceVariant,
                                )
                                reply.calls.forEach { RequestLabel(it, onLocate) }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "保留原回复和已完成的结果。",
                                        Modifier.weight(1f),
                                        style = type.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                    TextButton(
                                        onClick = { vm.dismissPastApproval(reply.id) },
                                        modifier = Modifier.testTag("chat.endPastRequests"),
                                    ) {
                                        Text("结束这 ${reply.calls.size} 项")
                                    }
                                }
                            }
                        }
                    }
                }
        }
    }
}

@Composable
private fun RequestLabel(call: PendingCall, locate: (RequestFocus) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(call.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton(
            onClick = { locate(RequestFocus(call.target, call.name)) },
            modifier = Modifier.testTag("chat.locateRequest"),
        ) {
            Text("回到消息")
        }
    }
    call.scope?.let {
        Text(
            "${it.tool} · ${it.action}\n${it.scope}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ActiveRequests(reply: PendingReply, vm: ChatVM, locate: (RequestFocus) -> Unit) {
    val eligible = reply.calls.mapNotNull { it.grantable }
    var selected by remember(eligible) { mutableStateOf(emptySet<String>()) }
    val chosen = eligible.filter { it.toolCallId in selected }
    if (eligible.size > 1) {
        TextButton(
            onClick = {
                selected =
                    if (chosen.size == eligible.size) emptySet()
                    else eligible.map { it.toolCallId }.toSet()
            }
        ) {
            Text(if (chosen.size == eligible.size) "取消全选" else "全选可授权项")
        }
    }
    reply.calls.forEachIndexed { index, call ->
        key(call.target) {
            if (index > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (call.grantable != null && eligible.size > 1) {
                    Checkbox(
                        call.id in selected,
                        { checked ->
                            selected = if (checked) selected + call.id else selected - call.id
                        },
                    )
                }
                Column(Modifier.weight(1f)) { RequestLabel(call, locate) }
            }
            if (call.question != null) {
                ChainOfThought(steps = listOf(call.question)) { tool ->
                    ChatMessageToolStep(
                        tool,
                        reply.id.toString(),
                        onToolAnswer = { id, answer -> vm.handleToolAnswer(id, answer, reply.id) },
                    )
                }
            }
            if (call.grantable == null || chosen.isEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = { vm.handleToolApproval(call.id, false, "", reply.id) },
                        modifier = Modifier.testTag("chat.denyRequest"),
                    ) {
                        Text("拒绝", color = MaterialTheme.colorScheme.error)
                    }
                    when {
                        call.grantable != null ->
                            GrantActions {
                                vm.approveSelection(listOf(call.grantable), it, reply.id)
                            }
                        call.question == null ->
                            FilledTonalButton(
                                onClick = { vm.handleToolApproval(call.id, true, "", reply.id) },
                                modifier = Modifier.testTag("chat.allowOnce"),
                            ) {
                                Text("仅允许本次")
                            }
                    }
                }
            }
        }
    }
    if (chosen.isNotEmpty()) {
        Text("已选 ${chosen.size} 项", style = MaterialTheme.typography.labelLarge)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            GrantActions { vm.approveSelection(chosen, it, reply.id) }
        }
    }
    if (eligible.isNotEmpty())
        Text(
            "授权仅限当前助手、项目与标明的范围，可在记忆设置中撤销。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
}

@Composable
private fun GrantActions(approve: (String) -> Unit) {
    TextButton(onClick = { approve("") }) { Text("仅本次") }
    TextButton(onClick = { approve("session") }) { Text("本会话") }
    TextButton(onClick = { approve("always") }) { Text("始终允许") }
}
