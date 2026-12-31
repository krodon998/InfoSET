package me.rerere.rikkahub.ui.pages.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.IconButton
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
import me.rerere.rikkahub.ui.components.message.ChatMessageToolStep
import me.rerere.rikkahub.ui.components.ui.ChainOfThought

@Composable
internal fun PendingDecisions(reply: PendingReply, vm: ChatVM, locate: (RequestFocus) -> Unit) {
    if (!reply.current || reply.calls.isEmpty()) return
    var open by remember(reply.id) { mutableStateOf(false) }
    BackHandler(enabled = open) { open = false }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val heading = "等你确认 · ${reply.calls.size} 项"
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
                    color = colors.primary,
                )
                Text(
                    reply.calls.first().name,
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
            if (open) {
                androidx.compose.ui.window.Dialog(
                    onDismissRequest = { open = false },
                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(.93f).fillMaxHeight(.78f),
                        shape = RoundedCornerShape(28.dp),
                        color = colors.surfaceContainerHigh.copy(alpha = .96f),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp, androidx.compose.ui.graphics.Brush.linearGradient(
                                listOf(androidx.compose.ui.graphics.Color.White.copy(alpha = .55f),
                                    colors.outlineVariant.copy(alpha = .42f), colors.primary.copy(alpha = .18f))
                            )
                        ),
                    ) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(heading, Modifier.weight(1f), style = type.titleMedium)
                                IconButton({ open = false }) { Icon(HugeIcons.ArrowDown01, "收起") }
                            }
                            HorizontalDivider(color = colors.outlineVariant)
                            key(reply.id) { ActiveRequests(reply, vm, onLocate) }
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
            "${it.tool} · ${it.action}\n${it.label}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.ActiveRequests(reply: PendingReply, vm: ChatVM, locate: (RequestFocus) -> Unit) {
    val eligible = reply.calls.mapNotNull { it.grantable }
    var selected by remember(eligible) { mutableStateOf(emptySet<String>()) }
    val chosen = eligible.filter { it.toolCallId in selected }
    val single = reply.calls.singleOrNull()
    if (eligible.size > 1) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = {
                selected = if (chosen.size == eligible.size) emptySet()
                else eligible.map { it.toolCallId }.toSet()
            }) { Text(if (chosen.size == eligible.size) "取消全选" else "全选可授权项") }
            if (chosen.isNotEmpty()) Text("已选 ${chosen.size} 项", style = MaterialTheme.typography.labelLarge)
        }
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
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
                if (single == null && (call.grantable == null || chosen.isEmpty())) {
                    RequestActions(call, vm, reply)
                }
            }
        }
    }
    if (single != null || chosen.isNotEmpty()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (single != null) RequestActions(single, vm, reply)
        else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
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
private fun RequestActions(call: PendingCall, vm: ChatVM, reply: PendingReply) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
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

@Composable
private fun GrantActions(approve: (String) -> Unit) {
    FilledTonalButton(onClick = { approve("") }) { Text("仅本次") }
    TextButton(onClick = { approve("session") }) { Text("本会话") }
    TextButton(onClick = { approve("always") }) { Text("始终允许") }
}
