package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.ContextProvenanceSnapshot
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.utils.writeClipboardText
import java.util.Locale

@Composable
internal fun ChatMessageCopySheet(
    message: UIMessage,
    target: MessageBubbleTarget = MessageBubbleTarget(),
    onEdit: (() -> Unit)? = null,
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val settings = LocalSettings.current
    val modelName = remember(settings.providers, message.modelId, message.modelSnapshot) {
        settings.findModelById(message.modelId)?.let { it.displayName.ifBlank { it.modelId } }
            ?: message.modelSnapshot?.displayName
    }
    val details = remember(message, modelName) { message.toChatMessageDetailSnapshot(modelName) }
    var showRawStructure by remember(message.id, target) { mutableStateOf(false) }
    val paper = LocalSoftwareSurface.current
    val animateDetails = paper && !systemReducedMotion()
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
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

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = {
                            context.writeClipboardText(
                                message.textForBubbleTarget(
                                    target = target,
                                    breaksEnabled = settings.displaySetting.enableAssistantMessageBreaks,
                                    maxSegments = settings.displaySetting.messageBreakMaxSegments,
                                )
                            )
                        }
                    ) {
                        Icon(HugeIcons.Copy01, contentDescription = stringResource(R.string.copy))
                    }
                    if (onEdit != null) {
                        IconButton(
                            onClick = {
                                onDismissRequest()
                                onEdit()
                            }
                        ) {
                            Icon(HugeIcons.Edit01, contentDescription = stringResource(R.string.edit))
                        }
                    }
                }
            }

            val original: @Composable () -> Unit = {
                val rawText = message.textForBubbleTarget(
                    target = target,
                    breaksEnabled = settings.displaySetting.enableAssistantMessageBreaks,
                    maxSegments = settings.displaySetting.messageBreakMaxSegments,
                )
                Text("原始内容", style = MaterialTheme.typography.titleMedium)

                if (rawText.isBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = stringResource(R.string.no_text_content_to_copy),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    SelectionContainer {
                        Text(text = rawText, style = MaterialTheme.typography.bodyMedium,
                            modifier = if (paper) Modifier.fillMaxWidth() else Modifier.fillMaxWidth()
                                .heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                }

                HorizontalDivider()
            }
            if (!paper) original()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (paper) original()
                Text("调用详情", style = MaterialTheme.typography.titleMedium)
                MessageDetailRow("消息 ID", details.messageId)
                MessageDetailRow("角色", details.role)
                MessageDetailRow("创建时间", details.createdAt)
                details.finishedAt?.let { MessageDetailRow("完成时间", it) }
                details.provider?.let { MessageDetailRow("Provider", it) }
                details.model?.let { MessageDetailRow("模型", it) }
                details.reasoningLevel?.let { MessageDetailRow("思考力度", it) }
                details.contextSegmentId?.let { MessageDetailRow("Context segment", it) }
                if (details.stepCount > 1) MessageDetailRow("模型请求次数", details.stepCount.toString())
                details.durationMillis?.let { MessageDetailRow("模型生成耗时", "%.3fs".format(Locale.US, it / 1000.0)) }
                details.lastUsage?.let { usage ->
                    MessageDetailRow("本次输入", usage.promptTokens.toString())
                    MessageDetailRow("本次输出", usage.completionTokens.toString())
                    MessageDetailRow("缓存读取", usage.cachedTokens.toString())
                    MessageDetailRow("缓存写入", usage.cacheWriteTokens.toString())
                    MessageDetailRow("推理 Token", usage.reasoningTokens.toString())
                }
                if (details.stepCount > 1) details.totalUsage?.let { usage ->
                    MessageDetailRow("累计输入", usage.promptTokens.toString())
                    MessageDetailRow("累计输出", usage.completionTokens.toString())
                }
                details.estimatedCostMicros?.let {
                    MessageDetailRow("估算费用", "$" + "%.6f".format(Locale.US, it / 1_000_000.0).trimEnd('0').trimEnd('.'))
                }
                if (details.contextBlocks.isNotEmpty()) {
                    Text("本轮上下文", style = MaterialTheme.typography.titleMedium)
                }
                details.contextBlocks.sortedBy { it.insertionOrder }.forEach { block ->
                    MessageDetailRow(
                        "#${block.insertionOrder} · ${block.kind}",
                        "${block.estimatedTokens} token · ${block.source.ifBlank { "legacy" }} · ${if (block.enabled) "启用" else "停用"}",
                    )
                    if (block.selectionReason.isNotBlank()) {
                        MessageDetailRow("入选原因", block.selectionReason)
                    }
                    block.items.forEach { item ->
                        MessageDetailRow(
                            "↳ ${item.contentKind} · #${item.insertionOrder}",
                            buildString {
                                append("${item.estimatedTokens} token · ${item.source}")
                                item.relevance?.let { append(" · relevance ${"%.2f".format(Locale.US, it)}") }
                                item.providerTarget?.let { append(" · $it") }
                            },
                        )
                        MessageDetailRow("为什么", item.selectionReason)
                        ContextSourceButton(
                            provenance = item.provenance,
                            onOpenChat = { source ->
                                onDismissRequest()
                                navController.replaceAppSurface(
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
                                navController.replaceAppSurface(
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
                        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("context.resolutions.${block.kind}")) {
                            Text("语义裁决 · ${block.resolutions.size} 项 · 预计节省 $savedTokens token")
                        }
                        if (expanded) block.resolutions.forEach { decision ->
                            MessageDetailRow(decision.status, decision.semanticKey)
                            MessageDetailRow("原来源", "${decision.source.sourceType} · ${decision.source.sourceId}")
                            MessageDetailRow("保留来源", "${decision.retainedSource.sourceType} · ${decision.retainedSource.sourceId}")
                            val sent = if (decision.retainedInRequest) "入选本轮" else "随后被预算裁剪"
                            MessageDetailRow("裁决原因", "${decision.reason} · $sent · 预计节省 ${decision.savedTokens} token")
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("原始结构", style = MaterialTheme.typography.titleMedium)
                    Row {
                        TextButton(onClick = { context.writeClipboardText(details.rawJson) }) { Text("复制 JSON") }
                        TextButton(onClick = { showRawStructure = !showRawStructure }) {
                            Text(if (showRawStructure) "收起" else "展开")
                        }
                    }
                }
                AnimatedVisibility(
                    visible = showRawStructure,
                    enter = if (animateDetails) expandVertically(tween(InfosetMotion.SHORT, easing = InfosetMotion.Out), expandFrom = Alignment.Top) +
                        fadeIn(tween(InfosetMotion.MICRO)) else EnterTransition.None,
                    exit = if (animateDetails) shrinkVertically(tween(InfosetMotion.MICRO, easing = InfosetMotion.In), shrinkTowards = Alignment.Top) +
                        fadeOut(tween(InfosetMotion.MICRO)) else ExitTransition.None,
                ) {
                    SelectionContainer {
                        Text(
                            text = details.rawJson,
                            modifier = if (paper) Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.small)
                                .padding(12.dp) else Modifier,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                }
            }
        }
    }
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
private fun MessageDetailRow(label: String, value: String) {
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
