package me.rerere.rikkahub.ui.components.message

import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.components.ai.inkBounds
import me.rerere.rikkahub.ui.components.ai.rememberInkSource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.fastAll
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastForEachIndexed
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.pages.chat.LocalRequestFocus
import me.rerere.rikkahub.ui.pages.chat.RequestMarker
import me.rerere.ai.ui.derivedMessageSegments
import me.rerere.ai.ui.hasFramedMarkdown
import me.rerere.ai.ui.isSticker
import me.rerere.ai.ui.partIdAt
import me.rerere.ai.ui.partIndexOf
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.MusicNote03
import me.rerere.hugeicons.stroke.Video01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.archive.normalizeChatGptDisplayArtifacts
import me.rerere.rikkahub.data.archive.normalizeGitHubArchiveMarkdownEnvelope
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.MessageReaction
import me.rerere.rikkahub.data.model.replaceRegexes
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.runtime.RuntimeFactStore
import me.rerere.rikkahub.data.runtime.RuntimeTaskDetail
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.ui.components.ai.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.components.intelligent.InlineAnswer
import me.rerere.rikkahub.ui.components.richtext.FoldableMessageText
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.richtext.ZoomableAsyncImage
import me.rerere.rikkahub.ui.components.ui.ChainOfThought
import me.rerere.rikkahub.ui.components.ui.Favicon
import me.rerere.rikkahub.ui.components.ui.FaviconRow
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalWorkspaceId
import me.rerere.rikkahub.ui.modifier.shimmer
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.replyWake
import me.rerere.rikkahub.ui.theme.LocalChatFontFamily
import me.rerere.rikkahub.ui.theme.rememberChatFontFamily
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.urlDecode
import me.rerere.rikkahub.utils.writeClipboardText
import me.rerere.ui.charts.ChartCard
import me.rerere.ui.charts.ChartSpec
import java.util.Locale
import org.koin.compose.koinInject
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun ChatMessage(
    node: MessageNode,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    model: Model? = null,
    assistant: Assistant? = null,
    lastMessage: Boolean = false,
    onFork: (partId: kotlin.uuid.Uuid?) -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onCorrectText: (suspend (kotlin.uuid.Uuid, Int, UIMessagePart.Text, String) -> Boolean)? = null,
    onShare: (() -> Unit)?,
    onDelete: () -> Unit,
    onBubbleVisibility: ((String, Boolean) -> Unit)? = null,
    onReply: (partIndex: Int?, segmentIndex: Int?) -> Unit,
    onOpenReplyReference: (UIMessageAnnotation.ReplyReference) -> Unit,
    onUpdate: (MessageNode) -> Unit,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onToggleReaction: ((partId: kotlin.uuid.Uuid?, segment: Int?, emoji: String) -> Unit)? = null,
    onTapAssistant: (() -> Unit)? = null,
    onTranslate: ((UIMessage, Locale) -> Unit)? = null,
    onClearTranslation: (UIMessage) -> Unit = {},
    onToolApproval: ((toolCallId: String, approved: Boolean, reason: String) -> Unit)? = null,
    onToolAnswer: ((toolCallId: String, answer: String) -> Unit)? = null,
    readOnly: Boolean = false,
    highlighted: Boolean = false,
    activeCalls: List<String> = emptyList(),
) {
    val source = node.currentMessage
    val selectedFocus = LocalRequestFocus.current?.takeIf {
        it.target.node == node.id && it.target.message == source.id &&
            (node.sourceConversationId == null || it.target.conversation == node.sourceConversationId)
    }
    val message = source
        .forOrdinaryChat(keepPendingApproval = true)
        .normalizeGitHubArchiveMarkdownEnvelope()
        .normalizeChatGptDisplayArtifacts()
    if (message.isContextCheckpoint) {
        ChatMessageContextCheckpoint(
            readOnly = readOnly,
            message = message,
            onEdit = onEdit,
            onDelete = onDelete,
            onMultiSelect = onShare ?: {},
            modifier = modifier,
        )
        return
    }
    // 助手消息在第一个 token 之前也可能只有 Notice，那时要走下面的流程才有加载状态和操作栏
    if (message.role == MessageRole.USER && message.isNoticeOnly) {
        ChatMessageNotices(
            message = message,
            // 回复失败时这是最后一个节点，没有助手消息可以点重新生成
            onRetry = onRegenerate.takeIf { lastMessage && !loading },
            onDelete = onDelete,
            onMultiSelect = onShare ?: {},
            modifier = modifier,
        )
        return
    }
    val settings = LocalSettings.current.displaySetting
    val chatFontFamily = LocalChatFontFamily.current ?: rememberChatFontFamily(settings)
    val textStyle = LocalTextStyle.current.copy(
        fontSize = LocalTextStyle.current.fontSize * settings.fontSizeRatio,
        lineHeight = LocalTextStyle.current.lineHeight * settings.fontSizeRatio,
        fontFamily = chatFontFamily
    )
    var actionTarget by remember(message.id, settings.assistantMessageBreakMode, settings.messageBreakMaxSegments) {
        mutableStateOf<MessageBubbleTarget?>(null)
    }
    var previewTarget by remember(message.id) { mutableStateOf<MessageBubbleTarget?>(null) }
    var previewUsage by remember(message.id) { mutableStateOf(false) }
    var directEditTarget by remember(message.id) { mutableStateOf<MessageBubbleTarget?>(null) }

    // One durable receipt snapshot per message/task. Previously the usage line and its
    // modal independently fetched the same task. A detail composition could keep the
    // message-only fallback while the line already showed actual persisted attempts.
    // Keep the read in the owning chat item, not the separately composed sheet.
    val runtimeFacts = koinInject<RuntimeFactStore>()
    val taskId = message.runtimeTaskId
    var runtimeDetail by remember(message.id, taskId) { mutableStateOf<RuntimeTaskDetail?>(null) }
    var runtimeDetailLoaded by remember(message.id, taskId) { mutableStateOf(false) }
    val readRuntimeDetail = settings.showTokenUsage || previewTarget != null || directEditTarget != null
    LaunchedEffect(message.id, taskId, readRuntimeDetail, message.modelCalls, message.finishedAt, message.usage) {
        if (readRuntimeDetail && taskId != null) {
            runtimeDetail = runtimeFacts.taskDetail(taskId)?.takeIf { it.taskId == taskId }
            runtimeDetailLoaded = true
        }
    }
    // Read the shared state at the owner level so both recipients receive the new
    // immutable snapshot when it changes, even across the modal composition boundary.
    val sharedRuntimeDetail = runtimeDetail
    val sharedRuntimeDetailLoaded = runtimeDetailLoaded

    var reactionTarget by remember(message.id) { mutableStateOf<MessageBubbleTarget?>(null) }
    var showTranslateDialog by remember { mutableStateOf(false) }
    // A translation covers the complete message. Never reveal text behind a hidden segment.
    val translation = message.translation?.takeIf {
        it.isNotBlank() && message.hiddenSegments.isEmpty() && message.parts.any { part -> part is UIMessagePart.Text }
    }
    val pending = if (translation != null && (translation == stringResource(R.string.translating) ||
        translation == stringResource(R.string.runtime_status_waiting_permission) ||
        translation == stringResource(R.string.runtime_status_waiting_model))
    ) translation else null
    val translationView = rememberTranslationView(message.id.toString(), translation, pending)
    val shownTranslation = translationView.displayed
    val context = LocalContext.current
    val contact = remember(message.id) { OrbitContact() }
    val inlineActions = LocalSoftwareSurface.current && !readOnly && LocalOrbitHost.current != null
    var removing by remember(message.id, settings.assistantMessageBreakMode, settings.messageBreakMaxSegments) {
        mutableStateOf<Pair<MessageBubbleTarget, String?>?>(null)
    }
    removing?.let { (selection, originalKey) ->
        val current = message.segmentForBubbleTarget(
            selection.copy(streaming = loading),
            settings.assistantMessageBreakMode,
            settings.messageBreakMaxSegments,
        )
        val stable = !loading && onBubbleVisibility != null && originalKey != null &&
            current?.visibilityKey(message) == originalKey
        me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("选中的气泡") },
            text = {
                Text(when {
                    loading -> "这条回复还在生成，结束后可以单独隐藏。"
                    !stable -> "这段文字已经变化，请重新选择气泡。"
                    else -> "只隐藏这一段，可在原位恢复。"
                })
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = stable,
                    onClick = {
                        if (stable && originalKey != null) onBubbleVisibility?.invoke(originalKey, true)
                        removing = null
                    },
                    modifier = Modifier.testTag("chat.hide.segment"),
                ) { Text("隐藏此气泡") }
            },
            dismissButton = {
                if (stable) {
                    androidx.compose.material3.TextButton({ removing = null; onDelete() }) { Text("管理整条回复") }
                } else {
                    androidx.compose.material3.TextButton({ removing = null }) { Text("返回") }
                }
            },
        )
    }
    val actionMenu: @Composable () -> Unit = {
        actionTarget?.let { target ->
            ChatMessageContextMenu(
                contact = contact,
                isFavorite = isFavorite,
                onCopy = {
                    context.writeClipboardText(
                        shownTranslation ?: message.textForBubbleTarget(
                            target = target,
                            mode = settings.assistantMessageBreakMode,
                            maxSegments = settings.messageBreakMaxSegments,
                        )
                    )
                },
                onToggleFavorite = onToggleFavorite,
                onRegenerate = onRegenerate,
                onReply = { onReply(target.partIndex, target.segmentIndex) },
                onReact = { reactionTarget = target },
                onMultiSelect = onShare,
                onTranslate = onTranslate?.let { { showTranslateDialog = true } },
                onEdit = {
                    if (!loading && onCorrectText != null &&
                        target.partIndex?.let(message.parts::getOrNull) is UIMessagePart.Text) {
                        directEditTarget = target
                    } else {
                        onEdit()
                    }
                },
                onDelete = {
                    if (target.segmentIndex != null) {
                        val part = message.segmentForBubbleTarget(
                            target, settings.assistantMessageBreakMode, settings.messageBreakMaxSegments,
                        )
                        removing = target to part?.visibilityKey(message)
                    } else onDelete()
                },
                onFork = { onFork(target.partIndex?.let(message::partIdAt)) },
                readOnly = readOnly,
                onDismissRequest = {
                    contact.active = false
                    contact.finger = null
                    actionTarget = null
                },
            )
        }
    }
    ChatMessageLayout(
        message = message,
        assistant = assistant,
        model = model,
        loading = loading,
        modifier = if (inlineActions) modifier.observeOrbit(contact) else modifier,
        onTapAssistant = onTapAssistant,
        translationButton = if (translation == null) null else {
            {
                TranslationButton(shownTranslation != null, pending, message.role) {
                    actionTarget = null
                    translationView.toggle()
                }
            }
        },
    ) {
        CompositionLocalProvider(
            LocalTextStyle provides textStyle,
            LocalBubbleHighlight provides highlighted,
            LocalRequestFocus provides selectedFocus,
            LocalWorkspaceId provides assistant?.workspaceId?.toString(),
        ) {
            SentMomentShares(message)
            message.annotations.filterIsInstance<UIMessageAnnotation.ReplyReference>().firstOrNull()?.let { reference ->
                ChatReplyReferenceBlock(reference = reference, onClick = { onOpenReplyReference(reference) })
            }
            if (message.hiddenSegments.isNotEmpty() && !readOnly) {
                androidx.compose.material3.TextButton({ onBubbleVisibility?.invoke("", false) }) {
                    Text("恢复隐藏气泡 · " + message.hiddenSegments.size)
                }
            }
            MessagePartsBlock(
                node = node,
                shownTranslation = shownTranslation,
                readOnly = readOnly,
                message = message,
                assistant = assistant,
                annotations = message.annotations,
                reactions = node.reactions.filter { it.messageId == message.id },
                onToggleReaction = onToggleReaction,
                loading = loading,
                model = model,
                onToolApproval = onToolApproval,
                onToolAnswer = onToolAnswer,
                activeCalls = if (lastMessage) activeCalls else emptyList(),
                menuTarget = actionTarget,
                menuContent = actionMenu,
                restore = { onBubbleVisibility?.invoke(it, false) },
                onBubbleLongPress = { target ->
                    if (inlineActions) contact.open()
                    actionTarget = target
                },
                onBubbleDoubleClick = { target -> previewUsage = false; previewTarget = target },
                onBubbleSwipeReply = { target -> onReply(target.partIndex, target.segmentIndex) },
            )

        }

        EditedFilesList(
            parts = message.parts,
            assistant = assistant,
        )

        ProvideTextStyle(textStyle) {
            ChatMessageNerdLine(message = message, runtimeDetail = sharedRuntimeDetail, onOpenUsage = {
                previewUsage = true
                previewTarget = MessageBubbleTarget()
            })
        }
    }
    reactionTarget?.let { target ->
        MessageReactionPicker(
            onSelect = { emoji ->
                onToggleReaction?.invoke(target.partIndex?.let(message::partIdAt), target.segmentIndex, emoji)
                reactionTarget = null
            },
            onDismissRequest = { reactionTarget = null },
        )
    }

    directEditTarget?.let { target ->
        ChatMessageCopySheet(
            message = message,
            target = target,
            onCorrectText = onCorrectText,
            editImmediately = true,
            runtimeDetail = sharedRuntimeDetail,
            runtimeDetailLoaded = sharedRuntimeDetailLoaded,
            onDismissRequest = { directEditTarget = null }
        )
    }
    previewTarget?.let { target ->
        ChatMessageCopySheet(
            message = if (shownTranslation == null) message else message.copy(
                parts = listOf(UIMessagePart.Text(shownTranslation)),
                translation = null,
            ),
            target = target,
            onCorrectText = onCorrectText.takeUnless { loading || shownTranslation != null },
            initiallyShowDetails = previewUsage,
            runtimeDetail = sharedRuntimeDetail,
            runtimeDetailLoaded = sharedRuntimeDetailLoaded,
            onDismissRequest = { previewTarget = null; previewUsage = false },
        )
    }

    if (showTranslateDialog && onTranslate != null) {
        LanguageSelectionDialog(
            onLanguageSelected = { language ->
                showTranslateDialog = false
                onTranslate(message, language)
            },
            onClearTranslation = {
                showTranslateDialog = false
                onClearTranslation(message)
            },
            onDismissRequest = { showTranslateDialog = false },
        )
    }
}

internal val quickReactionEmoji = listOf(
    "💙", "🥺", "😭", "😳", "🏳️",
    "😋", "😡", "☑️", "🚫",
)

@Composable
private fun MessageReactionRow(
    reactions: List<MessageReaction>,
    currentActorId: String,
    onToggle: ((kotlin.uuid.Uuid?, Int?, String) -> Unit)?,
) {
    if (reactions.isEmpty()) return
    val groups = reactions.groupBy { Triple(it.partId, it.segmentIndex, it.emoji) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        groups.forEach { (key, values) ->
            val selected = values.any { it.actorId == currentActorId }
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(enabled = onToggle != null) { onToggle?.invoke(key.first, key.second, key.third) },
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(999.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (selected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = .45f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f)
                    },
                ),
            ) {
                Text(
                    text = if (values.size > 1) "${key.third} ${values.size}" else key.third,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun ReactionCorner(
    reactions: List<MessageReaction>,
    role: MessageRole,
    onToggle: ((kotlin.uuid.Uuid?, Int?, String) -> Unit)?,
    content: @Composable () -> Unit,
) {
    if (reactions.isEmpty()) {
        content()
        return
    }
    Column(
        horizontalAlignment = if (role == MessageRole.USER) Alignment.Start else Alignment.End,
        verticalArrangement = Arrangement.spacedBy((-4).dp)
    ) {
        Box(Modifier.padding(start = if (role ==
            MessageRole.USER) {
            24.dp
        } else {
            0.dp
        }).zIndex(1f)) { MessageReactionRow(reactions, INFOSET_USER_ACTOR_ID, onToggle) }
        content()
    }
}

@Composable
private fun MessageReactionPicker(
    onSelect: (String) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var allEmoji by rememberSaveable { mutableStateOf(false) }
    val software = LocalSoftwareSurface.current
    val infoset = Infoset.palette
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 320.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = if (software) infoset.sheet else MaterialTheme.colorScheme.surfaceContainerHigh,
            border = if (software) androidx.compose.foundation.BorderStroke(1.dp, infoset.line2) else null,
            tonalElevation = if (software) 0.dp else 8.dp,
        ) {
            if (allEmoji) {
                me.rerere.rikkahub.ui.components.ui.EmojiPicker(onEmojiSelected = { onSelect(it.emoji) })
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    maxItemsInEachRow = 5,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    quickReactionEmoji.forEach { emoji ->
                        Surface(
                            onClick = { onSelect(emoji) },
                            modifier = Modifier.weight(1f).height(52.dp),
                            shape = if (LocalSoftwareSurface.current) {
                                MaterialTheme.shapes.small
                            } else {
                                RoundedCornerShape(
                                    18.dp
                                )
                            },
                            color = if (software) infoset.paper else MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = if (software) {
                                androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    infoset.lineFaint
                                )
                            } else {
                                null
                            },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(emoji, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                    Surface(
                        onClick = { allEmoji = true },
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = if (LocalSoftwareSurface.current) {
                            MaterialTheme.shapes.small
                        } else {
                            RoundedCornerShape(
                                18.dp
                            )
                        },
                        color = if (software) infoset.paper else MaterialTheme.colorScheme.surfaceContainerHighest,
                        border = androidx.compose.foundation.BorderStroke(
                            1.5.dp,
                            if (software) infoset.accent else MaterialTheme.colorScheme.primary,
                        ),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = HugeIcons.Add01,
                                contentDescription = "更多表情",
                                tint = if (software) infoset.accent else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// 思考链折叠时默认保留的尾部步骤数
private const val COLLAPSED_VISIBLE_STEPS = 2

@OptIn(FlowPreview::class)
@Composable
private fun MessagePartsBlock(
    node: MessageNode,
    shownTranslation: String?,
    readOnly: Boolean,
    message: UIMessage,
    assistant: Assistant?,
    model: Model?,
    annotations: List<UIMessageAnnotation>,
    reactions: List<MessageReaction>,
    onToggleReaction: ((kotlin.uuid.Uuid?, Int?, String) -> Unit)?,
    loading: Boolean,
    onToolApproval: ((toolCallId: String, approved: Boolean, reason: String) -> Unit)? = null,
    onToolAnswer: ((toolCallId: String, answer: String) -> Unit)? = null,
    activeCalls: List<String>,
    menuTarget: MessageBubbleTarget?,
    menuContent: @Composable () -> Unit,
    restore: (String) -> Unit,
    onBubbleLongPress: ((MessageBubbleTarget) -> Unit)?,
    onBubbleDoubleClick: ((MessageBubbleTarget) -> Unit)?,
    onBubbleSwipeReply: ((MessageBubbleTarget) -> Unit)?,
) {
    val role = message.role
    val parts = message.parts
    val requestFocus = LocalRequestFocus.current
    val requestPart = requestFocus?.target?.part?.let(message::partIndexOf)
    val context = LocalContext.current
    // 消息输出HapticFeedback
    val hapticFeedback = LocalHapticFeedback.current
    val settings = LocalSettings.current
    val partsState by rememberUpdatedState(parts)
    val forkAnchor = LocalForkBubble.current
    val forkPart = remember(parts, forkAnchor) {
        if (forkAnchor ==
            null) {
            -1
        } else {
            parts.indexOfLast {
                it is UIMessagePart.Text &&
                    (forkAnchor.partId == null || it.partId == forkAnchor.partId)
            }
        }
    }
    val messageSegments = remember(
        message.id,
        parts,
        loading,
        settings.displaySetting.assistantMessageBreakMode,
        settings.displaySetting.messageBreakMaxSegments,
    ) {
        message.derivedMessageSegments(
            mode = settings.displaySetting.assistantMessageBreakMode,
            streaming = loading,
            maxSegments = settings.displaySetting.messageBreakMaxSegments,
        )
    }

    val hiddenKeys = remember(messageSegments, message.hiddenSegments, parts) {
        message.hiddenBubbleKeys(messageSegments)
    }
    val firstTextIndex = parts.indexOfFirst { it is UIMessagePart.Text && it.text.isNotBlank() }
        .takeIf { it >= 0 } ?: parts.indexOfFirst { it is UIMessagePart.Text }
    val byTextPart = reactions.groupBy { reaction ->
        parts.indices.firstOrNull { parts[it] is UIMessagePart.Text && message.partIdAt(it) == reaction.partId }
            ?: firstTextIndex
    }
    if (shownTranslation == null) byTextPart[-1]?.let { MessageReactionRow(it, INFOSET_USER_ACTOR_ID, onToggleReaction) }

    val handleClickCitation: (String) -> Unit = remember {
        { citationId ->
            var selectedUrl: String? = null
            for (part in partsState) {
                if (part !is UIMessagePart.Tool || part.toolName != "search_web" || !part.isExecuted) continue
                val output = part.output.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                val items = runCatching { JsonInstant.parseToJsonElement(output).jsonObject["items"]?.jsonArray }
                    .getOrNull() ?: continue
                for (item in items) {
                    val entry = item as? kotlinx.serialization.json.JsonObject ?: continue
                    if ((entry["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content != citationId) continue
                    selectedUrl = (entry["url"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: continue
                    break
                }
                if (selectedUrl != null) break
            }
            selectedUrl?.let { context.openUrl(it) }
            Unit
        }
    }
    val generationHaptics = loading && settings.displaySetting.enableMessageGenerationHapticEffect
    LaunchedEffect(message.id, generationHaptics) {
        if (!generationHaptics) return@LaunchedEffect
        snapshotFlow { partsState }
            .debounce(50.milliseconds)
            .collect { parts ->
                if (parts.isNotEmpty()) {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                }
            }
    }

    // Parts retain provider order. Foldable runs attach to their next text part;
    // unfinished runs and interactive approvals stay at their actual position.
    val hideThinking = settings.displaySetting.hideThinkingProcess
    val groupedParts = remember(parts, hideThinking) { parts.groupMessageParts(hideThinking) }
    val badgeTargets = remember(groupedParts, shownTranslation) {
        chronologicalBadgeTargets(groupedParts).filterValues { shownTranslation == null || it == firstTextIndex }
    }
    val renderThinking: @Composable (MessagePartBlock.ThinkingBlock) -> Unit = { block ->
                if (block.steps.isNotEmpty()) {
                    val isReasoningOnlyBlock = block.steps.fastAll { it is ThinkingStep.ReasoningStep }
                    // Interactive cards and approvals remain mounted outside any group fold.
                    val foldable = remember(block.steps) { block.steps.all { it.canFoldTool() } }
                    val calls = remember(block.steps) { block.steps.filter {
                        it is ThinkingStep.ToolStep || it is ThinkingStep.ServerToolStep
                    } }
                    val grouped = foldable && calls.size > 1
                    val collapsedVisibleCount = when {
                        grouped -> 0
                        !foldable || calls.isNotEmpty() -> block.steps.size
                        else -> COLLAPSED_VISIBLE_STEPS
                    }
                    val badges = remember(block.steps, loading) { groupChatActionBadges(block.steps, loading) }
                    val focused = requestPart?.let { partIndex ->
                        block.steps.any { it is ThinkingStep.ToolStep && parts[partIndex] == it.tool }
                    } == true
                    var detailsOpen by remember(block.steps.firstOrNull()?.let { step ->
                        when (step) {
                            is ThinkingStep.ReasoningStep -> step.reasoning.createdAt
                            is ThinkingStep.ToolStep -> step.tool.toolCallId
                            is ThinkingStep.ServerToolStep -> step.tool.toolCallId
                            else -> step
                        }
                    }) { mutableStateOf(false) }
                    val speechIds = remember(block.steps) {
                        block.steps.filterIsInstance<ThinkingStep.ToolStep>().mapNotNull { generatedSpeechId(it.tool) }
                    }
                    if (foldable || speechIds.isNotEmpty()) FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (foldable) CompactChatActionBadges(
                            badges = badges, expanded = detailsOpen || focused, onToggle = { detailsOpen = !detailsOpen },
                        )
                        speechIds.forEach { id -> key(id) { GeneratedSpeechEntry(id) } }
                    }
                    if (!foldable || detailsOpen || focused) ChainOfThought(
                        modifier = Modifier
                            .padding(end = if (LocalSoftwareSurface.current) OppositePortraitInset else 0.dp)
                            .then(if (foldable) Modifier.widthIn(max = 292.dp) else Modifier)
                            .testTag("chat.toolBlock"),
                        steps = block.steps,
                        collapsedVisibleCount = if (foldable) block.steps.size else collapsedVisibleCount,
                        foldedSummary = if (grouped && !foldable) {
                            { ToolGroupHeader(calls, loading) }
                        } else null,
                        collapsedAdaptiveWidth = isReasoningOnlyBlock,
                        cardColors = CardDefaults.cardColors(
                            containerColor = if (foldable) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                                alpha = settings.displaySetting.bubbleOpacity
                            ),
                        ),
                    ) { step ->
                        when (step) {
                            is ThinkingStep.ReasoningStep -> {
                                key(step.reasoning.createdAt) {
                                    ChatMessageReasoningStep(
                                        reasoning = step.reasoning,
                                        compactReceipt = foldable,
                                        live = loading,
                                        model = model,
                                        assistant = assistant,
                                        collapsedAdaptiveWidth = isReasoningOnlyBlock,
                                    )
                                }
                            }

                            is ThinkingStep.ToolStep -> {
                                key(message.id, step.tool.toolCallId, step.tool.partId) {
                                    if (requestFocus != null && requestPart != null && parts[requestPart] == step.tool) {
                                        RequestMarker(requestFocus)
                                    }
                                    if (step.tool.isPending && step.tool.toolCallId !in activeCalls) {
                                        ChainOfThoughtStep(label = { Text(step.tool.displayName() + " · 请求已失效") })
                                    } else {
                                        ChatMessageToolStep(
                                            tool = step.tool,
                                            compactReceipt = foldable,
                                            sourceMessageId = message.id.toString(),
                                            onQuestionnaireLongPress = {
                                                val partIndex = parts.indexOf(step.tool)
                                                if (partIndex >= 0) {
                                                    onBubbleLongPress?.invoke(MessageBubbleTarget(partIndex))
                                                }
                                            },
                                            loading = loading,
                                            assistant = assistant,
                                            onToolApproval = onToolApproval,
                                            onToolAnswer = onToolAnswer,
                                        )
                                        if (menuTarget != null && menuTarget.partIndex == parts.indexOf(step.tool)) {
                                            menuContent()
                                        }
                                    }
                                }
                            }

                            is ThinkingStep.ServerToolStep -> {
                                key(message.id, step.tool.toolCallId, step.tool.partId) {
                                    ChatMessageServerToolStep(tool = step.tool, live = loading, compactReceipt = foldable)
                                }
                            }

                            is ThinkingStep.NoticeStep -> ChatMessageNoticeStep(notice = step.notice)
                        }
                    }
                }
    }
    groupedParts.fastForEachIndexed { blockIndex, block ->
        when (block) {
            is MessagePartBlock.ThinkingBlock -> if (blockIndex !in badgeTargets) renderThinking(block)

            is MessagePartBlock.ChartBlock -> key(block.index) {
                val spec = remember(block.tool.input) { ChartSpec.fromJson(block.tool.inputAsJson()) }
                spec?.let { ChartCard(spec = it) }
            }

            is MessagePartBlock.ContentBlock -> key(block.index) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = if (role == MessageRole.USER) Alignment.End else Alignment.Start) {
                    if (role == MessageRole.ASSISTANT && block.part is UIMessagePart.Text && !loading) {
                        val recallUses = message.passiveRecallUses.filter { use ->
                            val target = parts.indices.firstOrNull { index ->
                                index >= use.partStart && (parts[index] as? UIMessagePart.Text)?.text?.isNotBlank() == true
                            }
                            target == block.index
                        }
                        if (recallUses.isNotEmpty() && (shownTranslation == null || block.index == firstTextIndex)) {
                            PassiveRecallBadge(recallUses, assistant, node.sourceConversationId?.toString())
                        }
                    }
                    badgeTargets.entries.filter { it.value == block.index }.forEach { (actionIndex, _) ->
                        key(actionIndex) { renderThinking(groupedParts[actionIndex] as MessagePartBlock.ThinkingBlock) }
                    }
                if (requestFocus != null && requestPart == block.index) RequestMarker(requestFocus)
                when (val part = block.part) {
                    is UIMessagePart.Text -> {
                        if (shownTranslation != null && block.index == firstTextIndex) {
                            // The displayed translation belongs to the whole reply, never to a source segment.
                            val whole = MessageBubbleTarget()
                            val user = role == MessageRole.USER
                            val color = if (user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                            ReactionCorner(reactions, role, onToggleReaction) {
                                ChatMessageBubble(
                                    role = role,
                                    forkAnchor = forkPart >= 0,
                                    modifier = Modifier.testTag("chat.translation.body"),
                                    showBubble = (user || forkPart >= 0 || settings.displaySetting.showAssistantBubble) &&
                                        (!LocalSoftwareSurface.current || !hasFramedMarkdown(shownTranslation)),
                                    color = color.copy(alpha = settings.displaySetting.bubbleOpacity),
                                    onLongClick = onBubbleLongPress?.let { handler -> { handler(whole) } },
                                    onDoubleClick = onBubbleDoubleClick?.let { handler -> { handler(whole) } },
                                    onSwipeReply = onBubbleSwipeReply?.let { handler -> { handler(whole) } },
                                ) {
                                    ChatBubbleText(
                                        sourceId = message.id.toString() + "/translation",
                                        content = shownTranslation,
                                        onClickCitation = handleClickCitation,
                                    )
                                    if (menuTarget == whole) menuContent()
                                }
                            }
                        } else if (shownTranslation == null) {
                            val own = if (role == MessageRole.USER) {
                                messageSegments.firstOrNull { it.sourcePartIndex == block.index }
                            } else null
                            val bubbleTarget = MessageBubbleTarget(partIndex = block.index, segmentIndex = own?.index)
                            // 只有正在生成的最后一段文字可能停在没写完的语法上
                            val streamingText = loading && block.index == parts.lastIndex
                            // 时间线长按打开气泡菜单；双击详情中可选择和复制原文。
                            val ownKey = own?.let { hiddenKeys[it.index] }
                            if (ownKey != null) {
                                androidx.compose.material3.TextButton({ restore(ownKey) }) { Text("已隐藏 · 点击恢复") }
                            } else if (role == MessageRole.USER) {
                                ReactionCorner(byTextPart[block.index].orEmpty(), role, onToggleReaction) {
                                    ChatMessageBubble(
                                        role = role,
                                        forkAnchor = block.index == forkPart,
                                        showBubble = !LocalSoftwareSurface.current || !hasFramedMarkdown(part.text),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(
                                            alpha = settings.displaySetting.bubbleOpacity
                                        ),
                                        onLongClick = onBubbleLongPress?.let { handler -> { handler(bubbleTarget) } },
                                        onDoubleClick = onBubbleDoubleClick?.let { handler -> { handler(bubbleTarget) } },
                                        onSwipeReply = onBubbleSwipeReply?.let { handler -> { handler(bubbleTarget) } },
                                        sourcePartId = part.partId,
                                        modifier = Modifier
                                            .padding(start = if (LocalSoftwareSurface.current) 0.dp else 24.dp)
                                            .then(if (LocalBubbleMotion.current == null) Modifier.animateContentSize() else Modifier),
                                    ) {
                                        ChatBubbleText(
                                            sourceId = message.id.toString(),
                                            content = part.text.replaceRegexes(
                                                assistant = assistant,
                                                scope = AssistantAffectScope.USER,
                                                visual = true,
                                            ),
                                            onClickCitation = handleClickCitation
                                        )
                                        if (menuTarget == bubbleTarget) menuContent()
                                    }
                                }
                            } else {
                                val segments = messageSegments.filter { it.sourcePartIndex == block.index }
                                if (segments.isNotEmpty()) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(ChatBubbleGap),
                                        modifier = Modifier.semantics {
                                            collectionInfo = CollectionInfo(messageSegments.size.coerceAtLeast(1), 1)
                                        },
                                    ) {
                                        segments.fastForEach { segment ->
                                            val keyId = hiddenKeys[segment.index]
                                            if (keyId != null) {
                                                if (hiddenKeys[segment.index - 1] != keyId) {
                                                    androidx.compose.material3.TextButton({ restore(keyId) }) { Text("已隐藏 · 点击恢复") }
                                                }
                                            } else key(segment.id) {
                                                val segmentTarget = MessageBubbleTarget(
                                                    partIndex = block.index,
                                                    segmentIndex = segment.index,
                                                    streaming = loading,
                                                )
                                                ReactionCorner(byTextPart[block.index].orEmpty().filter { reaction ->
                                                    reaction.segmentIndex == segment.index ||
                                                        (segment == segments.first() &&
                                                            segments.none { it.index == reaction.segmentIndex })
                                                }, role, onToggleReaction) {
                                                    ChatMessageBubble(
                                                        role = role,
                                                        forkAnchor = block.index == forkPart && segment == segments.last(),
                                                        showBubble = (block.index == forkPart && segment == segments.last() ||
                                                            settings.displaySetting.showAssistantBubble) &&
                                                            (!LocalSoftwareSurface.current || !hasFramedMarkdown(segment.text)),
                                                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                                                            alpha = settings.displaySetting.bubbleOpacity
                                                        ),
                                                        onLongClick = onBubbleLongPress?.let { handler ->
                                                            {
                                                                handler(
                                                                    segmentTarget
                                                                )
                                                            }
                                                        },
                                                        onDoubleClick = onBubbleDoubleClick?.let { handler ->
                                                            {
                                                                handler(
                                                                    segmentTarget
                                                                )
                                                            }
                                                        },
                                                        onSwipeReply = onBubbleSwipeReply?.let { handler ->
                                                            {
                                                                handler(
                                                                    segmentTarget
                                                                )
                                                            }
                                                        },
                                                        arrivalMessage = message.id,
                                                        arrivalSegment = segment.index,
                                                        liveReply = loading,
                                                        modifier = Modifier.semantics {
                                                            collectionItemInfo = CollectionItemInfo(
                                                                rowIndex = segment.index,
                                                                rowSpan = 1,
                                                                columnIndex = 0,
                                                                columnSpan = 1,
                                                            )
                                                            stateDescription =
                                                                "第 ${segment.index + 1} 段，共 ${messageSegments.size} 段"
                                                        },
                                                    ) {
                                                        val live = streamingText && segment.index == messageSegments.lastIndex
                                                        InlineAnswer(node, message, block.index, segment.text, live, loading || readOnly) { prose, tail ->
                                                            ChatBubbleText(
                                                                sourceId = message.id.toString(),
                                                                content = prose.replaceRegexes(
                                                                    assistant = assistant,
                                                                    scope = AssistantAffectScope.ASSISTANT,
                                                                    visual = true,
                                                                ),
                                                                streaming = tail,
                                                                onClickCitation = handleClickCitation,
                                                            )
                                                        }
                                                        if (menuTarget != null && menuTarget.partIndex == block.index &&
                                                            menuTarget.segmentIndex == segment.index
                                                        ) {
                                                            menuContent()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    InlineAnswer(node, message, block.index, part.text, streamingText, loading || readOnly) { prose, tail ->
                                        ChatBubbleText(
                                            sourceId = message.id.toString(),
                                            content = prose.replaceRegexes(
                                                assistant = assistant,
                                                scope = AssistantAffectScope.ASSISTANT,
                                                visual = true,
                                            ),
                                            streaming = tail,
                                            onClickCitation = handleClickCitation,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is UIMessagePart.Video -> {
                        ChatMessageMediaTile(
                            icon = HugeIcons.Video01,
                            onClick = { context.openLocalFile(part.url) },
                        )
                    }

                    is UIMessagePart.Audio -> {
                        ChatMessageMediaTile(
                            icon = HugeIcons.MusicNote03,
                            onClick = { context.openLocalFile(part.url) },
                        )
                    }

                    is UIMessagePart.Image -> {
                        val isImageLoading =
                            part.url.isBlank() || part.url.matches(Regex("^data:image/[^;]*;base64,\\s*$"))
                        if (isImageLoading) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(MaterialTheme.shapes.large)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .shimmer(isLoading = true)
                            )
                        } else {
                            ZoomableAsyncImage(
                                model = part.url,
                                contentDescription = null,
                                modifier = if (part.isSticker()) {
                                    Modifier.heightIn(max = 132.dp).widthIn(max = 132.dp)
                                } else {
                                    Modifier.clip(MaterialTheme.shapes.large).height(72.dp)
                                }
                            )
                        }
                    }

                    is UIMessagePart.Document -> {
                        ChatMessageFileChip(
                            text = part.fileName,
                            onClick = { context.openLocalFile(part.url) },
                            icon = {
                                when (part.mime) {
                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> {
                                        Icon(
                                            painter = painterResource(R.drawable.docx),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    "application/pdf" -> {
                                        Icon(
                                            painter = painterResource(R.drawable.pdf),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    else -> {
                                        Icon(
                                            imageVector = HugeIcons.File02,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            },
                        )
                    }

                    else -> {
                        // Skip unknown part types (e.g., deprecated ToolCall, ToolResult, Search)
                    }
                }
                }
            }
        }
    }

    val arrivals = LocalBubbleMotion.current
    if (arrivals != null && loading && role == MessageRole.ASSISTANT &&
        messageSegments.isEmpty() && parts.all { it is UIMessagePart.Text || it is UIMessagePart.Reasoning }) {
        ReplySeed(
            arrivals,
            branchBubbleFill(role, settings.displaySetting.bubbleOpacity),
            Modifier.size(46.dp, 30.dp).semantics { contentDescription = "正在回复" },
        )
    }

    // Annotations (always rendered at the end)
    val citations = annotations.filterIsInstance<UIMessageAnnotation.UrlCitation>()
    if (citations.isNotEmpty()) {
        ChatMessageCitations(annotations = citations)
    }
}

internal val ChatBubbleGap = 10.dp
internal val ChatSpeakerGap = 14.dp
private val OppositePortraitInset = 34.dp
private val LocalBubbleHighlight = androidx.compose.runtime.compositionLocalOf { false }

// A single paragraph without markup can be measured and drawn by the same native Text layout.
private val plainChatLine = Regex("""[\p{L}\p{M}\p{N}\p{So} ，。！？、；：…（）～!?,]+(?:\.{2,})?""")

internal fun isPlainBubbleLine(content: String): Boolean =
    content.length in 1..128 && !content.first().isWhitespace() &&
        !content.last().isWhitespace() && !content.contains("  ") && plainChatLine.matches(content)

internal fun canDrawNativeBubble(content: String, streaming: Boolean): Boolean =
    isPlainBubbleLine(if (streaming && content.length <= 129) content.removeSuffix(" ") else content)

@Composable
internal fun ChatBubbleText(
    content: String,
    onClickCitation: (String) -> Unit,
    streaming: Boolean = false,
    style: androidx.compose.ui.text.TextStyle = LocalTextStyle.current,
    sourceId: String? = null,
) {
    val native = canDrawNativeBubble(content, streaming)
    val source = rememberInkSource(sourceId, native)
    // A single trailing space may be the latest token. Keep the same text layout until
    // real Markdown arrives, while still passing the unmodified text to the renderer.
    if (native) {
        Text(
            text = content,
            modifier = Modifier.padding(horizontal = 4.dp).inkBounds(source),
            style = style,
            onTextLayout = { source?.layout = it },
        )
    } else {
        val render: @Composable () -> Unit = {
            MarkdownBlock(content = content, modifier = Modifier.inkBounds(source), style = style,
                streaming = streaming, onClickCitation = onClickCitation)
        }
        // Fenced blocks own their header, fold control and full-source actions.
        if ("```" in content || "~~~" in content) render()
        else FoldableMessageText(content, sourceId, render)
    }
}

@Composable
internal fun ChatReplyReferenceBlock(
    reference: UIMessageAnnotation.ReplyReference,
    modifier: Modifier = Modifier,
    heading: String = reference.speakerSnapshot,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) = ChatReferenceBlock(heading, reference.previewSnapshot, modifier, onClick, trailing)

@Composable
internal fun ChatReferenceBlock(
    heading: String,
    preview: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 9.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(2.dp, 26.dp).background(accent.copy(alpha = .55f), shape))
        Column(Modifier.weight(1f, fill = trailing != null)) {
            Text(
                text = heading,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (trailing != null) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
    }
}

internal class ForkBubbleAnchor(val partId: kotlin.uuid.Uuid?)
internal val LocalForkBubble = androidx.compose.runtime.staticCompositionLocalOf<ForkBubbleAnchor?> { null }
internal val ForkLeft = VerticalAlignmentLine(::minOf)
internal val ForkRight = VerticalAlignmentLine(::maxOf)
internal val ForkTop = HorizontalAlignmentLine(::minOf)
internal val ForkBottom = HorizontalAlignmentLine(::maxOf)

// Alignment lines carry the resting bubble's bounds through its avatars, text and list padding.
private fun Modifier.markForkBubble() = layout { measurable, constraints ->
    val bubble = measurable.measure(constraints)
    layout(bubble.width, bubble.height, mapOf(
        ForkLeft to 0,
        ForkRight to bubble.width,
        ForkTop to 0,
        ForkBottom to bubble.height,
    )) { bubble.place(0, 0) }
}

@Composable
internal fun restingBubbleCorner() = if (LocalSoftwareSurface.current) 16.dp else 24.dp

@Composable
internal fun branchBubbleFill(role: MessageRole, opacity: Float): Color {
    val paper = LocalSoftwareSurface.current
    val color = if (role == MessageRole.USER) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    return color.copy(alpha = if (paper && role == MessageRole.USER) opacity * .72f else opacity)
}

internal val LocalBubbleBackdrop = staticCompositionLocalOf<HazeState?> { null }

// Shared by the settings sample and real bubbles. Limit optical passes to small surfaces.
// Long Markdown and history without a wallpaper keep the same highlights with no GPU layer.
@Composable
internal fun Modifier.liquidBubble(
    shape: RoundedCornerShape,
    fill: Color,
    outgoing: Boolean,
    recipe: me.rerere.rikkahub.data.datastore.GlassRecipe =
        LocalSettings.current.displaySetting.glassLab.resolve(GlassSurface.Message),
): Modifier {
    val colors = MaterialTheme.colorScheme
    val night = colors.surface.luminance() < .4f
    val accent = colors.primary
    val opacity = fill.alpha.coerceIn(0f, 1f)
    val backdrop = LocalBubbleBackdrop.current
    var compact by remember { mutableStateOf(false) }
    val base = if (backdrop != null) {
        val heightLimit = with(LocalDensity.current) { 320.dp.roundToPx() }
        val observed = onSizeChanged { compact = it.height in 1..heightLimit }
        if (compact) {
            observed.chatSurfaceGlass(
                backdrop,
                fill,
                shape,
                GlassSurface.Message,
                recipe.copy(tint = recipe.tint * opacity),
            )
        } else {
            observed
        }
    } else {
        this
    }
    val glint = recipe.light * if (night) .67f else 1f
    val rim = remember(glint, opacity, accent, outgoing) {
        Brush.linearGradient(
            0f to Color.White.copy(alpha = glint * opacity * if (outgoing) .68f else .93f),
            .30f to accent.copy(alpha = glint * .12f * opacity),
            .55f to Color.White.copy(alpha = glint * .065f * opacity),
            .86f to Color.White.copy(alpha = glint * .37f * opacity),
            1f to accent.copy(alpha = glint * .61f * opacity),
        )
    }
    val veil = if (backdrop != null && compact) {
        // The optical layer already applied the chosen tint.
        0f
    } else {
        (recipe.tint + if (night) .34f else .25f).coerceAtMost(.88f)
    }
    return base
        .background(fill.copy(alpha = opacity * veil))
        .drawWithCache {
            val height = size.height.coerceAtLeast(1f)
            val rimDepth = minOf(recipe.rim.dp.toPx(), height * .32f)
            val mist = Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (night) .12f else .24f),
                rimDepth / height to Color.White.copy(alpha = if (night) .016f else .034f),
                1f - rimDepth / height to accent.copy(alpha = .02f),
                1f to accent.copy(alpha = .12f),
            )
            val glow = Brush.radialGradient(
                listOf(Color(0xFF8EAFFF).copy(alpha = if (outgoing) .19f else .085f), Color.Transparent),
                center = Offset(if (outgoing) size.width else 0f, size.height),
                radius = minOf(88.dp.toPx(), size.width.coerceAtLeast(1f)),
            )
            onDrawBehind {
                drawRect(mist, alpha = opacity * recipe.light)
                drawRect(glow, alpha = opacity * recipe.light)
            }
        }
        .border(.72.dp, rim, shape)
}

private val BubbleCorner = 24.dp
private val BubbleTailCorner = 6.dp
private val BubblePressedCorner = 12.dp

internal fun chatBubbleMaxWidth(screenWidthDp: Int): androidx.compose.ui.unit.Dp =
    // 右/左边最多给对方头像留一口“呼吸宽度”，避免正文被过度挤成窄长条。
    (screenWidthDp.dp - 64.dp).coerceAtLeast(160.dp)

internal fun chatBubbleShape(role: MessageRole, corner: androidx.compose.ui.unit.Dp = BubbleCorner) = if (role ==
    MessageRole.USER) {
    RoundedCornerShape(topStart = corner, topEnd = BubbleTailCorner, bottomEnd = corner, bottomStart = corner)
} else {
    RoundedCornerShape(topStart = BubbleTailCorner, topEnd = corner, bottomEnd = corner, bottomStart = corner)
}

/**
 * 消息气泡：大圆角，靠头像一侧的顶角收紧；可点击时按下其余圆角也跟着收紧
 */
@Composable
internal fun ChatMessageBubble(
    role: MessageRole,
    forkAnchor: Boolean = false,
    color: Color,
    showBubble: Boolean = role == MessageRole.USER || forkAnchor ||
        LocalSettings.current.displaySetting.showAssistantBubble,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    onSwipeReply: (() -> Unit)? = null,
    highlighted: Boolean = LocalBubbleHighlight.current,
    sourcePartId: kotlin.uuid.Uuid? = null,
    arrivalMessage: kotlin.uuid.Uuid? = null,
    arrivalSegment: Int = 0,
    liveReply: Boolean = false,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressProgress by animatePressProgress(interactionSource)
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val haptic = LocalHapticFeedback.current
    val replyThresholdPx = with(density) {
        (configuration.screenWidthDp.dp / 4f).coerceIn(64.dp, 96.dp).toPx()
    }
    var horizontalDrag by remember { mutableFloatStateOf(0f) }
    var thresholdHapticSent by remember { mutableStateOf(false) }
    val paper = LocalSoftwareSurface.current
    val env = Infoset.env
    val quiet = env.reducedMotion || env.lowGpu || env.thermalSevere || systemReducedMotion()
    val pressure = if (quiet) 0f else pressProgress.coerceIn(0f, 1f)
    val corner = lerp(restingBubbleCorner(), BubblePressedCorner, pressure)
    val bubbleShape = chatBubbleShape(role, corner)
    val shape = if (showBubble) bubbleShape else RectangleShape
    val glass = showBubble && LocalSettings.current.displaySetting.liquidGlassBubbles
    val contentColor = if (paper) MaterialTheme.colorScheme.onSurface else contentColorFor(color)
    val fill = when {
        !showBubble -> Color.Transparent
        paper -> branchBubbleFill(role, color.alpha)
        else -> color
    }
    // The row already accounts for the speaker. Leave the opposite portrait (28 dp)
    // and its gap (6 dp) outside the painted bubble, including in a narrow split window.
    val opposite = if (paper) OppositePortraitInset else 0.dp
    val outgoing = role == MessageRole.USER
    val outline = MaterialTheme.colorScheme.outlineVariant
    val paint = remember(fill, outgoing, paper) {
        // Preserve the user's opacity across the entire bubble, including the reading side.
        val sheen = androidx.compose.ui.graphics.lerp(fill, Color.White, if (outgoing) .055f else .026f)
        Brush.verticalGradient(listOf(sheen.copy(alpha = fill.alpha), fill))
    }
    val edge = remember(outline, color.alpha, outgoing) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = color.alpha * if (outgoing) .34f else .22f),
                outline.copy(alpha = color.alpha * .30f),
                outline.copy(alpha = color.alpha * .38f),
            )
        )
    }
    val arrivals = if (paper && showBubble) LocalBubbleMotion.current else null
    val departing = rememberDeparture(arrivals, sourcePartId, fill, outline)
    val incoming = if (arrivalMessage != null) {
        Modifier.arrivingReply(arrivals, arrivalMessage, arrivalSegment, liveReply, fill)
    } else Modifier
    val orbitBubble = rememberOrbitBounds(shape)
    val wake = Infoset.palette
    val reply by rememberUpdatedState(onSwipeReply)
    val settleImmediately by rememberUpdatedState(
        quiet
    )
    val scope = rememberCoroutineScope()
    var returnJob by remember { mutableStateOf<Job?>(null) }
    fun settleSwipe(cancelled: Boolean = false) {
        thresholdHapticSent = false
        val from = horizontalDrag.coerceIn(-replyThresholdPx, 0f)
        if (from == 0f || settleImmediately) {
            horizontalDrag = 0f
            return
        }
        returnJob = scope.launch {
            val spec = when {
                !paper -> spring<Float>(dampingRatio = .88f, stiffness = 650f)
                cancelled -> InfosetMotion.cancel()
                else -> InfosetMotion.release()
            }
            animate(from, 0f, animationSpec = spec) { value, _ ->
                horizontalDrag = value
            }
        }
    }
    Box(
        modifier = modifier
            .padding(start = if (outgoing) opposite else 0.dp, end = if (outgoing) 0.dp else opposite)
            .widthIn(max = chatBubbleMaxWidth(configuration.screenWidthDp))
            .then(
                if (paper && onSwipeReply != null) {
                    Modifier.drawWithContent {
                        if (horizontalDrag < 0f) replyWake(-horizontalDrag, replyThresholdPx, wake, settleImmediately)
                        drawContent()
                    }
                } else {
                    Modifier
                }
            )
            .graphicsLayer {
                translationX = horizontalDrag.coerceIn(-replyThresholdPx, 0f)
            }
            .then(
                if (onSwipeReply != null) {
                    Modifier.pointerInput(replyThresholdPx) {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                returnJob?.cancel()
                                horizontalDrag = horizontalDrag.coerceIn(-replyThresholdPx, 0f)
                                thresholdHapticSent = false
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                horizontalDrag = (horizontalDrag + dragAmount).coerceIn(-replyThresholdPx, 0f)
                                if (-horizontalDrag >= replyThresholdPx && !thresholdHapticSent) {
                                    thresholdHapticSent = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            },
                            onDragEnd = {
                                if (-horizontalDrag >= replyThresholdPx) reply?.invoke()
                                settleSwipe()
                            },
                            onDragCancel = { settleSwipe(cancelled = true) },
                        )
                    }
                } else {
                    Modifier
                },
            )
            .then(if (forkAnchor) Modifier.markForkBubble() else Modifier)
            .testTag(if (showBubble) "chat.bubble" else "chat.plainText")
            .then(incoming)
            .then(if (departing != null) Modifier.outgoingContent(departing) else Modifier)
            .then(if (onLongClick != null && LocalOrbitHost.current != null) Modifier.orbitBounds(orbitBubble) else Modifier)
            .clipDrawing(shape)
            .then(
                when {
                    departing != null -> Modifier
                    glass -> {
                        val optics = LocalSettings.current.displaySetting.glassLab.resolve(GlassSurface.Message)
                        Modifier.liquidBubble(bubbleShape, fill, outgoing, optics.pressedLens(.58f * pressure))
                    }
                    paper && showBubble -> Modifier.background(paint).border(.55.dp, edge, shape)
                    else -> Modifier.background(fill)
                },
            )
            .then(if (highlighted) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .then(
                if (onClick != null || onLongClick != null || onDoubleClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = when {
                            showBubble && (glass || paper || LocalOrbitHost.current != null) ->
                                GlassPress(settleImmediately, MaterialTheme.colorScheme.primary, lift = false, bubbleClip = true)
                            paper -> LocalIndication.current
                            else -> ripple()
                        },
                        onClick = onClick ?: {},
                        onLongClick = onLongClick,
                        onDoubleClick = onDoubleClick,
                    )
                } else {
                    Modifier
                },
            )
            // MarkdownBlock 自带 4dp 的水平内边距
            .padding(horizontal = if (showBubble) 10.dp else 0.dp, vertical = if (paper) 6.dp else 10.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor, LocalOrbitBubble provides orbitBubble) { content() }
    }
}

/**
 * 只裁剪绘制内容，不像 [clip] 那样把形状设成图层轮廓。
 *
 * 四个角半径不同时图层轮廓是 Path，Compose 判断触摸点是否落在轮廓内时用 Path 求交，
 * 坐标超过 8192px 后 float 精度不够，求交结果为空，长消息下半部分（例如展开的长代码块）就收不到触摸了。
 */
private fun Modifier.clipDrawing(shape: Shape): Modifier = drawWithCache {
    val path = shape.bubblePath(size, layoutDirection, this)
    onDrawWithContent {
        clipPath(path) { this@onDrawWithContent.drawContent() }
    }
}

@Composable
private fun ChatMessageCitations(annotations: List<UIMessageAnnotation.UrlCitation>) {
    var expand by remember { mutableStateOf(false) }
    val urls = remember(annotations) {
        annotations.map(UIMessageAnnotation.UrlCitation::url)
    }
    Column(
        modifier = Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ChatMessageFileChip(
            text = stringResource(R.string.citations_count, annotations.size),
            onClick = { expand = !expand },
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            icon = { FaviconRow(urls = urls, size = 18.dp) },
        )
        if (expand) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                ProvideTextStyle(
                    MaterialTheme.typography.labelMedium.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        annotations.fastForEachIndexed { index, annotation ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Favicon(annotation.url, modifier = Modifier.size(20.dp))
                                Text(
                                    text = buildAnnotatedString {
                                        append("${index + 1}. ")
                                        withLink(LinkAnnotation.Url(annotation.url)) {
                                            append(annotation.title.urlDecode())
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
