package me.rerere.rikkahub.ui.pages.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.runtime.RuntimeBillingSource
import me.rerere.rikkahub.data.runtime.RuntimeFactStore
import me.rerere.rikkahub.data.runtime.RuntimeModelAttemptDetail
import me.rerere.rikkahub.data.runtime.RuntimeTaskDetail
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.theme.CustomColors
import org.koin.compose.koinInject
import java.time.Instant
import java.util.Locale

@Composable
fun RuntimeTaskCostPage(taskId: String) {
    val facts = koinInject<RuntimeFactStore>()
    val detail by produceState<RuntimeTaskDetail?>(initialValue = null, key1 = taskId) {
        value = facts.taskDetail(taskId)
    }
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("任务费用详情") },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        val value = detail
        if (value == null) {
            Column(
                modifier = Modifier.padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("任务调用记录不存在")
                Text(taskId, style = MaterialTheme.typography.bodySmall)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 12.dp,
                    bottom = padding.calculateBottomPadding() + 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { TaskFactCard("Task ID", value.taskId) }
                item { TaskFactCard("操作", value.operation) }
                value.conversationId?.let { conversationId ->
                    item { TaskFactCard("会话", conversationId) }
                }
                value.totalUsage?.let { usage ->
                    item {
                        TaskFactCard(
                            "累计 Token",
                            "输入 ${usage.promptTokens} · 输出 ${usage.completionTokens} · 缓存 ${usage.cachedTokens} · 推理 ${usage.reasoningTokens}",
                        )
                    }
                }
                item {
                    TaskFactCard(
                        "标价估算合计",
                        value.estimatedCostMicros?.let(::taskUsd)
                            ?: if (value.hasUnknownCost) "未知（含无法可靠定价的调用）" else "\$0",
                    )
                }
                value.attempts.forEachIndexed { index, attempt ->
                    item { AttemptCostCard(index + 1, attempt) }
                }
            }
        }
    }
}

@Composable
private fun AttemptCostCard(index: Int, attempt: RuntimeModelAttemptDetail) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val model = attempt.modelDisplayName ?: attempt.modelName
            Text("调用 #$index", style = MaterialTheme.typography.titleSmall)
            Text(listOfNotNull(attempt.providerName, model, attempt.status).joinToString(" · "))
            Text("Step · ${attempt.stepKey}", style = MaterialTheme.typography.bodySmall)
            Text("选择原因 · ${attempt.decisionReason}", style = MaterialTheme.typography.bodySmall)
            attempt.fallbackReason?.let { Text("Fallback · $it", style = MaterialTheme.typography.bodySmall) }
            attempt.failureReason?.let { Text("失败 · $it", style = MaterialTheme.typography.bodySmall) }
            attempt.reasoningLevel?.let { Text("Reasoning · $it", style = MaterialTheme.typography.bodySmall) }
            attempt.usage?.let { usage ->
                Text(
                    "Token · ${usage.usage.promptTokens} in / ${usage.usage.completionTokens} out / ${usage.usage.cachedTokens} cache",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Latency · ${usage.durationMs} ms", style = MaterialTheme.typography.bodySmall)
            }
            Text("Billing · ${attempt.billingSource.taskLabel()}", style = MaterialTheme.typography.bodySmall)
            Text(
                "计费 · ${attempt.billingSource.costLabel(attempt.estimatedCostMicros)}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text("开始 · ${Instant.ofEpochMilli(attempt.startedAt)}", style = MaterialTheme.typography.bodySmall)
            attempt.finishedAt?.let {
                Text("结束 · ${Instant.ofEpochMilli(it)}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun TaskFactCard(label: String, value: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(value)
        }
    }
}

private fun RuntimeBillingSource.taskLabel(): String = when (this) {
    RuntimeBillingSource.SUBSCRIPTION -> "subscription"
    RuntimeBillingSource.API_ESTIMATE -> "API estimate"
    RuntimeBillingSource.API_CREDIT -> "API credit"
    RuntimeBillingSource.LOCAL -> "local"
    RuntimeBillingSource.UNKNOWN -> "unknown"
}

private fun RuntimeBillingSource.costLabel(estimatedCostMicros: Long?): String = when (this) {
    RuntimeBillingSource.SUBSCRIPTION ->
        estimatedCostMicros?.let { "订阅覆盖 · 标价估算 ${taskUsd(it)}" } ?: "订阅覆盖"
    RuntimeBillingSource.API_ESTIMATE ->
        estimatedCostMicros?.let { "API 标价估算 ${taskUsd(it)}" } ?: "API 估算未知"
    RuntimeBillingSource.API_CREDIT ->
        estimatedCostMicros?.let { "API 赠金 · 标价估算 ${taskUsd(it)}" } ?: "API 赠金"
    RuntimeBillingSource.LOCAL -> "本地运行"
    RuntimeBillingSource.UNKNOWN -> "未知"
}

private fun taskUsd(micros: Long): String =
    if (micros <= 0L) "\$0"
    else "\$" + String.format(Locale.US, "%.6f", micros / 1_000_000.0).trimEnd('0').trimEnd('.')
