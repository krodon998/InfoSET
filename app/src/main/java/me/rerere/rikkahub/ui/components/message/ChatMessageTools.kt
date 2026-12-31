package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.infoSetQuestionnaireDraftOrNull
import me.rerere.ai.ui.infoSetQuestionnaireOrNull
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.BubbleChatQuestion
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Notification01
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.hugeicons.stroke.Tools
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.tools.NowToolNames
import me.rerere.rikkahub.data.ai.tools.QuestionnaireToolNames
import me.rerere.rikkahub.data.ai.tools.grantTarget
import me.rerere.rikkahub.data.ai.tools.local.ASK_USER_TOOL_NAME
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.message.tools.DefaultToolPreview
import me.rerere.rikkahub.ui.components.message.tools.ToolUIContext
import me.rerere.rikkahub.ui.components.message.tools.ToolUIRegistry
import me.rerere.rikkahub.ui.components.richtext.ZoomableAsyncImage
import me.rerere.rikkahub.ui.components.ui.ChainOfThoughtScope
import me.rerere.rikkahub.ui.modifier.shimmer
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.ui.components.DotLoading

@Composable
private fun ToolPhase.color(): Color =
    when (this) {
        ToolPhase.Failed,
        ToolPhase.Denied -> MaterialTheme.colorScheme.error
        ToolPhase.Pending,
        ToolPhase.Running,
        ToolPhase.Preparing,
        ToolPhase.NeedsReview -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

@Composable
private fun ToolSpinner() {
    val env = Infoset.env
    if (env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active) {
        Icon(HugeIcons.Tools, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
    } else DotLoading(size = 10.dp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolCaption(
    line: ToolLine,
    tool: UIMessagePart.Tool? = null,
    title: String = line.name,
    group: ToolGroup? = null,
    compactReceipt: Boolean = false,
) {
    val ink = line.phase.color()
    if (compactReceipt) {
        // Keep status and measured duration readable when a larger font needs a second line.
        FlowRow(Modifier.testTag("chat.tool." + line.phase.name),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, Modifier.alignByBaseline(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(line.status, Modifier.alignByBaseline(), style = MaterialTheme.typography.labelSmall, color = ink)
            if (tool != null) {
                val elapsed = rememberToolDuration(tool, line.phase == ToolPhase.Running)
                if (elapsed != null && elapsed >= Duration.ZERO) Text(
                    elapsed.toString(DurationUnit.SECONDS, 1), Modifier.alignByBaseline(), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }
    val compact = LocalDensity.current.fontScale > 1.25f
    val suffix =
        if (group != null) {
            if (group.failures > 0) "${group.count} 次 · ${group.failures} 失败"
            else "${group.count} 次"
        } else ""
    val warning = group != null && group.failures > 0
    Row(
        Modifier.fillMaxWidth().testTag("chat.tool." + line.phase.name),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            title,
            Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (group != null)
            Text(
                suffix,
                maxLines = 1,
                style = MaterialTheme.typography.labelSmall,
                color =
                    if (warning) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        if (!warning || line.phase.active) {
            Text(
                line.status,
                maxLines = 1,
                style = MaterialTheme.typography.labelSmall,
                color = ink,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (tool != null && !compact && (group == null || line.phase.active && !warning)) {
            val elapsed = rememberToolDuration(tool, line.phase == ToolPhase.Running)
            if (elapsed != null && elapsed >= Duration.ZERO) {
                Text(
                    elapsed.toString(DurationUnit.SECONDS, 1),
                    maxLines = 1,
                    style =
                        MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun ToolGroupHeader(calls: List<ThinkingStep>, live: Boolean) {
    val lines =
        calls.map { step ->
            remember(step, live) {
                when (step) {
                    is ThinkingStep.ToolStep -> step.tool.toolLine(live)
                    is ThinkingStep.ServerToolStep -> step.tool.toolLine(live)
                    else -> error("Expected a tool step")
                }
            }
        }
    val group = toolGroup(lines) ?: return
    val call = (calls[group.focus] as? ThinkingStep.ToolStep)?.tool
    ToolCaption(lines[group.focus], call, group = group)
}

@Composable
fun ChainOfThoughtScope.ChatMessageServerToolStep(
    tool: UIMessagePart.ServerTool,
    live: Boolean = false,
    compactReceipt: Boolean = false,
) {
    val line = tool.toolLine(live)
    ChainOfThoughtStep(
        icon = {
            if (compactReceipt) OpenActionGlyph(ThinkingStep.ServerToolStep(tool), live)
            else if (line.phase.active) ToolSpinner()
            else
                Icon(
                    if (line.phase == ToolPhase.Failed) HugeIcons.Cancel01 else HugeIcons.Tools,
                    null,
                    Modifier.size(16.dp),
                    tint = line.phase.color(),
                )
        },
        label = { ToolCaption(line, compactReceipt = compactReceipt) },
        content =
            if (tool.input != null || tool.output != null) {
                {
                    // Server metadata can contain opaque provider credentials. Display provenance
                    // only.
                    Column {
                        Text("服务端 · " + tool.toolName, style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (tool.output != null) "已返回工具结果" else "未收到工具结果",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            } else null,
    )
}

/** 发给模型的运行时通知，例如后台命令结束；展开后显示发给模型的原文 */
@Composable
fun ChainOfThoughtScope.ChatMessageNoticeStep(notice: UIMessagePart.Notice) {
    ChainOfThoughtStep(
        icon = {
            Icon(
                imageVector = HugeIcons.Notification01,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = LocalContentColor.current.copy(alpha = 0.7f),
            )
        },
        label = {
            Text(
                text = notice.title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        content = {
            Text(
                text = notice.text,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
fun ChainOfThoughtScope.ChatMessageToolStep(
    tool: UIMessagePart.Tool,
    sourceMessageId: String,
    loading: Boolean = false,
    assistant: Assistant? = null,
    onToolApproval: ((toolCallId: String, approved: Boolean, reason: String) -> Unit)? = null,
    onToolAnswer: ((toolCallId: String, answer: String) -> Unit)? = null,
    onQuestionnaireLongPress: (() -> Unit)? = null,
    compactReceipt: Boolean = false,
) {
    if (tool.isProtectedVaultInvocation()) {
        val safe = me.rerere.ai.core.safeVaultStatus(tool)
        val preparing =
            tool.toolName == DIRECTORY &&
                !tool.isExecuted &&
                !tool.isPending &&
                tool.startedAt == null
        ChainOfThoughtStep(
            icon = { Icon(HugeIcons.Tools, null) },
            label = { Text(if (preparing) if (loading) "准备工具目录" else "工具目录未完成" else safe) },
        )
        return
    }
    val display = remember(tool) { tool.forToolDisplay() }
    // ask_user 是交互式问答流程, 不走注册式渲染框架
    if (tool.toolName == ASK_USER_TOOL_NAME) {
        AskUserToolStep(
            tool = tool,
            loading = loading && !tool.isExecuted && !tool.isPending,
            onToolAnswer = onToolAnswer,
        )
        return
    }

    if (display.toolName == QuestionnaireToolNames.PRESENT && tool.isExecuted) {
        val cardGesture =
            if (onQuestionnaireLongPress == null) {
                Modifier
            } else {
                Modifier.combinedClickable(
                    onClick = {},
                    onLongClickLabel = "消息操作",
                    onLongClick = onQuestionnaireLongPress,
                )
            }
        val questionnaire =
            remember(tool) {
                tool.output
                    .filterIsInstance<UIMessagePart.Notice>()
                    .mapNotNull { it.infoSetQuestionnaireOrNull() }
                    .firstOrNull()
            }
        if (questionnaire != null) {
            ChatQuestionnaireCard(questionnaire = questionnaire, modifier = cardGesture)
            return
        }
        val draft =
            remember(tool) {
                tool.output
                    .filterIsInstance<UIMessagePart.Notice>()
                    .mapNotNull { it.infoSetQuestionnaireDraftOrNull() }
                    .firstOrNull()
            }
        if (draft != null) {
            ChatQuestionnaireDraftCard(questionnaire = draft, modifier = cardGesture)
            return
        }
    }

    val renderer = remember(display.toolName) { ToolUIRegistry.resolve(display.toolName) }
    val outputJson = remember(tool.output) { tool.resultJson() }
    val line = remember(tool, loading) { tool.toolLine(loading, outputJson) }
    val openMoment = LocalOpenChatMoment.current
    if (
        openMoment != null &&
            tool.isExecuted &&
            display.toolName in setOf(NowToolNames.POST, NowToolNames.INTERACT) &&
            line.phase in setOf(ToolPhase.Succeeded, ToolPhase.Returned)
    ) {
        val id =
            ((outputJson as? JsonObject)?.get("post_id") as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?.takeIf { it.isNotBlank() }
        androidx.compose.runtime.key(id) {
            ChatMomentResult(id) { post -> openMoment(post, sourceMessageId) }
        }
        return
    }
    // 输出不是 JSON (例如超长被截断后只剩文本预览) 时, 定制渲染器读不到任何字段, 详情改用默认渲染展示原文
    val outputUnparsable = tool.isExecuted && outputJson == null
    val context =
        remember(tool, loading, assistant) {
            ToolUIContext(
                tool = display,
                arguments = display.inputAsJson(),
                content = if (tool.isExecuted) outputJson ?: JsonObject(emptyMap()) else null,
                loading = line.phase.active,
                assistant = assistant,
            )
        }

    var showResult by remember { mutableStateOf(false) }
    var showDenyDialog by remember(tool.toolCallId, tool.isPending) { mutableStateOf(false) }
    var grantDialog by remember(tool.toolCallId, tool.isPending) { mutableStateOf(false) }
    val delegated = remember(tool.toolName, tool.input) { tool.delegatedExecution() }
    val grant =
        remember(tool.toolName, tool.input) {
            if (delegated != null) null else grantTarget(tool.toolName, tool.inputAsJson())
        }
    if (grantDialog && tool.isPending && grant != null && onToolApproval != null) {
        SoftwareAlertDialog(
            onDismissRequest = { grantDialog = false },
            title = { Text("允许这项操作") },
            text = {
                Column {
                    Text(grant.tool + " · " + grant.action)
                    Text("仅当前助手和项目 · " + grant.label)
                    listOf("仅本次" to "", "本会话" to "session", "始终允许" to "always").forEach {
                        (label, duration) ->
                        TextButton(
                            onClick = {
                                grantDialog = false
                                onToolApproval(tool.toolCallId, true, duration)
                            }
                        ) {
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { grantDialog = false }) { Text("返回") } },
        )
    }
    var expanded by remember(tool.toolCallId, tool.isPending) { mutableStateOf(tool.isPending) }
    val isPending = tool.isPending
    val isDenied = tool.approvalState is ToolApprovalState.Denied
    val images = tool.output.filterIsInstance<UIMessagePart.Image>()
    val childTools = tool.output.filterIsInstance<UIMessagePart.Tool>()
    val effectiveLoading =
        line.phase.active || loading && childTools.any { it.hasUnfinishedToolTree() }
    val hasExtraContent =
        remember(context, isDenied) {
            isDenied ||
                images.isNotEmpty() ||
                childTools.isNotEmpty() ||
                (line.phase != ToolPhase.Failed &&
                    runCatching { renderer.hasSummary(context) }.getOrDefault(false))
        }

    ControlledChainOfThoughtStep(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        icon = {
            if (compactReceipt) OpenActionGlyph(ThinkingStep.ToolStep(tool), loading)
            else if (effectiveLoading) ToolSpinner()
            else
                Icon(
                    when (line.phase) {
                        ToolPhase.Failed,
                        ToolPhase.Denied -> HugeIcons.Cancel01
                        ToolPhase.Succeeded -> HugeIcons.Tick01
                        else -> renderer.icon(context)
                    },
                    null,
                    Modifier.size(16.dp),
                    tint = line.phase.color(),
                )
        },
        label = {
            // Full paths, search text, typed text and commands belong to the opened detail only.
            val title =
                if (
                    compactReceipt || renderer.toolName.isBlank() ||
                        display.toolName in
                            setOf(
                                "workspace_shell",
                                "workspace_read_file",
                                "workspace_write_file",
                                "workspace_edit_file",
                                "phone_use",
                                "use_skill",
                                "search_web",
                                "scrape_web",
                                "text_to_speech",
                                "conversation_search",
                                "calendar_create",
                            )
                )
                    line.name
                else renderer.title(context)
            ToolCaption(line, tool, title, compactReceipt = compactReceipt)
        },
        extra =
            if (isPending && onToolApproval != null) {
                {
                    Column {
                        delegated?.let { (target, arguments) ->
                            Text("秘书 · 仅本次授权", style = MaterialTheme.typography.labelMedium)
                            Text(target, style = MaterialTheme.typography.bodySmall)
                            SelectionContainer {
                                Column(Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                                    Text(arguments.toString(), style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.testTag("chat.delegateExactArguments"))
                                }
                            }
                        }
                        ToolRequestButtons({ showDenyDialog = true }) {
                            if (grant != null) grantDialog = true
                            else onToolApproval(tool.toolCallId, true, "")
                        }
                    }
                }
            } else null,
        onClick = if (hasExtraContent) null else ({ showResult = true }),
        content =
            if (hasExtraContent) {
                {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = { showResult = true },
                            modifier = Modifier.testTag("chat.toolDetails"),
                        ) {
                            Text(stringResource(R.string.chat_message_tool_call_title))
                        }
                        if (line.phase != ToolPhase.Failed) renderer.Summary(context)
                        if (childTools.isNotEmpty()) {
                            NestedToolTree(childTools, loading)
                        }
                        if (images.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.wrapContentWidth(),
                            ) {
                                items(images) { image ->
                                    ZoomableAsyncImage(
                                        model = image.url,
                                        contentDescription = null,
                                        modifier = Modifier.height(64.dp).wrapContentWidth(),
                                    )
                                }
                            }
                        }
                        if (isDenied) {
                            val reason = (tool.approvalState as ToolApprovalState.Denied).reason
                            Text(
                                text =
                                    stringResource(R.string.chat_message_tool_denied) +
                                        if (reason.isNotBlank()) ": $reason" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            } else {
                null
            },
    )

    if (showDenyDialog && isPending && onToolApproval != null) {
        ToolDenyReasonDialog(
            onDismiss = { showDenyDialog = false },
            onConfirm = { reason ->
                showDenyDialog = false
                onToolApproval(tool.toolCallId, false, reason)
            },
        )
    }

    if (showResult) {
        ModalBottomSheet(
            sheetState =
                rememberBottomSheetState(
                    initialValue = SheetValue.Hidden,
                    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
                ),
            onDismissRequest = { showResult = false },
            content = {
                if (
                    (outputUnparsable || line.phase == ToolPhase.Failed) &&
                        renderer.revealRawArgumentsOnUnparsableOutput
                ) {
                    DefaultToolPreview(context = context)
                } else {
                    renderer.Preview(context = context, onDismissRequest = { showResult = false })
                }
            },
        )
    }
}

@Composable
private fun ToolRequestButtons(deny: () -> Unit, allow: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        FilledTonalIconButton(onClick = deny, modifier = Modifier.size(38.dp)) {
            Icon(
                HugeIcons.Cancel01,
                stringResource(R.string.chat_message_tool_deny),
                Modifier.size(16.dp),
            )
        }
        FilledTonalIconButton(onClick = allow, modifier = Modifier.size(38.dp)) {
            Icon(
                HugeIcons.Tick01,
                stringResource(R.string.chat_message_tool_approve),
                Modifier.size(16.dp),
            )
        }
    }
}

private fun UIMessagePart.Tool.hasUnfinishedToolTree(): Boolean {
    if (
        !isExecuted &&
            approvalState !is ToolApprovalState.Denied &&
            approvalState !is ToolApprovalState.Answered
    ) {
        return true
    }
    return output.filterIsInstance<UIMessagePart.Tool>().any { it.hasUnfinishedToolTree() }
}

@Composable
private fun NestedToolTree(tools: List<UIMessagePart.Tool>, live: Boolean, depth: Int = 0) {
    if (depth >= MAX_NESTED_TOOL_DEPTH) {
        Text(
            text = "… 更深的子步骤已折叠",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(start = (depth * 12).dp),
    ) {
        tools.forEach { child ->
            val line = remember(child, live) { child.toolLine(live) }
            Text(
                text =
                    if (child.isProtectedVaultInvocation()) me.rerere.ai.core.safeVaultStatus(child)
                    else "↳ ${line.name} · ${line.status}",
                style = MaterialTheme.typography.labelSmall,
                color = line.phase.color(),
            )
            val grandchildren = child.output.filterIsInstance<UIMessagePart.Tool>()
            if (grandchildren.isNotEmpty()) {
                NestedToolTree(grandchildren, live, depth + 1)
            }
        }
    }
}

private const val MAX_NESTED_TOOL_DEPTH = 12

/** 工具执行耗时；执行中随时间刷新，没有计时（拒绝、问答、旧消息）时为 null */
@Composable
private fun rememberToolDuration(tool: UIMessagePart.Tool, loading: Boolean): Duration? {
    val startedAt = tool.startedAt
    val finishedAt = tool.finishedAt
    val running = loading && startedAt != null && finishedAt == null
    val now by
        produceState(Clock.System.now(), running, startedAt) {
            while (running) {
                value = Clock.System.now()
                delay(500)
            }
        }
    return when {
        startedAt == null -> null
        finishedAt != null -> finishedAt - startedAt
        running -> now - startedAt
        else -> null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChainOfThoughtScope.AskUserToolStep(
    tool: UIMessagePart.Tool,
    loading: Boolean,
    onToolAnswer: ((toolCallId: String, answer: String) -> Unit)?,
) {
    val isPending = tool.isPending
    val isAnswered = tool.approvalState is ToolApprovalState.Answered
    val arguments = tool.inputAsJson()

    // Parse questions from arguments
    val questions = remember(arguments) {
        runCatching {
            arguments.jsonObject["questions"]?.jsonArray?.map { q ->
                val obj = q.jsonObject
                AskUserQuestion(
                    id = obj["id"]?.jsonPrimitive?.contentOrNull ?: "",
                    question = obj["question"]?.jsonPrimitive?.contentOrNull ?: "",
                    options = obj["options"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList(),
                    selectionType = obj["selection_type"]?.jsonPrimitive?.contentOrNull ?: "text"
                )
            } ?: emptyList()
        }.getOrElse { emptyList() }
    }

    // Track answers for text/single questions
    val answers = remember { mutableStateMapOf<String, String>() }
    // Track selected options for multi questions
    val multiAnswers = remember { mutableStateMapOf<String, Set<String>>() }

    val firstQuestion = questions.firstOrNull()?.question ?: "..."

    var expanded by remember { mutableStateOf(true) }

    ControlledChainOfThoughtStep(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        icon = {
            if (loading) {
                ToolSpinner()
            } else {
                Icon(
                    imageVector = HugeIcons.BubbleChatQuestion,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = LocalContentColor.current.copy(alpha = 0.7f)
                )
            }
        },
        label = {
            Text(
                text = if (questions.size <= 1) {
                    firstQuestion
                } else {
                    stringResource(
                        R.string.chat_message_tool_ask_questions,
                        questions.size
                    )
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.shimmer(isLoading = loading),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        content = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                questions.forEach { q ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = q.question,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        if (isPending && onToolAnswer != null) {
                            if (q.options.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    q.options.forEach { option ->
                                        val selectedOptions = multiAnswers[q.id] ?: emptySet()
                                        FilterChip(
                                            selected = if (q.selectionType == "multi") {
                                                option in selectedOptions
                                            } else {
                                                answers[q.id] == option
                                            },
                                            onClick = {
                                                if (q.selectionType == "multi") {
                                                    multiAnswers[q.id] = if (option in selectedOptions) {
                                                        selectedOptions - option
                                                    } else {
                                                        selectedOptions + option
                                                    }
                                                } else {
                                                    answers[q.id] = option
                                                }
                                            },
                                            label = {
                                                Text(
                                                    text = option,
                                                    style = MaterialTheme.typography.labelSmall,
                                                )
                                            },
                                        )
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = answers[q.id] ?: "",
                                onValueChange = { answers[q.id] = it },
                                modifier = Modifier.fillMaxWidth(),
                                textStyle = MaterialTheme.typography.bodySmall,
                                singleLine = false,
                                minLines = 1,
                                maxLines = 3,
                            )
                        } else if (isAnswered) {
                            // Show the user's answer
                            val answeredState = tool.approvalState as ToolApprovalState.Answered
                            val answerJson = runCatching {
                                JsonInstant.parseToJsonElement(answeredState.answer)
                            }.getOrNull()
                            val answerText = answerJson?.jsonObject?.get("answers")
                                ?.jsonObject?.get(q.id)?.jsonPrimitive?.contentOrNull
                                ?: answeredState.answer
                            Text(
                                text = answerText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                // Submit button
                if (isPending && onToolAnswer != null) {
                    FilledTonalButton(
                        onClick = {
                            val answerPayload = buildJsonObject {
                                put("answers", buildJsonObject {
                                    questions.forEach { q ->
                                        when (q.selectionType) {
                                            "multi" -> put(q.id, JsonPrimitive(
                                                (multiAnswers[q.id].orEmpty().toList() +
                                                    listOfNotNull(answers[q.id]?.takeIf { it.isNotBlank() }))
                                                    .joinToString(", ")
                                            ))
                                            else -> put(q.id, JsonPrimitive(answers[q.id] ?: ""))
                                        }
                                    }
                                })
                            }
                            onToolAnswer(tool.toolCallId, answerPayload.toString())
                        },
                        enabled = questions.all { q ->
                            when (q.selectionType) {
                                "multi" -> !multiAnswers[q.id].isNullOrEmpty() || !answers[q.id].isNullOrBlank()
                                else -> !answers[q.id].isNullOrBlank()
                            }
                        },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Icon(
                            imageVector = HugeIcons.Tick01,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.chat_message_tool_submit),
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }
        },
    )
}

private data class AskUserQuestion(
    val id: String,
    val question: String,
    val options: List<String>,
    val selectionType: String = "text", // "text" | "single" | "multi"
)

@Composable
private fun ToolDenyReasonDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var reason by remember { mutableStateOf("") }

    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.chat_message_tool_deny_dialog_title))
        },
        text = {
            OutlinedTextField(
                value = reason,
                onValueChange = { reason = it },
                label = { Text(stringResource(R.string.chat_message_tool_deny_dialog_hint)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                minLines = 2,
                maxLines = 4
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(reason) }) {
                Text(stringResource(R.string.chat_message_tool_deny))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}
