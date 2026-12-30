package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.datetime.toJavaLocalDateTime
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.UIMessage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Layers01
import me.rerere.hugeicons.stroke.Database02
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.Repeat
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.runtime.RuntimeBillingSource
import me.rerere.rikkahub.data.runtime.RuntimeFactStore
import me.rerere.rikkahub.data.runtime.RuntimeModelAttemptDetail
import me.rerere.rikkahub.data.runtime.RuntimeTaskDetail
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.utils.formatNumber
import me.rerere.rikkahub.utils.toFixed
import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.util.Locale
import org.koin.compose.koinInject

/**
 * 显示消息的技术统计信息（如 token 使用量），点击查看详情
 *
 * 多轮工具调用时 usage 是各步累计值，行内只显示最后一次请求的上下文占用，累计值放在详情里。
 */
@Composable
fun ChatMessageNerdLine(
    message: UIMessage,
    onOpenUsage: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.85f),
) {
    val settings = LocalSettings.current
    if (!settings.displaySetting.showTokenUsage) return
    val runtimeFacts = koinInject<RuntimeFactStore>()
    val runtimeDetail by produceState<RuntimeTaskDetail?>(
        initialValue = null,
        key1 = message.runtimeTaskId,
        key2 = message.usage,
        key3 = message.finishedAt,
    ) {
        value = message.runtimeTaskId?.let { runtimeFacts.taskDetail(it) }
    }
    val usage = runtimeDetail?.totalUsage ?: message.usage ?: return
    val stats = remember(message, runtimeDetail) { message.nerdStats(usage, runtimeDetail) }
    val contextTokens = stats.lastUsage?.let { it.promptTokens + it.completionTokens }
    val cache = stats.lastUsage?.cacheUsage()
    val cached = when {
        cache?.readReported == true -> cache.read.formatNumber()
        cache != null && cache.read > 0 -> "≥${cache.read.formatNumber()}"
        else -> "—"
    }
    val contextLabel = contextTokens?.formatNumber() ?: "—"
    val speed = stats.tps?.toFixed(1) ?: "—"
    // A single line even for narrow screens and enlarged system type. The rare overflow
    // scrolls horizontally instead of reflowing into a second message row or clipping values.
    // The whole row opens the existing scrollable message detail (no tooltip).
    Row(
        modifier = modifier
            .testTag("chat.message.usage/${message.id}")
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClickLabel = "查看用量与调用详情", onClick = onOpenUsage)
            .horizontalScroll(rememberScrollState())
            .heightIn(min = 32.dp)
            .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProvideTextStyle(MaterialTheme.typography.labelSmall.copy(color = color)) {
            CompositionLocalProvider(LocalContentColor provides color) {
                UsageMetric(HugeIcons.Repeat, stats.steps.toString(), "${stats.steps} 步")
                UsageMetric(HugeIcons.Zap, if (stats.tps != null) "$speed/s" else speed,
                    if (stats.tps != null) "生成速度 $speed token 每秒" else "生成速度未知")
                UsageMetric(HugeIcons.Layers01, contextLabel,
                    contextTokens?.let { "末次有回执请求上下文占用 ${it.exact()} token" } ?: "末次上下文占用未知")
                UsageMetric(HugeIcons.Database02, cached, when {
                    cache?.readReported == true -> "末次缓存读取 ${cache.read.exact()} token"
                    cache != null && cache.read > 0 -> "末次已知部分缓存读取 ${cache.read.exact()} token，完整性未知"
                    else -> "末次缓存读取未回传"
                })
            }
        }
    }
}

@Composable
private fun UsageMetric(icon: ImageVector, value: String, spoken: String) {
    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(11.dp))
        Text(value, maxLines = 1, softWrap = false)
    }
}

/** Real provider attempts; initially concise, every persisted receipt and safe comparison
 * remains reachable on demand within the same message-detail scroll container. */
@Composable
internal fun MessageUsageAttempts(attempts: List<RuntimeModelAttemptDetail>) {
    if (attempts.isEmpty()) return
    Text("逐次调用 · ${attempts.size}", style = MaterialTheme.typography.titleMedium)
    attempts.forEachIndexed { index, attempt ->
        var open by rememberSaveable(attempt.id) { mutableStateOf(false) }
        val receipt = attempt.usage?.usage?.cacheUsage()
        val cache = when {
            receipt?.hitRate != null -> "命中 ${receipt.hitRate}"
            receipt != null && receipt.read > 0 -> "已知 ≥${receipt.read.formatNumber()}"
            else -> "缓存未回传"
        }
        val state = when (attempt.status) {
            "SUCCEEDED" -> "完成"
            "FAILED" -> "失败"
            "CANCELLED" -> "取消"
            "RUNNING" -> "进行中"
            else -> attempt.status
        }
        Row(
            Modifier.fillMaxWidth().testTag("chat.usage.attempt/${attempt.id}")
                .clickable(role = Role.Button, onClickLabel = if (open) "收起调用详情" else "展开调用详情") { open = !open }
                .semantics { stateDescription = if (open) "已展开" else "已收起" }
                .heightIn(min = 48.dp).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("第 ${index + 1} 次 · $state", style = MaterialTheme.typography.titleSmall)
                Text(attempt.actualModel ?: attempt.modelName, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(cache, modifier = Modifier.weight(0.45f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
            Icon(if (open) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01, contentDescription = null,
                modifier = Modifier.size(16.dp))
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AttemptDetails(index + 1, attempt)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
}

@Composable
private fun AttemptDetails(index: Int, attempt: RuntimeModelAttemptDetail) {
    MessageDetailRow("调用 #$index", listOfNotNull(attempt.providerName, attempt.status).joinToString(" · "))
    attempt.configuredModel?.let { MessageDetailRow("配置模型", it) }
    MessageDetailRow("请求模型", attempt.modelName)
    MessageDetailRow(
        "实际模型",
        attempt.actualModel?.let { "$it · Provider confirmed" } ?: "Provider 未回传",
    )
    attempt.actualModelEvidenceSource?.let { MessageDetailRow("Evidence", it) }
    attempt.responseId?.let { MessageDetailRow("Response ID", it) }
    MessageDetailRow("Step", attempt.stepKey)
    if (attempt.fallbackFrom != null && attempt.fallbackTo != null) {
        MessageDetailRow("Fallback", "${attempt.fallbackFrom} → ${attempt.fallbackTo}")
    }
    attempt.fallbackReason?.let { MessageDetailRow("Fallback reason", it) }
    attempt.failureReason?.let { MessageDetailRow("失败原因", it) }
    MessageDetailRow("开始", Instant.ofEpochMilli(attempt.startedAt).toString())
    attempt.finishedAt?.let { MessageDetailRow("结束", Instant.ofEpochMilli(it).toString()) }
    val latency = attempt.usage?.durationMs
        ?: attempt.finishedAt?.let { (it - attempt.startedAt).coerceAtLeast(0) }
    latency?.let { MessageDetailRow("Latency", "${it}ms") }
    attempt.reasoningLevel?.let { MessageDetailRow("Reasoning effort", it) }
    attempt.usage?.usage?.let { usage ->
        MessageDetailRow("输入 / 输出", "${usage.promptTokens.exact()} / ${usage.completionTokens.exact()}")
        usage.cacheUsage()?.let { receipt ->
            MessageDetailRow("缓存命中率", receipt.hitRate ?: "未完整报告")
            MessageDetailRow("Cache read", cacheCountLabel(receipt.read, receipt.readReported))
            MessageDetailRow("Cache write", cacheCountLabel(receipt.written, receipt.writeReported))
        } ?: MessageDetailRow("缓存", "无可确认回执")
        MessageDetailRow("实际服务层级", usage.serviceTier ?: "未回传")
        usage.cacheWriteTtlUsage?.let { split ->
            MessageDetailRow("缓存写入时长", "30 分钟 " + split.ttl30mTokens.exact() + " · 12 小时 " + split.ttl12hTokens.exact())
        } ?: if (usage.cacheWriteTokens > 0) MessageDetailRow("缓存写入时长", "未回传拆分") else Unit
        if (usage.reasoningTokens > 0) MessageDetailRow("Reasoning tokens", usage.reasoningTokens.exact())
    }
    if (attempt.usage == null) MessageDetailRow("用量回执", if (attempt.finishedAt == null) "等待" else "未回传；价格未知")
    attempt.usage?.let { fact ->
        fact.prefixRelation?.let { encoded ->
            val fields = encoded.split('/')
            val wire = fields.size in setOf(4, 7) && fields[0] == "WIRE"
            val relation = if (wire) fields[1] else encoded
            if (wire) {
                MessageDetailRow("实际接口", when (fields[2]) {
                    "CHATGPT_RESPONSES" -> "ChatGPT 登录 · 官方 Responses API"
                    "OPENAI_RESPONSES" -> "API Key · 官方 Responses API"
                    "DEEPSEEK_CHAT" -> "DeepSeek 官方 Chat Completions"
                    else -> "兼容或其他接口"
                })
                MessageDetailRow("实际发送缓存设置", when (fields[3]) {
                    "EXPLICIT_12H_SENT" -> "显式 12 小时（已发送；非命中回执）"
                    "EXPLICIT_30M_SENT" -> "显式 30 分钟（已发送；非命中回执）"
                    "EXPLICIT_MIXED_SENT" -> "显式 30 分钟 + 12 小时（已发送）"
                    "EXPLICIT_NO_BREAKPOINT_SENT" -> "显式模式（无写入断点）"
                    "DEEPSEEK_AUTOMATIC" -> "DeepSeek 默认自动缓存"
                    "API_DEFAULT" -> "官方 API 默认；服务端实际时长未回传"
                    "OTHER_OPTIONS_SENT" -> "已发送其他缓存参数；能力/时长未确认"
                    else -> "未发送可核验的显式时长；此线路默认时长未知"
                })
            }
            MessageDetailRow("前缀比较", when (relation) {
                "FIRST_OR_PROCESS_RESTART" -> "首次或进程重启，暂无基线"
                "SAME_TURN" -> "同轮请求"
                "CROSS_TURN" -> "跨轮请求"
                "ROUTE_CHANGED" -> "实际模型、接口或凭据变更；不可比较"
                "ACTUAL_MODEL_UNKNOWN" -> "实际模型未回传，不比较"
                else -> "轮次不可确认"
            })
            fact.prefixSameSegment?.let { MessageDetailRow("Context segment 比较", if (it) "相同" else "不同") }
            fact.prefixCommonChars?.let { common ->
                MessageDetailRow(if (wire) "实际请求相同文本前缀" else "本地相同前缀", "至少 " + common.exact() + " 字符 / 前次 " + (fact.prefixPreviousChars?.exact() ?: "未知"))
            }
            fact.prefixCurrentChars?.let { MessageDetailRow("本地请求文本字符数", it.exact()) }
            fact.prefixChangeKind?.let { MessageDetailRow("首次差异", it.prefixChangeLabel()) }
            fact.prefixSameTools?.let { MessageDetailRow("工具定义比较", if (it) "相同" else "已变") }
            if (wire && fields.size == 7 && (fields[4] != "UNOBSERVED" ||
                    fields[5] != "UNREPORTED" || fields[6] != "UNKNOWN")) {
                val localBoundary = when (fields[4]) {
                    "PREVIOUS_ENDPOINT_PRESENT" -> "上次末尾候选边界仍在"
                    "PREVIOUS_ENDPOINT_ABSENT" -> "上次末尾候选边界已变或移除"
                    "PREVIOUS_ENDPOINT_OLDER" -> "上次末尾候选边界仍在，但超出最近查询范围"
                    "NO_PREVIOUS_ENDPOINT" -> "上次未找到候选边界"
                    else -> "上次候选边界未核验"
                }
                val reasoning = when (fields[5]) {
                    "ALL_TURNS" -> "服务端保留跨轮推理"
                    "CURRENT_TURN" -> "服务端仅当前轮推理"
                    else -> null
                }
                val removed = fields[6].toIntOrNull()?.takeIf { it >= 0 }?.let {
                    "服务端因前缀变化移除推理项 $it"
                }
                MessageDetailRow("边界与推理", listOfNotNull(localBoundary, reasoning, removed).joinToString(" · "))
            }
            MessageDetailRow("比较边界", when {
                wire && fact.prefixLimited == true -> "实际序列化文本，达到采样上限；非供应商缓存 token"
                wire -> "实际序列化文本字符，工具独立核对；非供应商缓存 token"
                fact.prefixLimited == true -> "历史本地投影，仅有限采样"
                else -> "历史本地投影；非实际请求"
            })
        }
    }
    MessageDetailRow("Billing source", attempt.billingSource.displayName())
    MessageDetailRow("计费", attempt.billingSource.costLabel(attempt.estimatedCostMicros))
}

private data class UsageSegment(val label: String, val tokens: Int, val color: Color)

/**
 * 最后一次请求的上下文占用：缓存读取、缓存写入、普通输入、输出依次排开，剩下的是窗口里的空余
 */
@Composable
internal fun ContextUsageBar(
    lastUsage: TokenUsage,
    contextLength: Int?,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val cache = lastUsage.cacheUsage()
    val segments = listOf(
        UsageSegment(stringResource(R.string.chat_message_usage_cached), cache?.read ?: 0, colorScheme.primary),
        UsageSegment("缓存写入", cache?.written ?: 0, colorScheme.secondary),
        UsageSegment(
            if (cache == null) stringResource(R.string.chat_message_usage_input) else if (cache.ordinary == null) "未分类输入" else "普通输入",
            cache?.ordinary ?: (lastUsage.promptTokens - (cache?.read ?: 0) - (cache?.written ?: 0)).coerceAtLeast(0),
            colorScheme.primary.copy(alpha = 0.45f),
        ),
        UsageSegment(stringResource(R.string.chat_message_usage_output), lastUsage.completionTokens, colorScheme.tertiary),
    ).filter { it.tokens > 0 }
    val contextTokens = lastUsage.promptTokens + lastUsage.completionTokens
    // 窗口未知或已经超出时，占用本身铺满整条
    val capacity = maxOf(contextLength ?: 0, contextTokens, 1)
    val hasFreeSpace = capacity > contextTokens
    val trackColor = colorScheme.surfaceContainerHighest

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier,
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.chat_message_usage_context),
                color = LocalContentColor.current.copy(alpha = 0.7f),
                modifier = Modifier.weight(1f),
            )
            if (contextLength != null) {
                val fraction = contextTokens.toFloat() / contextLength
                Text(
                    text = "${contextTokens.formatNumber()} / ${contextLength.formatNumber()} · ${(fraction * 100).toFixed(0)}%",
                    color = if (fraction >= 0.9f) colorScheme.error else Color.Unspecified,
                )
            } else {
                Text(text = contextTokens.exact())
            }
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
        ) {
            val gap = 2.dp.toPx()
            val radius = CornerRadius(size.height / 2)
            // 每段之间留出间隔；还有空余时最后一段和空余之间也要留
            val gaps = if (hasFreeSpace) segments.size else segments.size - 1
            val available = size.width - gap * gaps
            var x = 0f
            segments.forEach { segment ->
                if (x >= size.width) return@forEach
                // 太小的段至少画成一个圆点，不然看不出来
                val width = (segment.tokens.toFloat() / capacity * available).coerceAtLeast(size.height)
                drawRoundRect(
                    color = segment.color,
                    topLeft = Offset(x, 0f),
                    size = Size(width.coerceAtMost(size.width - x), size.height),
                    cornerRadius = radius,
                )
                x += width + gap
            }
            if (hasFreeSpace && x < size.width) {
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(x, 0f),
                    size = Size(size.width - x, size.height),
                    cornerRadius = radius,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            segments.forEach { segment ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(segment.color, CircleShape)
                    )
                    Text(
                        text = "${segment.label} ${segment.tokens.exact()}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

private data class NerdStats(val lastUsage: TokenUsage?, val steps: Int, val tps: Float?)

private fun UIMessage.nerdStats(usage: TokenUsage, runtime: RuntimeTaskDetail?): NerdStats {
    val durationMillis = finishedAt?.let { end ->
        generationTimeMs ?: Duration.between(createdAt.toJavaLocalDateTime(), end.toJavaLocalDateTime()).toMillis()
    }?.takeIf { it > 0 }
    val runtimeDuration = runtime?.attempts?.sumOf { attempt ->
        attempt.usage?.durationMs ?: attempt.finishedAt?.let { (it - attempt.startedAt).coerceAtLeast(0) } ?: 0L
    }?.takeIf { it > 0 }
    val steps = runtime?.attempts?.filter { it.status == "SUCCEEDED" }?.map { it.stepKey }?.distinct()?.size
        ?.takeIf { it > 0 } ?: stepCount ?: 1
    val tps = (runtimeDuration ?: durationMillis)?.let { usage.completionTokens.toFloat() / it * 1000 }
    return NerdStats(confirmedLastUsage(runtime), steps, tps)
}

private fun Int.exact(): String = NumberFormat.getIntegerInstance().format(this)

private fun RuntimeBillingSource.costLabel(estimatedCostMicros: Long?): String = when (this) {
    RuntimeBillingSource.SUBSCRIPTION ->
        estimatedCostMicros?.let { "订阅覆盖 · 标价估算 ${it.asUsd()}" } ?: "订阅覆盖"
    RuntimeBillingSource.API_ESTIMATE ->
        estimatedCostMicros?.let { "API 标价估算 ${it.asUsd()}" } ?: "API 估算未知"
    RuntimeBillingSource.API_CREDIT ->
        estimatedCostMicros?.let { "API 赠金 · 标价估算 ${it.asUsd()}" } ?: "API 赠金"
    RuntimeBillingSource.LOCAL -> "本地运行"
    RuntimeBillingSource.UNKNOWN -> "未知"
}

private fun RuntimeBillingSource.displayName(): String = when (this) {
    RuntimeBillingSource.SUBSCRIPTION -> "subscription"
    RuntimeBillingSource.API_ESTIMATE -> "API estimate"
    RuntimeBillingSource.API_CREDIT -> "API credit"
    RuntimeBillingSource.LOCAL -> "local"
    RuntimeBillingSource.UNKNOWN -> "unknown"
}

private fun Long.asUsd(): String = if (this <= 0L) {
    "\$0"
} else {
    "\$" + String.format(Locale.US, "%.6f", this / 1_000_000.0).trimEnd('0').trimEnd('.')
}

private fun String.prefixChangeLabel(): String = when (this) {
    "TOOLS_CHANGED" -> "工具定义变化（可能影响此前缀）"
    "REQUEST_OPTIONS" -> "模型请求参数或缓存键变化"
    "SYSTEM" -> "系统前缀"
    "DEVELOPER" -> "开发规则"
    "CHECKPOINT" -> "压缩检查点"
    "SYNTHETIC_CONTEXT" -> "注入上下文"
    "USER_HISTORY" -> "用户原话 / 消息边界"
    "ASSISTANT_HISTORY" -> "助手原话 / 消息边界"
    "ATTACHMENT" -> "附件"
    "REASONING" -> "推理记录"
    "TOOL_HISTORY" -> "历史工具"
    "RUNTIME_STATE" -> "运行状态"
    "APPENDED" -> "仅追加"
    "REMOVED_SUFFIX" -> "末尾缩短"
    "IDENTICAL" -> "比较范围一致"
    "LIMIT_REACHED" -> "达到比较上限"
    else -> "其他内容"
}

internal fun cacheCountLabel(count: Int, reported: Boolean?): String = when {
    reported == true -> count.exact()
    count > 0 -> count.exact() + "（已知部分；完整性未知）"
    else -> "未回传"
}
