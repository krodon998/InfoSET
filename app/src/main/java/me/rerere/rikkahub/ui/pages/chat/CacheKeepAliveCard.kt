package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.ui.components.ui.NumberValue
import me.rerere.rikkahub.ui.components.ui.SettingInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.service.CACHE_PRICING_EXPIRY_LABEL
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject

private fun usd(micros: Long) = BigDecimal.valueOf(micros, 6).stripTrailingZeros().toPlainString()

/** The switch reflects the server-facing job. A draft or a restored screen is never consent. */
@Composable
internal fun CacheKeepAliveCard(window: Uuid) {
    val service = koinInject<ChatService>()
    val displays by service.getCacheKeepWarmDisplay().collectAsStateWithLifecycle()
    val status = displays[window]
    val active = status?.active == true
    val primary by androidx.compose.runtime.produceState<Boolean?>(null, window) {
        value = service.isWarmableTimeline(window)
    }
    var minutes by remember(window) { mutableStateOf("45") }
    var limit by remember(window) { mutableStateOf("") }
    var working by remember(window) { mutableStateOf(false) }
    var confirm by remember(window) { mutableStateOf(false) }
    var localError by remember(window) { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val duration = minutes.toIntOrNull()?.takeIf { it in 1..55 }
    val micros = cacheLimitMicros(limit)
    val valid = duration != null && micros != null
    if (confirm && !active && duration != null && micros != null) {
        SoftwareAlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("授权一次保活") },
            text = { Text("预计 ${duration} 分钟后继续。仅为主时间线预热一次，可能产生费用，单次及 24 小时上限均为 USD ${usd(micros)}。") },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    if (working || !confirm) return@TextButton
                    confirm = false
                    working = true
                    localError = null
                    scope.launch {
                        try {
                            if (!service.startCacheKeepWarm(window, duration, micros) &&
                                service.getCacheKeepWarmDisplay().value[window] == status
                            ) localError = "主时间线尚未就绪或已离开前台，未发送。"
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            localError = "授权未保存或条件已变化，未启用。"
                        } finally {
                            working = false
                        }
                    }
                }) { Text("确认开启") }
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        CardGroup {
            switchItem(
                modifier = Modifier.testTag("chat.cache.switch"),
                controlTestTag = "chat.cache.switch.control",
                checked = active,
                enabled = !working && (active || (primary == true && valid)),
                onCheckedChange = { enable ->
                    focus.clearFocus()
                    if (!enable) service.stopCacheKeepWarm(window)
                    else if (valid && !working) confirm = true
                },
                headlineContent = { Text("缓存保活") },
                supportingContent = {
                    Text(when {
                        working -> "正在核对主时间线…"
                        !active && primary == false -> "只允许主时间线保活，请返回主时间线。"
                        !active && primary == null -> "正在核对主时间线…"
                        active -> status?.label.orEmpty()
                        localError != null -> localError.orEmpty()
                        status != null -> status.label
                        else -> "仅限主时间线，填写费用上限后可授权一次。"
                    })
                },
            )
            if (active) {
                formItem {
                    status?.expectedAt?.let {
                        Text("预计继续时间　" + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)))
                    }
                    status?.budgetMicros?.let { Text("费用上限　USD ${usd(it)}") }
                }
            } else {
                item(headlineContent = { Text("预计继续时间（分钟后）") },
                    trailingContent = {
                        NumberValue("预计继续时间", minutes,
                            { if (it.length <= 2 && it.all(Char::isDigit)) minutes = it },
                            if (duration == null) "1–55 分钟" else null,
                            Modifier.testTag("chat.cache.minutes"), enabled = !working)
                    })
                item(headlineContent = { Text("费用上限（USD）") },
                    supportingContent = { Text("单次及 24 小时共用") },
                    trailingContent = {
                        NumberValue("费用上限", limit, { limit = it },
                            if (limit.isNotEmpty() && micros == null) "0.000001–1" else null,
                            Modifier.testTag("chat.cache.limit"), decimal = true, enabled = !working)
                    })
            }
        }
    }
}

@Composable
internal fun CachePolicyInfo() {
        SettingInfo("保活说明") {
            val style = MaterialTheme.typography.bodySmall
            val ink = MaterialTheme.colorScheme.onSurfaceVariant
            Text("仅限主时间线。预计继续时间 1–55 分钟，费用上限为 0.000001–1 美元。")
            Text("默认关闭。仅当官方 GPT-5.6 Sol 直连 API 的静态 30 分钟缓存已完整命中，且预计节省高于成本，才会进行一次非生成式预热。24 小时内不重复。", style = style, color = ink)
            Text("关闭聊天窗口、离开前台、发起正常请求或授权变化时停止。OAuth、中转、未核实的 Flex 组合，以及含工具或动态项目的前缀不参与。", style = style, color = ink)
            Text("校价有效至 $CACHE_PRICING_EXPIRY_LABEL UTC。价格未知或过期时不发送请求。实际命中率和费用见仪表盘。", style = style, color = ink)
        }
    }
