package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.repository.GalaxyReviews
import me.rerere.rikkahub.data.repository.ReviewProgress
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.runtime.MemoryMeter
import me.rerere.rikkahub.data.runtime.scopedReviewUsage
import me.rerere.rikkahub.data.runtime.scopedReviewRequestDiagnostic
import me.rerere.rikkahub.data.runtime.reviewChargeKey
import org.koin.compose.koinInject
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog

/** Read-only, collapsed by default; no model calls and no process-wide bill exposure. */
@Composable
internal fun GalaxyReviewUsageReceipt(session: GalaxyReviews, progress: ReviewProgress) {
    if (!progress.fullReview || progress.source != session.source) return
    val store = koinInject<SettingsStore>()
    val settings by store.settingsFlow.collectAsStateWithLifecycle()
    val actor = settings.getAssistantById(session.actor) ?: return
    if (settings.assistantId != session.actor || actor.memoryId != session.library ||
        !actor.enableMemory || !actor.atomizationModelEnabled || actor.isSecretary) return
    var expanded by remember(session.name, progress.run) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("memory.review.usage")) {
        Text("本轮用量与缓存")
    }
    if (!expanded) return
    key(session.name, progress.run) {
        // Compose state may briefly retain the previous session when switching libraries.
        // Re-read the actual scoped session before exposing any matched charge.
        val verified by produceState<Boolean?>(null, session, progress.run) {
            session.updates.collect {
                value = try {
                    withContext(Dispatchers.IO) {
                        session.read()?.let { it.run == progress.run && it.fullReview } == true
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { false }
            }
        }
        val meter = koinInject<MemoryMeter>()
        val snapshot by meter.state.collectAsStateWithLifecycle()
        var readFailed by remember { mutableStateOf(false) }
        LaunchedEffect(meter) {
            try { meter.load() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { readFailed = true }
        }
        val current = snapshot
        val clipboard = LocalClipboardManager.current
        val copyScope = rememberCoroutineScope()
        val hasDiagnostic = verified == true && !readFailed && current != null &&
            reviewChargeKey(progress.run)?.let { key -> current.charges.any { it.task == key } } == true
        // Keep the pending-review list layout unchanged on small screens.
        SoftwareAlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text("本轮用量与缓存") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    when {
                        verified == false || readFailed -> Text("无法核对本轮收据", style = MaterialTheme.typography.bodySmall)
                        verified != true || current == null -> Text("读取本轮收据…", style = MaterialTheme.typography.bodySmall)
                        else -> {
                            val receipts = remember(current, progress.run) { scopedReviewUsage(current, progress.run) }
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (receipts.isEmpty()) Text("暂无可归属本轮的收据", style = MaterialTheme.typography.bodySmall)
                                receipts.forEach { (stage, receipt) ->
                                    Text("$stage · ${receipt.calls} 次请求", style = MaterialTheme.typography.labelMedium)
                                    fun report(value: Long?, reported: Int): String = if (value == null) "未报告"
                                        else "$value" + if (reported < receipt.calls) "（$reported/${receipt.calls} 次已报告）" else ""
                                    Text("输入 ${report(receipt.input, receipt.inputReports)} · 命中 ${report(receipt.hits, receipt.hitReports)}",
                                        style = MaterialTheme.typography.bodySmall)
                                    Text("命中率 " + (receipt.hitRate?.let { String.format(Locale.ROOT, "%.1f%%", it * 100) }
                                        ?: "未完整报告"), style = MaterialTheme.typography.bodySmall)
                                    val settled = receipt.settledMicros?.movePointLeft(6)?.stripTrailingZeros()?.toPlainString()
                                    Text(buildString {
                                        append("已结估算/核对 ")
                                        append(settled?.let { "¥$it（${receipt.settled} 笔）" } ?: "—")
                                        if (receipt.pending > 0) append(" · ${receipt.pending} 笔待核/未结")
                                        if (receipt.unpriced > 0) append("（其中 ${receipt.unpriced} 笔未定价/费率待核）")
                                    }, style = MaterialTheme.typography.bodySmall)
                                }
                                Text("仅计仍保存的同轮收据，不代表供应商实收；不含无法归属的请求。",
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { expanded = false }) { Text("收起") } },
            dismissButton = {
                TextButton(enabled = hasDiagnostic, modifier = Modifier.testTag("memory.review.usage.copy-diagnostic"),
                    onClick = {
                        copyScope.launch {
                            try {
                                val sameRun = withContext(Dispatchers.IO) {
                                    session.read()?.let { it.run == progress.run && it.fullReview } == true
                                }
                                val live = store.settingsFlow.value
                                val liveActor = live.getAssistantById(session.actor)
                                if (!sameRun || live.assistantId != session.actor ||
                                    liveActor == null || liveActor.memoryId != session.library || !liveActor.enableMemory ||
                                    !liveActor.atomizationModelEnabled || liveActor.isSecretary) return@launch
                                meter.state.value?.let { latest ->
                                    scopedReviewRequestDiagnostic(latest, progress.run)?.let { text ->
                                        clipboard.setText(AnnotatedString(text))
                                    }
                                }
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { /* No unverifiable receipt copied. */ }
                        }
                    }) { Text("复制请求诊断") }
            },
        )
    }
}
