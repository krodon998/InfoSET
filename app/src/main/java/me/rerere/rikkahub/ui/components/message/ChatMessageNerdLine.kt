package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.datetime.toJavaLocalDateTime
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.UIMessage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Layers01
import me.rerere.hugeicons.stroke.Repeat
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.findModelById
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatMessageNerdLine(
    message: UIMessage,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f),
) {
    val settings = LocalSettings.current
    val runtimeFacts = koinInject<RuntimeFactStore>()
    var refreshReceipt by remember(message.runtimeTaskId) { mutableIntStateOf(0) }
    val runtimeDetail by produceState<RuntimeTaskDetail?>(
        initialValue = null,
        key1 = message.runtimeTaskId,
        key2 = message.usage,
        key3 = message.finishedAt to refreshReceipt,
    ) {
        value = message.runtimeTaskId?.let { runtimeFacts.taskDetail(it) }
    }
    val usage = runtimeDetail?.totalUsage ?: message.usage
    if (!settings.displaySetting.showTokenUsage || usage == null) return

    val model = remember(settings.providers, message.modelId) {
        settings.findModelById(message.modelId) ?: message.snapshotModel()
    }
    val stats = remember(message, model, runtimeDetail) {
        message.nerdStats(usage, model?.displayName ?: model?.modelId, runtimeDetail)
    }
    // 消息里的模型快照不带上下文窗口，只能从设置里按 ID 找；模型被删了就不显示窗口大小
    val contextLength = remember(settings.providers, message.modelId) {
        settings.findModelById(message.modelId)?.contextLength?.takeIf { it > 0 }
    }
    val tooltipState = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()

    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = {
            RichTooltip(
                title = { Text(stringResource(R.string.chat_message_usage_title)) },
            ) {
                UsageDetails(stats, contextLength)
            }
        },
        state = tooltipState,
        enableUserInput = false,
        modifier = modifier,
    ) {
        ProvideTextStyle(MaterialTheme.typography.labelSmall.copy(color = color)) {
            CompositionLocalProvider(LocalContentColor provides color) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { refreshReceipt++; scope.launch { tooltipState.show() } }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    if (stats.steps > 1) {
                        StatsItem(
                            icon = { StatsIcon(HugeIcons.Repeat, stringResource(R.string.chat_message_usage_step_count)) },
                            content = { Text(text = stringResource(R.string.chat_message_usage_steps, stats.steps)) }
                        )
                    }
                    if (stats.tps != null) {
                        StatsItem(
                            icon = { StatsIcon(HugeIcons.Zap, stringResource(R.string.chat_message_usage_speed)) },
                            content = { Text(text = "${stats.tps.toFixed(1)} tok/s") }
                        )
                    }
                    StatsItem(
                        icon = { StatsIcon(HugeIcons.Layers01, stringResource(R.string.chat_message_usage_context)) },
                        content = {
                            Text(text = if (stats.lastUsageConfirmed) stringResource(R.string.chat_message_usage_context_short, stats.contextTokens.formatNumber()) else "末次占用未知")
                            val cached = stats.lastUsage.cacheUsage()?.read ?: 0
                            if (cached > 0 && stats.lastUsageConfirmed) {
                                Text(text = stringResource(R.string.chat_message_usage_cached_short, cached.formatNumber()))
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun UsageDetails(stats: NerdStats, contextLength: Int?) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        val total = stats.total
        if (stats.lastUsageConfirmed) ContextUsageBar(
            lastUsage = stats.lastUsage,
            contextLength = contextLength,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        UsageDetailRow("消息 ID", stats.messageId)
        stats.runtimeTaskId?.let { UsageDetailRow("Task ID", it) }
        UsageDetailRow("消息创建", stats.createdAt)
        stats.finishedAt?.let { UsageDetailRow("生成完成", it) }
        stats.providerName?.let { UsageDetailRow("Provider", it) }
        stats.modelName?.let { UsageDetailRow("模型", it) }
        stats.reasoningLevel?.let { UsageDetailRow("Reasoning effort", it) }
        stats.contextSegmentId?.let { UsageDetailRow("Context segment", it) }
        stats.contextBlocks.forEach { block ->
            UsageDetailRow("Context · ${block.kind.contextBlockLabel()}", block.estimatedTokens.exact())
        }
        val scopeLabel = if (stats.lastUsageConfirmed) "末次有回执请求" else "旧记录累计（末次未知）"
        UsageDetailRow(scopeLabel + "输入", stats.lastUsage.promptTokens.exact())
        stats.lastUsage.cacheUsage()?.let { cache ->
            UsageDetailRow(scopeLabel + "缓存命中率", cache.hitRate ?: "未完整报告")
            UsageDetailRow(scopeLabel + "缓存读取", cacheCountLabel(cache.read, cache.readReported))
            UsageDetailRow(scopeLabel + "缓存写入", cacheCountLabel(cache.written, cache.writeReported))
            cache.ordinary?.let { UsageDetailRow(scopeLabel + "普通输入", it.exact()) }
        }
        if (stats.lastUsage.cacheUsage() == null) UsageDetailRow(scopeLabel + "缓存", "无可确认回执")
        UsageDetailRow(scopeLabel + "实际服务层级", stats.lastUsage.serviceTier ?: "未回传")
        stats.lastUsage.cacheWriteTtlUsage?.let { split ->
            UsageDetailRow(scopeLabel + "缓存写入时长", "30 分钟 " + split.ttl30mTokens.exact() + " · 12 小时 " + split.ttl12hTokens.exact())
        } ?: if (stats.lastUsage.cacheWriteTokens > 0) UsageDetailRow("缓存写入时长", "供应商未回传拆分；费用可能为上界估算") else Unit
        val visibleOutput = (stats.lastUsage.completionTokens - stats.lastUsage.reasoningTokens).coerceAtLeast(0)
        UsageDetailRow(scopeLabel + "输出", visibleOutput.exact())
        if (stats.lastUsage.reasoningTokens > 0) {
            UsageDetailRow(scopeLabel + "推理", stats.lastUsage.reasoningTokens.exact())
        }
        if (stats.steps > 1) {
            UsageDetailRow(stringResource(R.string.chat_message_usage_step_count), stats.steps.toString())
            UsageDetailRow(stringResource(R.string.chat_message_usage_total_input), total.promptTokens.exact())
            total.cacheUsage()?.let { cache ->
                UsageDetailRow("累计缓存命中率", cache.hitRate ?: "部分请求未报告")
                UsageDetailRow(stringResource(R.string.chat_message_usage_total_cached), cacheCountLabel(cache.read, cache.readReported))
                UsageDetailRow("累计缓存写入", cacheCountLabel(cache.written, cache.writeReported))
                cache.ordinary?.let { UsageDetailRow("累计普通输入", it.exact()) }
            }
            UsageDetailRow(stringResource(R.string.chat_message_usage_total_output), total.completionTokens.exact())
            if (total.reasoningTokens > 0) UsageDetailRow("累计推理", total.reasoningTokens.exact())
        }
        if (stats.tps != null) UsageDetailRow(stringResource(R.string.chat_message_usage_speed), "${stats.tps.toFixed(1)} tok/s")
        if (stats.durationMillis != null) UsageDetailRow(stringResource(R.string.chat_message_usage_duration), "${(stats.durationMillis / 1000f).toFixed(1)}s")
        stats.estimatedCostMicros?.let { UsageDetailRow("估算费用", it.asUsd()) }
        if (stats.hasUnknownCost) UsageDetailRow("费用完整性", "含未知费用字段")
        stats.attempts.forEachIndexed { index, attempt ->
            AttemptDetails(index + 1, attempt)
        }
    }
}

@Composable
private fun AttemptDetails(index: Int, attempt: RuntimeModelAttemptDetail) {
    UsageDetailRow(
        "调用 #$index",
        listOfNotNull(attempt.providerName, attempt.status).joinToString(" · "),
    )
    attempt.configuredModel?.let { UsageDetailRow("配置模型", it) }
    UsageDetailRow("请求模型", attempt.modelName)
    UsageDetailRow(
        "实际模型",
        attempt.actualModel?.let { "$it · Provider confirmed" } ?: "Provider 未回传",
    )
    attempt.actualModelEvidenceSource?.let { UsageDetailRow("Evidence", it) }
    attempt.responseId?.let { UsageDetailRow("Response ID", it) }
    UsageDetailRow("Step", attempt.stepKey)
    if (attempt.fallbackFrom != null && attempt.fallbackTo != null) {
        UsageDetailRow("Fallback", "${attempt.fallbackFrom} → ${attempt.fallbackTo}")
    }
    attempt.fallbackReason?.let { UsageDetailRow("Fallback reason", it) }
    attempt.failureReason?.let { UsageDetailRow("失败原因", it) }
    UsageDetailRow("开始", Instant.ofEpochMilli(attempt.startedAt).toString())
    attempt.finishedAt?.let { UsageDetailRow("结束", Instant.ofEpochMilli(it).toString()) }
    val latency = attempt.usage?.durationMs
        ?: attempt.finishedAt?.let { (it - attempt.startedAt).coerceAtLeast(0) }
    latency?.let { UsageDetailRow("Latency", "${it}ms") }
    attempt.reasoningLevel?.let { UsageDetailRow("Reasoning effort", it) }
    attempt.usage?.usage?.let { usage ->
        UsageDetailRow("输入 / 输出", "${usage.promptTokens.exact()} / ${usage.completionTokens.exact()}")
        usage.cacheUsage()?.let { receipt ->
            UsageDetailRow("缓存命中率", receipt.hitRate ?: "未完整报告")
            UsageDetailRow("Cache read", cacheCountLabel(receipt.read, receipt.readReported))
            UsageDetailRow("Cache write", cacheCountLabel(receipt.written, receipt.writeReported))
        } ?: UsageDetailRow("缓存", "无可确认回执")
        UsageDetailRow("实际服务层级", usage.serviceTier ?: "未回传")
        usage.cacheWriteTtlUsage?.let { split ->
            UsageDetailRow("缓存写入时长", "30 分钟 " + split.ttl30mTokens.exact() + " · 12 小时 " + split.ttl12hTokens.exact())
        } ?: if (usage.cacheWriteTokens > 0) UsageDetailRow("缓存写入时长", "未回传拆分") else Unit
        if (usage.reasoningTokens > 0) UsageDetailRow("Reasoning tokens", usage.reasoningTokens.exact())
    }
    if (attempt.usage == null) UsageDetailRow("用量回执", if (attempt.finishedAt == null) "等待" else "未回传；价格未知")
    attempt.usage?.let { fact ->
        fact.prefixRelation?.let { encoded ->
            val fields = encoded.split('/')
            val wire = fields.size == 4 && fields[0] == "WIRE"
            val relation = if (wire) fields[1] else encoded
            if (wire) {
                UsageDetailRow("实际接口", when (fields[2]) {
                    "CHATGPT_RESPONSES" -> "ChatGPT 登录 · 官方 Responses API"
                    "OPENAI_RESPONSES" -> "API Key · 官方 Responses API"
                    "DEEPSEEK_CHAT" -> "DeepSeek 官方 Chat Completions"
                    else -> "兼容或其他接口"
                })
                UsageDetailRow("实际发送缓存设置", when (fields[3]) {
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
            UsageDetailRow("前缀比较", when (relation) {
                "FIRST_OR_PROCESS_RESTART" -> "首次或进程重启，暂无基线"
                "SAME_TURN" -> "同轮请求"
                "CROSS_TURN" -> "跨轮请求"
                "ROUTE_CHANGED" -> "实际模型、接口或凭据变更；不可比较"
                "ACTUAL_MODEL_UNKNOWN" -> "实际模型未回传，不比较"
                else -> "轮次不可确认"
            })
            fact.prefixSameSegment?.let { UsageDetailRow("Context segment 比较", if (it) "相同" else "不同") }
            fact.prefixCommonChars?.let { common ->
                UsageDetailRow(if (wire) "实际请求相同文本前缀" else "本地相同前缀", "至少 " + common.exact() + " 字符 / 前次 " + (fact.prefixPreviousChars?.exact() ?: "未知"))
            }
            fact.prefixCurrentChars?.let { UsageDetailRow("本地请求文本字符数", it.exact()) }
            fact.prefixChangeKind?.let { UsageDetailRow("首次差异", it.prefixChangeLabel()) }
            fact.prefixSameTools?.let { UsageDetailRow("工具定义比较", if (it) "相同" else "已变") }
            UsageDetailRow("比较边界", when {
                wire && fact.prefixLimited == true -> "实际序列化文本，达到采样上限；非供应商缓存 token"
                wire -> "实际序列化文本字符，工具独立核对；非供应商缓存 token"
                fact.prefixLimited == true -> "历史本地投影，仅有限采样"
                else -> "历史本地投影；非实际请求"
            })
        }
    }
    UsageDetailRow("Billing source", attempt.billingSource.displayName())
    UsageDetailRow("计费", attempt.billingSource.costLabel(attempt.estimatedCostMicros))
}

private data class UsageSegment(val label: String, val tokens: Int, val color: Color)

/**
 * 最后一次请求的上下文占用：缓存读取、缓存写入、普通输入、输出依次排开，剩下的是窗口里的空余
 */
@Composable
private fun ContextUsageBar(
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

@Composable
private fun UsageDetailRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.Start),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            color = LocalContentColor.current.copy(alpha = 0.7f),
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1.35f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun StatsIcon(imageVector: ImageVector, contentDescription: String) {
    Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        modifier = Modifier.size(12.dp)
    )
}

@Composable
fun StatsItem(
    icon: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        icon()
        content()
    }
}

private data class NerdStats(
    val messageId: String,
    val createdAt: String,
    val finishedAt: String?,
    val total: TokenUsage,
    val lastUsage: TokenUsage,
    val lastUsageConfirmed: Boolean,
    val steps: Int,
    val contextTokens: Int,
    val durationMillis: Long?,
    val tps: Float?,
    val providerName: String?,
    val modelName: String?,
    val reasoningLevel: String?,
    val contextSegmentId: String?,
    val estimatedCostMicros: Long?,
    val contextBlocks: List<me.rerere.ai.ui.ContextBlockSnapshot>,
    val runtimeTaskId: String?,
    val attempts: List<RuntimeModelAttemptDetail>,
    val hasUnknownCost: Boolean,
)

private fun UIMessage.nerdStats(
    usage: TokenUsage,
    modelName: String?,
    runtime: RuntimeTaskDetail?,
): NerdStats {
    val selectedAttempt = runtime?.attempts?.lastOrNull { it.usage?.usage != null }
        ?: runtime?.attempts?.lastOrNull()
    val last = selectedAttempt?.usage?.usage ?: lastRequestUsage() ?: usage
    // 旧消息没有记录生成耗时，退回用创建到完成的总时长估算
    val durationMillis = finishedAt?.let { finishedAt ->
        generationTimeMs ?: Duration.between(
            createdAt.toJavaLocalDateTime(),
            finishedAt.toJavaLocalDateTime()
        ).toMillis()
    }?.takeIf { it > 0 }
    val runtimeDuration = runtime?.attempts?.sumOf { attempt ->
        attempt.usage?.durationMs
            ?: attempt.finishedAt?.let { (it - attempt.startedAt).coerceAtLeast(0) }
            ?: 0L
    }?.takeIf { it > 0 }
    val succeededSteps = runtime?.attempts
        ?.filter { it.status == "SUCCEEDED" }
        ?.map { it.stepKey }
        ?.distinct()
        ?.size
        ?.takeIf { it > 0 }
    val actualDuration = runtimeDuration ?: durationMillis
    return NerdStats(
        messageId = id.toString(),
        createdAt = createdAt.toString(),
        finishedAt = finishedAt?.toString(),
        total = runtime?.totalUsage ?: usage,
        lastUsage = last,
        lastUsageConfirmed = selectedAttempt?.usage?.usage != null || lastUsage != null || (stepCount == 1 && this.usage != null),
        steps = succeededSteps ?: stepCount ?: 1,
        contextTokens = last.promptTokens + last.completionTokens,
        durationMillis = actualDuration,
        tps = actualDuration?.takeIf { it > 0 }?.let {
            (runtime?.totalUsage ?: usage).completionTokens.toFloat() / it * 1000
        },
        providerName = selectedAttempt?.providerName ?: providerSnapshot ?: providerId?.toString(),
        modelName = selectedAttempt?.modelDisplayName ?: selectedAttempt?.modelName ?: modelName,
        reasoningLevel = selectedAttempt?.reasoningLevel ?: reasoningLevel?.name,
        contextSegmentId = selectedAttempt?.contextSegmentId ?: contextSegmentId,
        estimatedCostMicros = if (runtime != null) runtime.estimatedCostMicros else estimatedCostMicros,
        contextBlocks = if (runtime != null) selectedAttempt?.contextBlocks.orEmpty() else contextBlocks,
        runtimeTaskId = runtimeTaskId,
        attempts = runtime?.attempts.orEmpty(),
        hasUnknownCost = runtime?.hasUnknownCost == true,
    )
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

private fun String.contextBlockLabel(): String = when (this) {
    "CORE_IDENTITY" -> "Core Identity"
    "CORE_BOND" -> "Core Bond"
    "USER_PROFILE" -> "User Profile"
    "STYLE_PROFILE" -> "Style Profile"
    "PROJECT_CONTEXT" -> "Project"
    "LONG_TERM_MEMORY_SUMMARY" -> "Long-term Summary"
    "RETRIEVED_EVIDENCE" -> "Retrieved Evidence"
    "CHECKPOINT" -> "Checkpoint"
    "RUNTIME_STATE" -> "Runtime"
    "CURRENT_USER_MESSAGE" -> "Current User"
    "CURRENT_SHARED_STATE" -> "Current State"
    "OPTIONAL_RECALL" -> "Recall"
    "TOOL_CONTRACT" -> "Tools"
    "RECENT_RAW" -> "Recent Raw"
    else -> this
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

private fun cacheCountLabel(count: Int, reported: Boolean?): String = when {
    reported == true -> count.exact()
    count > 0 -> count.exact() + "（已知部分；完整性未知）"
    else -> "未回传"
}
