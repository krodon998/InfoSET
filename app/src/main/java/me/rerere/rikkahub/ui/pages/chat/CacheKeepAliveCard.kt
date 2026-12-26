package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.uuid.Uuid
import kotlinx.coroutines.launch
import me.rerere.rikkahub.service.CACHE_PRICING_EXPIRY_LABEL
import me.rerere.rikkahub.service.ChatService
import org.koin.compose.koinInject
import java.math.BigDecimal

/** User-directed one-shot warm period for this actual window, not a global periodic paid task. */
@Composable
internal fun CacheKeepAliveCard(window: Uuid) {
    val service = koinInject<ChatService>()
    val displays by service.getCacheKeepWarmDisplay().collectAsStateWithLifecycle()
    val status = displays[window]
    var minutes by remember(window) { mutableStateOf("45") }
    var limit by remember(window) { mutableStateOf("") }
    var working by remember(window) { mutableStateOf(false) }
    var localError by remember(window) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val duration = minutes.toIntOrNull()
    val micros = runCatching { BigDecimal(limit).movePointRight(6).longValueExact() }.getOrNull()
    val active = status?.active == true
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("缓存保活", style = MaterialTheme.typography.titleMedium)
            Text("默认关闭，仅用于你明确预计继续的当前窗口。官方 GPT-5.6 Sol 直接 API 的静态 30m 缓存需有真实完整命中，且预计节省大于成本；最多一次非生成式预热，24 小时内不重复。关闭页面、离开前台、正常请求或授权变化即停止。",
                style = MaterialTheme.typography.bodySmall)
            Text("校价有效至 $CACHE_PRICING_EXPIRY_LABEL UTC；价格过期或未知时不发请求。OAuth、中转、Flex 未核实组合、包含工具或动态项目的前缀不启用主动保活。",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(2) },
                    modifier = Modifier.weight(1f), label = { Text("预计几分钟后继续") },
                    enabled = !active && !working, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(limit, { limit = it.take(10) }, modifier = Modifier.weight(1f),
                    label = { Text("一次及日上限 USD") }, enabled = !active && !working, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            if (active) {
                TextButton(onClick = { service.stopCacheKeepWarm(window) }) { Text("停止保活") }
            } else {
                Button(enabled = !working && duration != null && duration in 1..55 && micros != null && micros in 1L..1_000_000L,
                    onClick = {
                        val nextMinutes = duration ?: return@Button
                        val nextCap = micros ?: return@Button
                        working = true
                        localError = null
                        scope.launch {
                            try {
                                if (!service.startCacheKeepWarm(window, nextMinutes, nextCap) &&
                                    service.getCacheKeepWarmDisplay().value[window] == status)
                                    localError = "当前对话未就绪或不在前台，未发送。"
                            } catch (_: Exception) { localError = "授权未保存或条件已变动，未启用。" }
                            finally { working = false }
                        }
                    }) { Text("授权一次保活") }
            }
            Text(localError ?: status?.label ?: "尚未启用，不会额外发请求。",
                style = MaterialTheme.typography.bodySmall)
            status?.expectedAt?.let {
                Text("预计继续：${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(it))}",
                    style = MaterialTheme.typography.bodySmall)
            }
            status?.budgetMicros?.let { Text("授权上限：USD ${BigDecimal.valueOf(it, 6).stripTrailingZeros().toPlainString()}",
                style = MaterialTheme.typography.bodySmall) }
            if (status?.actualCached != null || status?.actualWrites != null) {
                Text("实际回执 · 读取 ${status?.actualCached ?: "未知"} / 写入 ${status?.actualWrites ?: "未知"}",
                    style = MaterialTheme.typography.bodySmall)
                Text(status?.estimateMicros?.let {
                    "费用估算：USD ${BigDecimal.valueOf(it, 6).stripTrailingZeros().toPlainString()}（非账单）"
                } ?: "费用未确认", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
