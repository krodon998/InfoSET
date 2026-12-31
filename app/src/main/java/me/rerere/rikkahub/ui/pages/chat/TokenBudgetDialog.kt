package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.model.budgetText
import me.rerere.rikkahub.data.model.parseContextBudget
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog

@Composable
internal fun TokenBudgetDialog(
    saved: Int?,
    close: () -> Unit,
    inherited: Int? = null,
    unlimited: Boolean = false,
    apply: (Int?, Boolean) -> Unit,
) {
    var value by remember(saved) { mutableStateOf(saved?.budgetText().orEmpty()) }
    val parsed = parseContextBudget(value)
    val window = inherited != null
    SoftwareAlertDialog(
        onDismissRequest = close,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (window) "窗口上下文" else "助手默认上下文")
                if (window) {
                    Text(
                        if (unlimited) "当前 · 无限制" else "忆脉流动 · ${(saved ?: inherited!!).budgetText()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (window) {
                    TextButton(
                        onClick = { apply(saved, true) },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) { Text("无限制 · 停止自动压缩") }
                    Text("保留已有摘要。新请求仍给模型输出留位，受服务端上限约束。", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text("忆脉流动")
                }
                Text(
                    "自动压缩优先使用手动长度。若模型扣除回复预留后空间更小，按可用上限压缩。",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(
                    onClick = { apply(null, false) },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text(inherited?.let { "跟随助手 · ${it.budgetText()}" } ?: "自动") }
                Row {
                    listOf("32K", "48K", "64K", "1M").forEach { size ->
                        TextButton(
                            onClick = { value = size },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(0.dp)
                        ) { Text(size) }
                    }
                }
                OutlinedTextField(
                    value,
                    { value = it.take(24) },
                    singleLine = true,
                    label = { Text("自定义长度") },
                    isError = value.isNotBlank() && parsed == null,
                    supportingText = { Text(parsed?.let { "$it tokens" } ?: "80 表示 80K，可填 1M 或 1000000") },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsed != null,
                onClick = { apply(parsed, false) }
            ) { Text(if (window) "使用流动" else "保存") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}
