package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.ai.ui.ContextProvenanceSnapshot
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.activeApprovalTools
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.InformationCircle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.runtime.RuntimeTaskDetail
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.utils.writeClipboardText
import java.util.Locale

@Composable
internal fun ChatMessageCopySheet(
    message: UIMessage,
    target: MessageBubbleTarget = MessageBubbleTarget(),
    onCorrectText: (suspend (kotlin.uuid.Uuid, Int, UIMessagePart.Text, String) -> Boolean)? = null,
    editImmediately: Boolean = false,
    initiallyShowDetails: Boolean = false,
    runtimeDetail: RuntimeTaskDetail? = null,
    runtimeDetailLoaded: Boolean = false,
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val settings = LocalSettings.current
    val modelName = remember(settings.providers, message.modelId, message.modelSnapshot) {
        settings.findModelById(message.modelId)?.let { it.displayName.ifBlank { it.modelId } }
            ?: message.modelSnapshot?.displayName
    }
    val contextLength = remember(settings.providers, message.modelId) {
        settings.findModelById(message.modelId)?.contextLength?.takeIf { it > 0 }
    }
    val display = settings.displaySetting
    val mode = display.assistantMessageBreakMode
    val limit = display.messageBreakMaxSegments
    val segment = remember(message, target, mode, limit) {
        message.segmentForBubbleTarget(target, mode, limit)
    }
    val originalText = remember(message, target, mode, limit) {
        if (target.segmentIndex == null) message.textForBubbleTarget(target, mode, limit) else segment?.text.orEmpty()
    }
    val partIndex = target.partIndex
    val part = partIndex?.let { message.parts.getOrNull(it) as? UIMessagePart.Text }
    // A missing segment must never turn a partial edit into a whole-part replacement.
    val editRange = if (target.segmentIndex == null) part?.text?.indices else segment?.sourceRange
    var showDetails by rememberSaveable(
        message.id.toString(),
        target.partIndex,
        target.segmentIndex,
        initiallyShowDetails,
    ) { mutableStateOf(initiallyShowDetails) }
    var editPart by remember(
        message.id,
        target
    ) { mutableStateOf(part.takeIf { editImmediately && editRange != null }) }
    var selectedRange by remember(message.id, target) { mutableStateOf(editRange ?: IntRange.EMPTY) }
    var draft by rememberSaveable(message.id.toString(), target.partIndex, target.segmentIndex) {
        mutableStateOf(if (editImmediately &&
            editRange != null) {
            part?.text?.substring(editRange).orEmpty()
        } else {
            ""
        })
    }
    var error by remember(message.id, target) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var rawTab by rememberSaveable(message.id.toString()) { mutableStateOf(false) }
    val originalScroll = rememberScrollState()
    val callScroll = rememberScrollState()
    val rawScroll = rememberScrollState()
    val paper = LocalSoftwareSurface.current
    val expected = editPart
    if (expected != null && partIndex != null && onCorrectText != null) {
        fun closeEditor() {
            if (editImmediately) onDismissRequest() else editPart = null
        }
        MessageEditorPage(
            value = draft,
            onChange = { draft = it },
            onClose = ::closeEditor,
            canSave = draft.isNotBlank() && draft != expected.text.substring(selectedRange),
            busy = saving,
            error = error,
            onSave = {
                saving = true
                scope.launch {
                    try {
                        val replacement = expected.text.replaceRange(selectedRange, draft)
                        if (onCorrectText(message.id, partIndex, expected, replacement)) {
                            closeEditor()
                        } else {
                            error = "原文已变化，请重新打开编辑"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = "保存失败，请重试"
                    } finally {
                        saving = false
                    }
                }
            },
        )
        return
    }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        ),
        sheetGesturesEnabled = false,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (paper) 22.dp else 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        onDismissRequest()
                    }
                ) {
                    Icon(HugeIcons.Cancel01, contentDescription = "关闭消息详情")
                }

                Text(
                    text = "消息详情",
                    modifier = if (paper) Modifier.weight(1f).padding(start = 4.dp) else Modifier,
                    style = MaterialTheme.typography.headlineSmall,
                )

                IconButton(onClick = { showDetails = !showDetails }, enabled = editPart == null) {
                    Icon(HugeIcons.InformationCircle, contentDescription = if (showDetails) "返回原始内容" else "查看调用详情和原始结构")
                }
            }

            if (showDetails) {
                androidx.compose.material3.PrimaryTabRow(selectedTabIndex = if (rawTab) 1 else 0) {
                    listOf("调用详情", "原始结构").forEachIndexed { index, title ->
                        androidx.compose.material3.Tab(
                            selected = rawTab == (index == 1),
                            onClick = { rawTab = index == 1 },
                            text = { Text(title) }
                        )
                    }
                }
            }
            Column(
                modifier = Modifier.weight(
                    1f
                ).fillMaxWidth().verticalScroll(if (!showDetails) {
                    originalScroll
                } else if (rawTab) {
                    rawScroll
                } else {
                    callScroll
                }).testTag(if (showDetails && !rawTab) "chat.message.detail.calls" else "chat.message.detail.content"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) content@{
                if (!showDetails) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("原始内容", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (editPart == null) {
                            IconButton(onClick = { context.writeClipboardText(originalText) }) {
                                Icon(HugeIcons.Copy01, contentDescription = stringResource(R.string.copy))
                            }
                            if (onCorrectText != null && part != null && editRange != null) {
                                IconButton(onClick = {
                                    editPart = part
                                    selectedRange = editRange
                                    draft = part.text.substring(editRange)
                                    error = null
                                }) {
                                    Icon(HugeIcons.Edit01, contentDescription = stringResource(R.string.edit))
                                }
                            }
                        }
                    }

                    if (originalText.isBlank()) {
                        Text(
                            stringResource(R.string.no_text_content_to_copy),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        SelectionContainer { Text(originalText, style = MaterialTheme.typography.bodyMedium) }
                    }
                    return@content
                }
                val details = remember(message, modelName, runtimeDetail) {
                    message.toChatMessageDetailSnapshot(modelName, runtimeDetail)
                }
                if (rawTab) {
                    TextButton(onClick = { context.writeClipboardText(details.rawJson) }) { Text("复制 JSON") }
                    SelectionContainer {
                        Text(
                            details.rawJson,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                    return@content
                }
                Text("调用详情", style = MaterialTheme.typography.titleMedium)
                if (details.totalUsage != null || details.lastUsage != null) {
                    Text("用量", style = MaterialTheme.typography.titleMedium)
                    val showTotal = details.stepCount > 1 || details.attempts.size > 1 || details.lastUsage == null
                    details.lastUsage?.let { usage ->
                        ContextUsageBar(lastUsage = usage, contextLength = contextLength)
                        UsageSummary("末次有回执", usage)
                    } ?: MessageDetailRow("末次用量", "旧记录累计 · 末次未知")
                    if (showTotal) details.totalUsage?.let { UsageSummary("累计", it) }
                    details.estimatedCostMicros?.let {
                        MessageDetailRow("估算费用", "$" + "%.6f".format(Locale.US, it / 1_000_000.0).trimEnd('0').trimEnd('.'))
                    }
                    if (details.hasUnknownCost) MessageDetailRow("费用完整性", "含未知费用字段")
                    var fullUsage by rememberSaveable(message.id.toString()) { mutableStateOf(false) }
                    TextButton(onClick = { fullUsage = !fullUsage }, modifier = Modifier.testTag("chat.usage.full")) {
                        Text(if (fullUsage) "收起完整用量" else "查看完整用量")
                    }
                    if (fullUsage) {
                        details.lastUsage?.let { UsageReceiptDetails("末次", it) }
                        if (showTotal) details.totalUsage?.let { UsageReceiptDetails("累计", it) }
                    }
                }
                if (message.runtimeTaskId != null && details.attempts.isEmpty()) {
                    // Do not imply that a message-only usage fallback is a per-call receipt.
                    Text(
                        if (runtimeDetailLoaded) "暂无逐次调用明细" else "读取调用明细中",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                MessageUsageAttempts(details.attempts)
                details.modelCalls.lastOrNull()?.let { call ->
                    Text("模型与调用", style = MaterialTheme.typography.titleMedium)
                    MessageDetailRow("配置模型", call.configuredModel)
                    MessageDetailRow("请求模型", call.requestedModel)
                    MessageDetailRow(
                        "实际模型",
                        call.actualModel?.let { "$it  ✓ Provider confirmed" }
                            ?: "Provider 未回传，无法独立确认",
                    )
                    MessageDetailRow("Provider", call.providerName ?: call.providerId ?: "未知")
                    MessageDetailRow(
                        "Fallback",
                        if (call.fallbackFrom != null && call.fallbackTo != null) {
                            "${call.fallbackFrom} → ${call.fallbackTo}"
                        } else {
                            "无本地 fallback 记录"
                        },
                    )
                    call.fallbackReason?.let { MessageDetailRow("原因", it.fallbackReasonLabel()) }
                    val attemptNumber = details.attempts.indexOfFirst { it.id == call.attemptId }
                        .takeIf { it >= 0 }?.plus(1)
                        ?: details.modelCalls.indexOfFirst { it.attemptId == call.attemptId }.plus(1)
                    MessageDetailRow("Attempt", attemptNumber.coerceAtLeast(1).toString())
                    call.actualModelEvidenceSource?.let { MessageDetailRow("核验证据", it) }
                }
                MessageDetailRow("消息 ID", details.messageId)
                details.runtimeTaskId?.let { MessageDetailRow("Task ID", it) }
                MessageDetailRow("角色", details.role)
                MessageDetailRow("创建时间", details.createdAt)
                details.finishedAt?.let { MessageDetailRow("完成时间", it) }
                if (details.modelCalls.isEmpty()) {
                    details.provider?.let { MessageDetailRow("Provider 快照", it) }
                    details.model?.let { MessageDetailRow("模型快照", it) }
                }
                details.reasoningLevel?.let { MessageDetailRow("思考力度", it) }
                details.contextSegmentId?.let { MessageDetailRow("Context segment", it) }
                if (details.stepCount > 1) MessageDetailRow("模型请求次数", details.stepCount.toString())
                details.durationMillis?.let { duration ->
                    MessageDetailRow("模型生成耗时", "%.3fs".format(Locale.US, duration / 1000.0))
                    if (duration > 0) details.totalUsage?.let { usage ->
                        MessageDetailRow("生成速度", "%.1f tok/s".format(Locale.US, usage.completionTokens * 1000.0 / duration))
                    }
                }
                message.turnTiming?.let { timing ->
                    Text("本轮耗时", style = MaterialTheme.typography.titleMedium)
                    fun time(us: Long, count: Int) =
                        "%.2f ms · %d 次".format(Locale.US, us / 1000.0, count)
                    MessageDetailRow("等待首个响应", time(timing.modelWaitUs, timing.modelAttempts))
                    MessageDetailRow("上下文编译", time(timing.compileUs, timing.compilations))
                    if (timing.projectionReuses > 0) MessageDetailRow("复用已编译上下文", "${timing.projectionReuses} 次")
                    MessageDetailRow("工具注册与发现", time(timing.discoveryUs, timing.discoveries))
                    val awaiting = timing.awaitingSinceMs != null && message.activeApprovalTools().isNotEmpty()
                    if (timing.approvalBatches > 0 || awaiting) {
                        val waiting = if (awaiting) " · 仍在等待" else ""
                        MessageDetailRow("审批等待", "${timing.approvalMs} ms$waiting")
                    }
                    MessageDetailRow("工具执行", time(timing.executeUs, timing.executions))
                    if (timing.networkRequests > 0) {
                        MessageDetailRow("其中 GitHub / MCP 请求累计", time(timing.networkUs, timing.networkRequests))
                    }
                }
                if (details.contextBlocks.isNotEmpty()) {
                    Text("本轮上下文", style = MaterialTheme.typography.titleMedium)
                }
                details.contextBlocks.sortedBy { it.insertionOrder }.forEach { block ->
                    MessageDetailRow(
                        "#${block.insertionOrder} · ${block.kind}",
                        "${block.estimatedTokens} token · ${block.source.ifBlank {
                            "legacy"
                        }} · ${if (block.enabled) "启用" else "停用"}",
                    )
                    if (block.selectionReason.isNotBlank()) {
                        MessageDetailRow("入选原因", block.selectionReason)
                    }
                    if (block.enabled && block.estimatedTokens > 0) {
                        MessageDetailRow("关闭此层预计节省", "约 ${block.estimatedTokens} token")
                    }
                    block.items.forEach { item ->
                        MessageDetailRow(
                            "↳ ${item.contentKind} · #${item.insertionOrder}",
                            buildString {
                                append("${item.estimatedTokens} token · ${item.source}")
                                item.relevance?.let { append(" · relevance ${"%.2f".format(Locale.US, it)}") }
                            },
                        )
                        val target = item.providerTarget
                        val mapping = when {
                            target == null -> "未记录"
                            "equivalent" in target || "degraded" in target -> "等效映射"
                            "(prefix)" in target -> "移到前缀"
                            else -> "直接映射"
                        }
                        MessageDetailRow("角色", listOfNotNull(item.mappedRole, target).joinToString(" → ").ifBlank { "未记录" })
                        MessageDetailRow("位置", "${item.insertionPoint ?: block.kind} · $mapping")
                        var showSource by remember(message.id, item.id) { mutableStateOf(false) }
                        TextButton(
                            onClick = { showSource = !showSource },
                            modifier = Modifier.testTag("context.source.${item.id}"),
                        ) {
                            Text(if (showSource) "收起来源与策略" else "查看来源、范围与缓存策略")
                        }
                        if (showSource) {
                            MessageDetailRow("入选原因", item.selectionReason.ifBlank { "未记录" })
                            item.slotId?.let { MessageDetailRow("配置项", it) }
                            MessageDetailRow("作用域", item.scope ?: "未记录")
                            MessageDetailRow("缓存策略", item.cachePolicy)
                        }
                        item.trimmedFromTokens?.let { original ->
                            MessageDetailRow("预算裁剪", "$original → ${item.estimatedTokens} token")
                        }
                        if (item.content.isNotBlank()) {
                            var contentExpanded by remember(message.id, item.id) { mutableStateOf(false) }
                            TextButton(onClick = { contentExpanded = !contentExpanded }) {
                                Text(if (contentExpanded) "收起实际内容" else "查看实际内容")
                            }
                            if (contentExpanded) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    SelectionContainer {
                                        Text(
                                            item.content,
                                            modifier = Modifier.padding(12.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                        ContextSourceButton(
                            provenance = item.provenance,
                            onOpenChat = { source ->
                                onDismissRequest()
                                navController.openChatSurface(
                                    Screen.Chat(
                                        id = source.conversationId.orEmpty(),
                                        nodeId = source.nodeId,
                                        messageId = source.messageId,
                                        partId = source.partId,
                                    )
                                )
                            },
                            onOpenFile = { memoryId, path ->
                                onDismissRequest()
                                navController.navigate(Screen.MemoryFile(memoryId, path))
                            },
                        )
                    }
                    block.droppedCandidates.forEach { dropped ->
                        MessageDetailRow(
                            "裁剪 · ${dropped.layer}",
                            "${dropped.estimatedTokens} token · ${dropped.reason} · ${dropped.source}",
                        )
                        ContextSourceButton(
                            provenance = dropped.provenance,
                            onOpenChat = { source ->
                                onDismissRequest()
                                navController.openChatSurface(
                                    Screen.Chat(
                                        id = source.conversationId.orEmpty(),
                                        nodeId = source.nodeId,
                                        messageId = source.messageId,
                                        partId = source.partId,
                                    )
                                )
                            },
                            onOpenFile = { memoryId, path ->
                                onDismissRequest()
                                navController.navigate(Screen.MemoryFile(memoryId, path))
                            },
                        )
                    }
                    if (block.resolutions.isNotEmpty()) {
                        var expanded by remember(message.id, block.kind) { mutableStateOf(false) }
                        val savedTokens = block.resolutions.sumOf { it.savedTokens }
                        TextButton(
                            onClick = { expanded = !expanded },
                            modifier = Modifier.testTag("context.resolutions.${block.kind}")
                        ) {
                            Text("语义裁决 · ${block.resolutions.size} 项 · 预计节省 $savedTokens token")
                        }
                        if (expanded) {
                            block.resolutions.forEach { decision ->
                                MessageDetailRow(decision.status, decision.semanticKey)
                                MessageDetailRow("原来源", "${decision.source.sourceType} · ${decision.source.sourceId}")
                                MessageDetailRow(
                                    "保留来源",
                                    "${decision.retainedSource.sourceType} · ${decision.retainedSource.sourceId}"
                                )
                                val sent = if (decision.retainedInRequest) "入选本轮" else "随后被预算裁剪"
                                MessageDetailRow(
                                    "裁决原因",
                                    "${decision.reason} · $sent · 预计节省 ${decision.savedTokens} token"
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun String.fallbackReasonLabel(): String = when (this) {
    "MODEL_UNAVAILABLE" -> "model unavailable"
    "RATE_LIMIT" -> "rate limit"
    "AUTH" -> "authorization failed"
    "NETWORK" -> "network failure"
    "UNKNOWN" -> "provider request failed"
    else -> this
}

@Composable
private fun ContextSourceButton(
    provenance: ContextProvenanceSnapshot,
    onOpenChat: (ContextProvenanceSnapshot) -> Unit,
    onOpenFile: (memoryId: String, path: String) -> Unit,
) {
    val fileRef = provenance.fileRef
    when {
        !provenance.conversationId.isNullOrBlank() -> {
            TextButton(onClick = { onOpenChat(provenance) }) {
                Text("打开原聊天 · ${provenance.sourceType}")
            }
        }
        !fileRef.isNullOrBlank() && '|' in fileRef -> {
            TextButton(
                onClick = {
                    onOpenFile(fileRef.substringBefore('|'), fileRef.substringAfter('|'))
                },
            ) {
                Text("打开原文件 · ${fileRef.substringAfter('|')}")
            }
        }
    }
}

@Composable
internal fun MessageDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SelectionContainer(modifier = Modifier.weight(1.5f)) {
            Text(value, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
        }
    }
}

/** A concise entry summary, with the full receipt only expanded on demand. */
@Composable
private fun UsageSummary(scope: String, usage: me.rerere.ai.core.TokenUsage) {
    val cache = usage.cacheUsage()
    MessageDetailRow(scope + "输入 / 输出", "${usage.promptTokens} / ${usage.completionTokens}")
    MessageDetailRow(scope + "缓存读取", if (cache == null) "未回传" else
        cacheCountLabel(cache.read, cache.readReported) + " · " + (cache.hitRate ?: "完整性未知"))
}

/** Keep absent/partial cache receipts distinct from explicit provider zero. */
@Composable
private fun UsageReceiptDetails(scope: String, usage: me.rerere.ai.core.TokenUsage) {
    val cache = usage.cacheUsage()
    MessageDetailRow(scope + "推理 Token", usage.reasoningTokens.toString())
    if (cache != null) {
        MessageDetailRow(scope + "缓存写入", cacheCountLabel(cache.written, cache.writeReported))
        MessageDetailRow(scope + "普通输入", cache.ordinary?.toString() ?: "未完整报告")
    } else {
        MessageDetailRow(scope + "缓存", "无可确认回执")
    }
    MessageDetailRow(scope + "实际服务层级", usage.serviceTier ?: "未回传")
    usage.cacheWriteTtlUsage?.let { split ->
        MessageDetailRow(scope + "缓存写入时长", "30 分钟 ${split.ttl30mTokens} · 12 小时 ${split.ttl12hTokens}")
    } ?: if (usage.cacheWriteTokens > 0) {
        MessageDetailRow(scope + "缓存写入时长", "供应商未回传拆分；费用可能为上界估算")
    } else Unit
}
