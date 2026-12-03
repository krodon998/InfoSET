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
    val runtimeDetail by produceState<RuntimeTaskDetail?>(
        initialValue = null,
        key1 = message.runtimeTaskId,
        key2 = message.usage,
        key3 = message.finishedAt,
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
                        .clickable { scope.launch { tooltipState.show() } }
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
                            Text(text = stringResource(R.string.chat_message_usage_context_short, stats.contextTokens.formatNumber()))
                            val cached = stats.lastUsage.cachedTokens
                            if (cached > 0) {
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
        ContextUsageBar(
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
        UsageDetailRow("本次输入", stats.lastUsage.promptTokens.exact())
        if (stats.lastUsage.cachedTokens > 0) {
            UsageDetailRow("本次缓存读取", stats.lastUsage.cachedTokens.exact())
            val hitRate = if (stats.lastUsage.promptTokens > 0) {
                stats.lastUsage.cachedTokens.toDouble() / stats.lastUsage.promptTokens * 100.0
            } else 0.0
            UsageDetailRow("本次缓存命中率", String.format(Locale.US, "%.1f%%", hitRate))
        }
        if (stats.lastUsage.cacheWriteTokens > 0) {
            UsageDetailRow("本次缓存写入", stats.lastUsage.cacheWriteTokens.exact())
        }
        val visibleOutput = (stats.lastUsage.completionTokens - stats.lastUsage.reasoningTokens).coerceAtLeast(0)
        UsageDetailRow("本次输出", visibleOutput.exact())
        if (stats.lastUsage.reasoningTokens > 0) {
            UsageDetailRow("本次推理", stats.lastUsage.reasoningTokens.exact())
        }
        if (stats.steps > 1) {
            UsageDetailRow(stringResource(R.string.chat_message_usage_step_count), stats.steps.toString())
            UsageDetailRow(stringResource(R.string.chat_message_usage_total_input), total.promptTokens.exact())
            if (total.cachedTokens > 0) UsageDetailRow(stringResource(R.string.chat_message_usage_total_cached), total.cachedTokens.exact())
            UsageDetailRow(stringResource(R.string.chat_message_usage_total_output), total.completionTokens.exact())
            if (total.cacheWriteTokens > 0) UsageDetailRow("累计缓存写入", total.cacheWriteTokens.exact())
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
        if (usage.cachedTokens > 0) UsageDetailRow("Cache read", usage.cachedTokens.exact())
        if (usage.cacheWriteTokens > 0) UsageDetailRow("Cache write", usage.cacheWriteTokens.exact())
        if (usage.reasoningTokens > 0) UsageDetailRow("Reasoning tokens", usage.reasoningTokens.exact())
    }
    UsageDetailRow("Billing source", attempt.billingSource.displayName())
    UsageDetailRow("计费", attempt.billingSource.costLabel(attempt.estimatedCostMicros))
}

private data class UsageSegment(val label: String, val tokens: Int, val color: Color)

/**
 * 最后一次请求的上下文占用：缓存命中、未命中的输入、输出依次排开，剩下的是窗口里的空余
 */
@Composable
private fun ContextUsageBar(
    lastUsage: TokenUsage,
    contextLength: Int?,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val segments = listOf(
        UsageSegment(stringResource(R.string.chat_message_usage_cached), lastUsage.cachedTokens, colorScheme.primary),
        UsageSegment("缓存写入", lastUsage.cacheWriteTokens, colorScheme.secondary),
        UsageSegment(
            stringResource(R.string.chat_message_usage_input),
            (lastUsage.promptTokens - lastUsage.cachedTokens).coerceAtLeast(0),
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
    val selectedAttempt = runtime?.attempts?.lastOrNull { it.status == "SUCCEEDED" }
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
