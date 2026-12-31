package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.ui.components.ui.NumberValue
import me.rerere.rikkahub.ui.components.ui.SettingInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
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
    var continuous by remember(window) { mutableStateOf(false) }
    var span by remember(window) { mutableStateOf("120") }
    var preview by remember(window) { mutableStateOf<me.rerere.rikkahub.service.WarmPreview?>(null) }
    androidx.compose.runtime.LaunchedEffect(window) { service.inspectCachePlan(window) }
    var limit by remember(window) { mutableStateOf("") }
    var working by remember(window) { mutableStateOf(false) }
    var confirm by remember(window) { mutableStateOf(false) }
    var localError by remember(window) { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val duration = minutes.toIntOrNull()?.takeIf { it in 1..55 }
    val micros = cacheLimitMicros(limit)
    val spanMinutes = span.toIntOrNull()?.takeIf { it in (duration ?: 1)..1440 }
    val valid = duration != null && micros != null && (!continuous || spanMinutes != null)
    if (confirm && !active && duration != null && micros != null) {
        SoftwareAlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(if (continuous) "授权持续保活" else "授权一次保活") },
            text = { Text(if (continuous)
                "主时间线 " + window.toString().take(8) + "\n" + preview?.label.orEmpty() +
                    "\n最长 $spanMinutes 分钟，预计每次聊天后 $duration 分钟内继续。滚动 24 小时最多 USD " +
                    usd(micros) + "。仅在确实省费时预热，离开前台停止。"
                else "预计 ${duration} 分钟后继续。仅为主时间线预热一次，可能产生费用，单次及 24 小时上限均为 USD ${usd(micros)}。") },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    if (working || !confirm) return@TextButton
                    confirm = false
                    working = true
                    localError = null
                    scope.launch {
                        try {
                            if (!service.startCacheKeepWarm(window, duration, micros, spanMinutes.takeIf { continuous }, preview?.binding) &&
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
        if (!active) androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("单次", "持续").forEachIndexed { index, label ->
                androidx.compose.material3.FilterChip(selected = continuous == (index == 1), enabled = !working,
                    onClick = { continuous = index == 1; localError = null }, label = { Text(label) })
            }
        }
        CardGroup {
            switchItem(
                modifier = Modifier.testTag("chat.cache.switch"),
                controlTestTag = "chat.cache.switch.control",
                checked = active,
                enabled = !working && (active || (primary == true && valid)),
                onCheckedChange = { enable ->
                    focus.clearFocus()
                    if (!enable) service.stopCacheKeepWarm(window)
                    else if (valid && !working) {
                        if (!continuous) confirm = true
                        else scope.launch {
                            working = true
                            try {
                                preview = service.warmPreview(window)
                                if (preview == null) localError = "暂无可核实的官方主时间线命中，未授权。"
                                else confirm = true
                            } finally { working = false }
                        }
                    }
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
                        continuous -> "仅在预计继续使用且节省高于费用时续期，离开前台停止。"
                        else -> "仅限主时间线，填写费用上限后可授权一次。"
                    })
                },
            )
            if (active) {
                formItem {
                    status?.expectedAt?.let {
                        Text("结束　" + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)))
                    }
                    status?.nextCheck?.let { Text("下次检查　" + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))) }
                    status?.budgetMicros?.let { Text("费用上限　USD ${usd(it)}") }
                }
            } else {
                if (continuous) {
                    item(headlineContent = { Text("持续时长（分钟）") },
                        trailingContent = { NumberValue("持续时长", span,
                            { if (it.length <= 4 && it.all(Char::isDigit)) span = it },
                            if (spanMinutes == null) "至少覆盖预计时间，最长 1440 分钟" else null,
                            Modifier.testTag("chat.cache.span"), enabled = !working) })
                    formItem {
                        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically) {
                            listOf(2, 12, 24).forEach { hours ->
                                androidx.compose.material3.FilterChip(
                                    selected = spanMinutes == hours * 60, enabled = !working,
                                    onClick = { span = (hours * 60).toString() },
                                    label = { Text("$hours 小时", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 2) },
                                    modifier = Modifier.weight(1f, fill = false).widthIn(max = (82f * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)).dp)
                                        .testTag("chat.cache.span.$hours"),
                                )
                            }
                        }
                    }
                }
                item(headlineContent = { Text(if (continuous) "预计聊天间隔（分钟）" else "预计继续时间（分钟后）") },
                    trailingContent = {
                        NumberValue("预计继续时间", minutes,
                            { if (it.length <= 2 && it.all(Char::isDigit)) minutes = it },
                            if (duration == null) "1–55 分钟" else null,
                            Modifier.testTag("chat.cache.minutes"), enabled = !working)
                    })
                item(headlineContent = { Text("费用上限（USD）") },
                    supportingContent = { Text(if (continuous) "滚动 24 小时上限" else "单次及 24 小时共用") },
                    trailingContent = {
                        NumberValue("费用上限", limit, { limit = it },
                            if (limit.isNotEmpty() && micros == null) "0.000001–1" else null,
                            Modifier.testTag("chat.cache.limit"), decimal = true, enabled = !working)
                    })
            }
        }
        status?.estimateMicros?.let { Text("24 小时回执用量折算　USD " + usd(it), style = MaterialTheme.typography.bodySmall) }
        status?.pendingMicros?.takeIf { it > 0 }?.let { Text("待核实预留　USD " + usd(it)) }
    }
}

@Composable
internal fun CachePolicyInfo() {
        SettingInfo("保活说明") {
            val style = MaterialTheme.typography.bodySmall
            val ink = MaterialTheme.colorScheme.onSurfaceVariant
            Text("仅限主时间线。预计继续时间 1–55 分钟，费用上限为 0.000001–1 美元。")
            Text("默认关闭。仅当官方 GPT-5.6 Sol 直连 API 的静态 30 分钟缓存已完整命中，且预计节省高于成本，才会非生成式预热。单次模式 24 小时内不重复。持续模式每次真实聊天命中后重算，预计使用落在已有覆盖内时不发送。", style = style, color = ink)
            Text("关闭聊天窗口、离开前台或授权变化时停止。每次至少相隔 25 分钟，滚动 24 小时至多 48 次。OAuth、中转、未核实的 Flex 组合，以及含工具或动态项目的前缀不参与。", style = style, color = ink)
            Text("校价有效至 $CACHE_PRICING_EXPIRY_LABEL UTC。价格未知或过期时不发送请求。实际命中率和费用见仪表盘。", style = style, color = ink)
        }
    }
