package me.rerere.rikkahub.ui.components.ai

import me.rerere.rikkahub.ui.components.message.LocalBubbleMotion
import me.rerere.rikkahub.ui.components.message.captureOrigin
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.supportedReasoningLevels
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.ArrowUp02
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.hugeicons.stroke.Smile
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.getQuickMessagesOfAssistant
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.QuickMessage
import me.rerere.rikkahub.service.InboxState
import me.rerere.rikkahub.service.QueuedMessage
import me.rerere.rikkahub.ui.components.ai.completion.ChatCompletionContext
import me.rerere.rikkahub.ui.components.ai.completion.ChatCompletionItem
import me.rerere.rikkahub.ui.components.ai.completion.ChatCompletionList
import me.rerere.rikkahub.ui.components.ai.completion.ChatCompletionProvider
import me.rerere.rikkahub.ui.components.message.ChatReplyReferenceBlock
import me.rerere.rikkahub.ui.components.message.PendingMomentShares
import me.rerere.rikkahub.ui.components.ui.AutoAIIcon
import me.rerere.rikkahub.ui.components.ui.KeepScreenOn
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.pages.chat.VoicePhase
import me.rerere.rikkahub.ui.pages.chat.VoiceSessionState
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareDockInset
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.aireCore
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import org.koin.compose.koinInject
import kotlin.math.roundToInt
import kotlin.uuid.Uuid
import androidx.compose.ui.semantics.onClick as semanticsClick
import androidx.compose.ui.semantics.onLongClick as semanticsLongClick

@Composable
fun ChatInput(
    state: ChatInputState,
    loading: Boolean,
    settings: Settings,
    // 会话视角下的助手和模型：会话开始后以会话上固定的配置为准
    assistant: Assistant,
    chatModel: Model?,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    completionProviders: List<ChatCompletionProvider> = emptyList(),
    onUpdateChatModel: (Model) -> Unit,
    onUpdateAssistant: (Assistant) -> Unit,
    onMoreClick: () -> Unit,
    onStickersClick: () -> Unit,
    onCancelClick: () -> Unit,
    onSendClick: () -> Unit,
    onLongSendClick: () -> Unit,
    messageQueue: InboxState = InboxState(),
    onRemoveQueuedMessage: (Uuid) -> Unit = {},
    onBeginEditQueuedMessage: (Uuid) -> QueuedMessage? = { null },
    onFinishEditQueuedMessage: (Uuid, List<UIMessagePart>?) -> Unit = { _, _ -> },
    onResumeMessageQueue: () -> Unit = {},
    onDispatchQueued: ((kotlin.uuid.Uuid) -> Unit)? = null,
    runningBackgroundTasks: Int = 0,
    onShowBackgroundTasks: () -> Unit = {},
    onStartVoiceMode: (() -> Unit)? = null,
    voiceState: VoiceSessionState = VoiceSessionState(),
    onStopVoiceMode: () -> Unit = {},
    onInterruptSend: (() -> Unit)? = null,
    awaitingApproval: Boolean = false,
    toolControls: @Composable () -> Unit = {},
    onComposerWidth: (Int) -> Unit = {},
) {
    val paper = LocalSoftwareSurface.current
    val containerColor = if (paper) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow

    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    val corners = MaterialTheme.shapes.largeIncreased
    val containerShape = if (paper) {
        RoundedCornerShape(24.dp)
    } else {
        RoundedCornerShape(
            topStart = corners.topStart,
            topEnd = corners.topEnd,
            bottomEnd = corners.bottomEnd,
            bottomStart = corners.bottomStart,
        )
    }
    val chatCandidates = settings.resolveModelCandidates(ModelOperation.CHAT).mapTo(linkedSetOf()) { it.ref }
    val currentChatRef = chatModel?.let { model ->
        settings.providers.firstOrNull { provider -> provider.models.any { it.id == model.id } }
            ?.let { provider -> ModelCandidateRef(provider.id, model.id) }
    }
    val chatModelInPool = chatModel == null || (currentChatRef != null && currentChatRef in chatCandidates)
    val modelListState = rememberModelListState(
        modelId = chatModel?.id,
        providers = settings.providers,
        type = ModelType.CHAT,
        allowedCandidates = chatCandidates,
    )
    val reasoningChoices = chatModel?.supportedReasoningLevels() ?: listOf(ReasoningLevel.OFF)
    var queueNext by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state.isEmpty()) { if(state.isEmpty()) queueNext=false }
    val interrupt = (loading || awaitingApproval) && onInterruptSend != null && !state.isEditing()
    fun sendMessage() {
        if (!paper) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
        when {
            loading && state.isEmpty() -> onCancelClick()
            interrupt && !queueNext -> onInterruptSend?.invoke()
            else -> onSendClick()
        }
        queueNext = false
    }

    fun sendMessageWithoutAnswer() {
        if (!paper) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
        if (loading && state.isEmpty()) onCancelClick() else if (interrupt) onSendClick() else onLongSendClick()
    }

    // 底部渐变遮罩：从输入区顶部一直过渡到屏幕底部（键盘弹出时到键盘上沿），避免消息透到系统导航栏
    // This surface ends above the floating Dock. An opaque gradient here cuts the wallpaper in two.
    val floating = LocalSoftwareDockInset.current > 0.dp
    val matchRail = floating && settings.displaySetting.glassLab.matchComposer &&
        android.os.Build.VERSION.SDK_INT >= 33 && !me.rerere.rikkahub.ui.pages.software.systemReducedMotion() &&
        !me.rerere.rikkahub.ui.pages.software.dockPowerLimited()
    val scrimColor = MaterialTheme.colorScheme.background
    val imeInsets = WindowInsets.ime
    var fieldFocused by remember(state) { mutableStateOf(state.composerFocused) }
    val composerInset by animateDpAsState(
        if (paper && !fieldFocused && state.isEmpty()) 16.dp else 0.dp,
        if (paper) MaterialTheme.motionScheme.defaultSpatialSpec() else androidx.compose.animation.core.snap(),
        label = "Composer width",
    )
    val edgeColor by animateColorAsState(
        if (paper && fieldFocused) {
            MaterialTheme.colorScheme.primary.copy(alpha = .54f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (paper) .8f else .5f)
        },
        animationSpec = if (paper) MaterialTheme.motionScheme.defaultEffectsSpec() else tween(150),
        label = "Composer focus",
    )
    Box(
        modifier = Modifier.drawWithCache {
            val brush = Brush.verticalGradient(
                colors = if (floating) {
                    listOf(Color.Transparent, scrimColor.copy(alpha = .07f), Color.Transparent)
                } else {
                    listOf(scrimColor.copy(alpha = 0f), scrimColor)
                },
                startY = 0f,
                endY = (size.height - imeInsets.getBottom(this)).coerceAtLeast(1f),
            )
            onDrawBehind { drawRect(brush) }
        },
    ) {
        Column(
            modifier = modifier
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = if (paper) 15.dp else 8.dp)
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            toolControls()
            if (interrupt && !state.isEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    listOf("立即插话", "排队发送").forEachIndexed { index, label ->
                        val selected = (index == 1) == queueNext
                        val source = remember { MutableInteractionSource() }
                        val pressed by source.collectIsPressedAsState()
                        val shape = RoundedCornerShape(50)
                        val colors = MaterialTheme.colorScheme
                        Box(
                            Modifier.padding(horizontal = 4.dp)
                                .testTag("chat.sendMode." + index)
                                .clip(shape)
                                .chatSurfaceGlass(hazeState, containerColor, shape, GlassSurface.Lens, lensPressed = pressed)
                                .background(if (selected) colors.primary.copy(alpha = .16f)
                                    else colors.surface.copy(alpha = .22f), shape)
                                .border(1.dp, if (selected) colors.primary.copy(.48f)
                                    else colors.outlineVariant.copy(.46f), shape)
                                .selectable(selected, source, GlassPress(Infoset.env.reducedMotion, colors.primary),
                                    role = Role.RadioButton, onClick = { queueNext = index == 1 })
                                .heightIn(min = 44.dp).padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, style = MaterialTheme.typography.labelLarge,
                                color = if (selected) colors.primary else colors.onSurface)
                        }
                    }
                }
            }
            MessageQueuePanel(
                state = messageQueue,
                onRemove = onRemoveQueuedMessage,
                onBeginEdit = onBeginEditQueuedMessage,
                onFinishEdit = onFinishEditQueuedMessage,
                onResume = onResumeMessageQueue,
                onDispatch = onDispatchQueued,
            )
            Surface(
                modifier = Modifier
                    .padding(horizontal = safeComposerInset(composerInset.value).dp)
                    .fillMaxWidth()
                    .onSizeChanged { onComposerWidth(it.width) }
                    .captureOrigin(LocalBubbleMotion.current)
                    .composerLight(paper)
                    .clip(containerShape)
                    .then(
                        if (matchRail) {
                            Modifier.chatSurfaceGlass(hazeState, containerColor, containerShape)
                        } else {
                            Modifier.chatInputHaze(hazeState, settings.displaySetting, containerColor, containerShape)
                        }
                    ),
                shape = containerShape,
                tonalElevation = 0.dp,
                border = if (paper) {
                    BorderStroke(
                        1.dp,
                        Brush.linearGradient(
                            0f to Color(0xFFFF9C7A).copy(alpha = if (fieldFocused) .92f else .56f),
                            .18f to Color.White.copy(alpha = .84f),
                            .52f to edgeColor.copy(alpha = .36f),
                            1f to Color(0xFF6F8BFF).copy(alpha = if (fieldFocused) .98f else .70f),
                        ),
                    )
                } else {
                    BorderStroke(1.dp, edgeColor)
                },
                color = if (matchRail ||
                    settings.displaySetting.enableBlurEffect) {
                    Color.Transparent
                } else {
                    containerColor
                },
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = if (paper) 4.dp else 8.dp,
                        vertical = if (paper) 0.dp else 4.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (voiceState.phase != VoicePhase.Off) {
                        VoiceModeRow(
                            state = voiceState,
                            onStop = onStopVoiceMode,
                            onRetry = { onStartVoiceMode?.invoke() },
                        )
                        androidx.compose.material3.HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }
                    PendingMomentShares(state)
                    state.replyReference?.let { reference ->
                        ChatReplyReferenceBlock(
                            reference = reference,
                            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 7.dp),
                            heading = stringResource(R.string.chat_page_reply_to, reference.speakerSnapshot),
                            trailing = {
                                IconButton(onClick = { state.replyReference = null }) {
                                    Icon(
                                        HugeIcons.Cancel01,
                                        contentDescription = stringResource(R.string.cancel),
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            },
                        )
                    }
                    if (state.messageContent.isNotEmpty()) {
                        MediaFileInputRow(state = state)
                    }

                    // Measure the real available inline text space, not the count of UTF-16 units.
                    // This one editor composition survives both directions of the layout change.
                    val compactType = paperComposerTextStyle(MaterialTheme.typography.bodyMedium)
                    val textMeasurer = rememberTextMeasurer()
                    val quickActionPresent = settings.getQuickMessagesOfAssistant(assistant).isNotEmpty()
                    val environment = Infoset.env
                    val instant = !paper || environment.reducedMotion || environment.lowGpu ||
                        environment.thermalSevere || !environment.active
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 2.dp)
                        .animateContentSize(animationSpec = if (instant) snap() else tween(180),
                            alignment = Alignment.BottomCenter)) {
                        val density = LocalDensity.current
                        val currentDraft = state.textContent.text.toString()
                        val compactWidth = paperComposerCompactTextWidth(density, constraints.maxWidth, quickActionPresent)
                        val stacked = paper && remember(currentDraft, compactWidth, compactType, textMeasurer) {
                            shouldStackPaperComposer(currentDraft, compactWidth, compactType, textMeasurer)
                        }
                        TextInputRow(
                            state = state,
                            backdrop = hazeState,
                            assistant = assistant,
                            completionProviders = completionProviders,
                            onSendMessage = { sendMessage() },
                            onFieldFocusChanged = { fieldFocused = it },
                            onStickersClick = onStickersClick,
                            onMoreClick = onMoreClick,
                            modifier = if (stacked) {
                                Modifier.padding(start = 10.dp, end = 10.dp, bottom = ComposerButtonSize)
                            } else {
                                Modifier.padding(start = ComposerCompactStart, end = if (paper) ComposerCompactEnd else 100.dp)
                            },
                        )
                        Row(
                            Modifier.fillMaxWidth().align(if (stacked) Alignment.BottomCenter else Alignment.Center)
                                .testTag(if (stacked) "chat.composer.stacked" else "chat.composer.compact"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(ComposerControlGap),
                        ) {
                            ModelHoldPickerButton(
                                state = modelListState,
                                reasoningLevel = assistant.reasoningLevel,
                                reasoningChoices = reasoningChoices,
                                onUpdateReasoningLevel = {
                                    onUpdateAssistant(assistant.copy(reasoningLevel = it))
                                },
                            )
                            Spacer(Modifier.weight(1f))
                            if (paper) {
                                ActionIconButton(onClick = onMoreClick, modifier = Modifier.size(ComposerAddSize)) {
                                    Icon(HugeIcons.Add01, contentDescription = stringResource(R.string.more_options))
                                }
                            } else {
                                ActionIconButton(onClick = onStickersClick) {
                                    Icon(HugeIcons.Smile, contentDescription = "表情包")
                                }
                            }
                            SendButton(
                                loading = loading,
                                queueMode = interrupt,
                                empty = state.isEmpty(),
                                onClick = { sendMessage() },
                                onQueue = {
                                    if (interrupt) { onSendClick(); queueNext=false } else sendMessageWithoutAnswer()
                                },
                            )
                            if (loading) {
                                KeepScreenOn()
                            }
                        }
                    }
                    if (assistant.enabledSkills.isNotEmpty() && chatModel != null &&
                        ModelAbility.TOOL !in chatModel.abilities) {
                        Text(
                            text = stringResource(R.string.skill_no_tools),
                            modifier = Modifier.padding(horizontal = 8.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!chatModelInPool) {
                        Text(
                            text = "当前模型不在 Chat 模型范围内，请从模型调度的 Chat 候选池中选择。",
                            modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (runningBackgroundTasks > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            BackgroundTasksButton(
                                running = runningBackgroundTasks,
                                onClick = onShowBackgroundTasks,
                            )
                        }
                    }
                }
            }
        }
    }

    ModelListSheet(
        state = modelListState,
        onSelect = onUpdateChatModel,
    )
}

private val ComposerButtonSize = 48.dp
private val ComposerAddSize = 40.dp
private val ComposerControlGap = 2.dp
private val ComposerTextInset = 2.dp
private val ComposerCompactStart = ComposerButtonSize + ComposerControlGap
private val ComposerCompactEnd = ComposerAddSize + ComposerButtonSize + ComposerControlGap * 2

internal fun paperComposerTextStyle(base: TextStyle): TextStyle =
    base.copy(fontSize = 13.5.sp, lineHeight = 19.sp)

/** Width before measurement is the exact same slot budget used by the real decorator/layout. */
internal fun paperComposerCompactTextWidth(density: Density, totalWidthPx: Int, quickActionPresent: Boolean): Int =
    with(density) {
        (totalWidthPx - ComposerCompactStart.roundToPx() - ComposerCompactEnd.roundToPx() -
            2 * ComposerTextInset.roundToPx() - (if (quickActionPresent) ComposerButtonSize.roundToPx() else 0))
            .coerceAtLeast(0)
    }

internal fun shouldStackPaperComposer(text: String, availablePx: Int, style: TextStyle, measurer: TextMeasurer): Boolean {
    if (availablePx <= 0) return true
    if ('\n' in text || '\r' in text) return true
    if (text.isEmpty()) return false
    val inline = measurer.measure(
        text = AnnotatedString(text), style = style,
        softWrap = true, overflow = TextOverflow.Clip, maxLines = 2,
        constraints = Constraints(maxWidth = availablePx),
    )
    return inline.lineCount > 1 || inline.hasVisualOverflow
}

private val ReasoningHoldRowHeight = 48.dp
private val ReasoningHoldPopupWidth = 116.dp
private val HoldTargetGap = 10.dp

@Composable
private fun ModelHoldPickerButton(
    state: ModelListState,
    reasoningLevel: ReasoningLevel,
    reasoningChoices: List<ReasoningLevel>,
    onUpdateReasoningLevel: (ReasoningLevel) -> Unit,
) {
    val model = state.currentModel
    val pressSource = remember { MutableInteractionSource() }
    val currentUpdate by rememberUpdatedState(onUpdateReasoningLevel)
    val modelLabel = stringResource(R.string.setting_model_page_chat_model)
    val choices = remember(reasoningChoices) {
        listOf(
            ReasoningLevel.OFF,
            ReasoningLevel.AUTO,
            ReasoningLevel.LOW,
            ReasoningLevel.MEDIUM,
            ReasoningLevel.HIGH,
            ReasoningLevel.XHIGH,
            ReasoningLevel.MAX,
        ).filter { it in reasoningChoices }.ifEmpty { listOf(ReasoningLevel.OFF) }
    }
    val reasoningEnabled = choices.size > 1
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val buttonSize = ComposerButtonSize
    val rowHeightPx = with(density) { ReasoningHoldRowHeight.toPx() }
    val popupWidthPx = with(density) { ReasoningHoldPopupWidth.toPx() }
    val gapPx = with(density) { HoldTargetGap.toPx() }
    val popupHeightPx = rowHeightPx * choices.size
    val paper = LocalSoftwareSurface.current
    val window = LocalWindowInfo.current.containerSize
    var anchor by remember { mutableStateOf(Offset.Zero) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    // Keep stable pointer input keys when the keyboard is settling under a held finger.
    val orbit = remember(choices, density, window, anchor, paper) {
        val unit = density.density
        // Reserve the popup's fading margins even on 340 dp screens.
        val space = minOf(window.width - maxOf(anchor.x + 20f * unit, 84f * unit), anchor.y - 54f * unit)
        val step = ((space - 35f * unit) / choices.size).coerceAtMost(36f * unit)
        if (paper && step >= 21f * unit * density.fontScale.coerceIn(1f, 1.45f)) {
            ReasoningOrbit(choices.size, step, unit)
        } else {
            null
        }
    }
    val currentOrbit by rememberUpdatedState(orbit)
    var pinnedOrbit by remember { mutableStateOf<ReasoningOrbit?>(null) }
    var holding by remember { mutableStateOf(false) }
    var detailed by remember { mutableStateOf(false) }
    if (detailed &&
        reasoningEnabled) {
        ReasoningPicker(reasoningLevel, choices, { detailed = false }, onUpdateReasoningLevel)
    }
    var highlightedIndex by remember { mutableStateOf<Int?>(null) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(buttonSize)
            .testTag("chat.modelPicker")
            .onGloballyPositioned {
                anchor = it.positionInWindow() + Offset(it.size.width * .5f, it.size.height * .5f)
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = model?.displayName ?: modelLabel
                semanticsClick(label = modelLabel) {
                    state.open()
                    true
                }
                if (reasoningEnabled) {
                    semanticsLongClick(label = "选择思考强度") {
                        detailed = true
                        true
                    }
                }
            }
            .pointerInput(state, choices, model?.id, gapPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val press = PressInteraction.Press(down.position)
                    pressSource.tryEmit(press)
                    var released = false
                    try {
                        val pointerId = down.id
                        var earlyReleasePosition: androidx.compose.ui.geometry.Offset? = null
                        val releasedBeforeLongPress = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == pointerId }
                                if (change == null || change.isConsumed || !change.pressed) {
                                    earlyReleasePosition = change?.takeUnless { it.isConsumed }?.position
                                    return@withTimeoutOrNull true
                                }
                                change.consume()
                            }
                        } == true

                        if (releasedBeforeLongPress) {
                            val position = earlyReleasePosition ?: return@awaitEachGesture
                            if (
                                position.x in 0f..size.width.toFloat() &&
                                position.y in 0f..size.height.toFloat()
                            ) {
                                released = true
                                state.open()
                            }
                            return@awaitEachGesture
                        }

                        if (!reasoningEnabled) {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == pointerId } ?: break
                                change.consume()
                                if (!change.pressed) break
                            }
                            return@awaitEachGesture
                        }

                        val heldOrbit = currentOrbit
                        pinnedOrbit=heldOrbit
                        finger = Offset.Zero
                        holding = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        var previousIndex: Int? = null
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == pointerId }
                            if (change == null || change.isConsumed) break
                            finger = change.position - Offset(size.width * .5f, size.height * .5f)
                            val index = if (heldOrbit != null) {
                                heldOrbit.hit(finger.x, finger.y)
                            } else {
                                resolveReasoningHoldIndex(
                                    x = change.position.x,
                                    y = change.position.y,
                                    popupWidth = popupWidthPx,
                                    rowHeight = rowHeightPx,
                                    choiceCount = choices.size,
                                    gap = gapPx,
                                )
                            }
                            highlightedIndex = index
                            if (index != null && index != previousIndex) {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                            previousIndex = index
                            change.consume()
                            if (!change.pressed) {
                                released = true
                                if (index != null) {
                                    currentUpdate(choices[index])
                                } else if (heldOrbit == null && finger.getDistance() <= size.width * .5f) {
                                    detailed = true
                                }
                                break
                            }
                        }
                    } finally {
                        pressSource.tryEmit(
                            if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press)
                        )
                        holding = false
                        highlightedIndex = null
                    }
                }
            },
    ) {
        Box(
            Modifier.size(
                buttonSize
            ).indication(
                pressSource,
                GlassPress(Infoset.env.reducedMotion, MaterialTheme.colorScheme.primary, lift = false)
            ),
            contentAlignment = Alignment.Center
        ) {
            if (LocalSoftwareSurface.current) {
                val palette = Infoset.palette
                Canvas(Modifier.size(28.dp)) {
                    aireCore(
                        center,
                        size.minDimension * .34f,
                        palette,
                        spin = .5f,
                        starAlpha = .9f,
                        detail = .65f,
                    )
                }
            } else if (model != null) {
                AutoAIIcon(
                    modifier = Modifier.size(36.dp),
                    name = model.modelId,
                    color = Color.Transparent,
                )
            } else {
                Icon(
                    imageVector = HugeIcons.Brain02,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        // Popup offsets are parent-relative. Keep it inside the anchor Box so the
        // visual rows and the pointer's local coordinates share the same origin.
        val displayedOrbit = if (holding) pinnedOrbit else orbit
        if (displayedOrbit != null && reasoningEnabled) {
            OrbitPicker(
                displayedOrbit,
                choices.map { reasoningHoldLabel(it) },
                choices.indexOf(reasoningLevel),
                highlightedIndex,
                holding,
                { finger },
                anchor,
            )
        } else if (holding) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(
                    x = 0,
                    y = holdPopupTop(popupHeightPx, gapPx).roundToInt(),
                ),
                properties = PopupProperties(
                    focusable = false,
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false,
                ),
            ) {
                Surface(
                    modifier = Modifier.widthIn(min = ReasoningHoldPopupWidth, max = ReasoningHoldPopupWidth),
                    shape = MaterialTheme.shapes.large,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column {
                        choices.forEachIndexed { index, level ->
                            Surface(
                                color = if (highlightedIndex == index) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    Color.Transparent
                                },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = ReasoningHoldRowHeight)
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = reasoningHoldLabel(level),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (level == reasoningLevel) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun reasoningHoldLabel(level: ReasoningLevel): String = when (level) {
    ReasoningLevel.OFF -> stringResource(R.string.reasoning_off)
    ReasoningLevel.AUTO -> stringResource(R.string.reasoning_auto)
    ReasoningLevel.LOW -> stringResource(R.string.reasoning_light)
    ReasoningLevel.MEDIUM -> stringResource(R.string.reasoning_medium)
    ReasoningLevel.HIGH -> stringResource(R.string.reasoning_heavy)
    ReasoningLevel.XHIGH -> stringResource(R.string.reasoning_xhigh)
    ReasoningLevel.MAX -> stringResource(R.string.reasoning_max)
}

@Composable
private fun SendButton(
    loading: Boolean,
    queueMode: Boolean,
    empty: Boolean,
    onClick: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val buttonSize = 48.dp
    val pressSource = remember { MutableInteractionSource() }
    val currentClick by rememberUpdatedState(onClick)
    val currentQueue by rememberUpdatedState(onQueue)
    val buttonSizePx = with(density) { buttonSize.toPx() }
    val gapPx = with(density) { HoldTargetGap.toPx() }
    val showStop = loading && empty
    val canSend = showStop || !empty
    val actionFill = if (LocalSoftwareSurface.current) {
        if (Infoset.palette.night) Color(0xFFB3C6D4) else Color(0xFF819FC1)
    } else {
        MaterialTheme.colorScheme.primary
    }
    val actionInk = if (LocalSoftwareSurface.current) {
        if (Infoset.palette.night) Color(0xFF142747) else Color.White
    } else {
        MaterialTheme.colorScheme.onPrimary
    }
    var pressed by remember { mutableStateOf(false) }
    var selectedTarget by remember { mutableStateOf(SendHoldTarget.NONE) }
    val containerColor = when {
        showStop -> MaterialTheme.colorScheme.errorContainer
        empty -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> actionFill
    }
    val contentColor = when {
        showStop -> MaterialTheme.colorScheme.onErrorContainer
        empty -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        else -> actionInk
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(buttonSize)
            .testTag("chat_send_button")
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (canSend) {
                    semanticsClick {
                        onClick()
                        true
                    }
                    if (!showStop) {
                        semanticsLongClick(label = if (queueMode) "排队发送" else "暂存气泡，暂不请求模型") {
                            onQueue()
                            true
                        }
                    }
                } else {
                    disabled()
                }
            }
            .pointerInput(canSend, showStop, buttonSizePx, gapPx) {
                if (!canSend) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val press = PressInteraction.Press(down.position)
                    pressSource.tryEmit(press)
                    var released = false
                    try {
                        val pointerId: PointerId = down.id
                        pressed = true
                        selectedTarget = SendHoldTarget.SEND
                        var previousTarget = selectedTarget
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == pointerId }
                            if (change == null || change.isConsumed) break
                            val target = resolveSendHoldTarget(
                                x = change.position.x,
                                y = change.position.y,
                                buttonSize = buttonSizePx,
                                gap = gapPx,
                                queueVisible = !showStop,
                            )
                            selectedTarget = target
                            if (target == SendHoldTarget.QUEUE && previousTarget != SendHoldTarget.QUEUE) {
                                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            }
                            previousTarget = target
                            change.consume()
                            if (!change.pressed) {
                                released = target != SendHoldTarget.NONE
                                when (target) {
                                    SendHoldTarget.SEND -> currentClick()
                                    SendHoldTarget.QUEUE -> currentQueue()
                                    SendHoldTarget.NONE -> Unit
                                }
                                break
                            }
                        }
                    } finally {
                        pressSource.tryEmit(
                            if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press)
                        )
                        pressed = false
                        selectedTarget = SendHoldTarget.NONE
                    }
                }
            }
    ) {
        // Keep the 48 dp hit box and queue origin stationary when the glass responds.
        Box(
            Modifier.size(
                buttonSize
            ).indication(
                pressSource,
                GlassPress(Infoset.env.reducedMotion, actionFill, lift = false)
            ),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = containerColor,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (showStop) HugeIcons.Cancel01 else HugeIcons.ArrowUp02,
                        contentDescription = stringResource(if (showStop) R.string.stop else R.string.send),
                        tint = contentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
        // Keep the clock Popup anchored to this button Box. Using a window
        // position as a parent-relative offset double-counts IME/layout movement.
        var revealClock by remember { mutableStateOf(false) }
        LaunchedEffect(pressed,showStop) {
            revealClock=false
            if(pressed && !showStop) {
                kotlinx.coroutines.delay(160)
                revealClock=true
            }
        }
        if (pressed && !showStop && (revealClock || selectedTarget==SendHoldTarget.QUEUE)) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(
                    x = 0,
                    y = holdPopupTop(buttonSizePx, gapPx).roundToInt(),
                ),
                properties = PopupProperties(
                    focusable = false,
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false,
                ),
            ) {
                val picked = selectedTarget == SendHoldTarget.QUEUE
                Surface(
                    modifier = Modifier.size(buttonSize)
                        .hairlineGlass(CircleShape, Infoset.palette, tint = .84f, elevation = 0.dp),
                    shape = CircleShape,
                    color = if (picked) {
                        actionFill
                    } else {
                        Color.Transparent
                    },
                    contentColor = if (selectedTarget == SendHoldTarget.QUEUE) {
                        actionInk
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = HugeIcons.Clock01,
                            contentDescription = if (queueMode) "排队发送" else "暂存气泡，暂不请求模型",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

internal fun safeComposerInset(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, 16f) else 0f

internal enum class SendHoldTarget { SEND, QUEUE, NONE }

internal fun holdPopupTop(contentHeight: Float, gap: Float): Float = -contentHeight - gap

internal fun resolveSendHoldTarget(
    x: Float,
    y: Float,
    buttonSize: Float,
    gap: Float,
    queueVisible: Boolean,
): SendHoldTarget {
    if (x in 0f..buttonSize && y in 0f..buttonSize) return SendHoldTarget.SEND
    val queueTop = holdPopupTop(buttonSize, gap)
    if (queueVisible && x in 0f..buttonSize && y in queueTop..(queueTop + buttonSize)) {
        return SendHoldTarget.QUEUE
    }
    return SendHoldTarget.NONE
}

internal fun resolveReasoningHoldIndex(
    x: Float,
    y: Float,
    popupWidth: Float,
    rowHeight: Float,
    choiceCount: Int,
    gap: Float,
): Int? {
    if (x !in 0f..popupWidth || choiceCount <= 0) return null
    val popupTop = holdPopupTop(rowHeight * choiceCount, gap)
    if (y !in popupTop..-gap) return null
    return ((y - popupTop) / rowHeight).toInt().coerceIn(0, choiceCount - 1)
}

@Composable
private fun BackgroundTasksButton(
    running: Int,
    onClick: () -> Unit,
) {
    BadgedBox(
        modifier = Modifier.padding(horizontal = 5.dp),
        badge = {
            Badge(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) { Text(running.toString()) }
        },
    ) {
        ActionIconButton(onClick = onClick) {
            Icon(
                imageVector = HugeIcons.ComputerTerminal01,
                contentDescription = stringResource(R.string.background_tasks_running, running),
            )
        }
    }
}

@Composable
private fun ActionIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier = modifier.size(48.dp).setPressFeedback(interactions)
            .clickable(interactions, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

internal fun shouldSendOnKeyboardAction(sendOnEnter: Boolean, empty: Boolean, composing: Boolean): Boolean =
    sendOnEnter && !empty && !composing

@Composable
private fun TextInputRow(
    state: ChatInputState,
    backdrop: HazeState,
    assistant: Assistant,
    completionProviders: List<ChatCompletionProvider>,
    onSendMessage: () -> Unit,
    onFieldFocusChanged: (Boolean) -> Unit,
    onStickersClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = LocalSettings.current
    val filesManager: FilesManager = koinInject()
    val quickMessages = remember(settings.quickMessages, assistant.quickMessageIds) {
        settings.getQuickMessagesOfAssistant(assistant)
    }

    var isEditingReasoning by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (state.isEditing()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = stringResource(R.string.editing))
                    Spacer(Modifier.weight(1f))
                    if (state.editingReasoning != null) {
                        TextButton(onClick = { isEditingReasoning = true }) {
                            Text(stringResource(R.string.chat_input_edit_reasoning))
                        }
                    }
                    Icon(
                        imageVector = HugeIcons.Cancel01,
                        contentDescription = stringResource(R.string.cancel_edit),
                        modifier = Modifier.clickable { state.clearInput() }
                    )
                }
            }
        }

        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(state) { state.resumeTypingOnAttach = false }
        var isFocused by remember { mutableStateOf(false) }
        var isFullScreen by rememberSaveable(state) { mutableStateOf(false) }
        var completionList by remember(state) { mutableStateOf<ChatCompletionList?>(null) }
        val receiveContentListener = remember(
            state,
            filesManager,
            settings.displaySetting.pasteLongTextAsFile,
            settings.displaySetting.pasteLongTextThreshold
        ) {
            ReceiveContentListener { transferableContent ->
                when {
                    transferableContent.hasMediaType(MediaType.Image) -> {
                        transferableContent.consume { item ->
                            val uri = item.uri
                            if (uri != null) {
                                state.addImages(
                                    filesManager.createChatFilesByContents(
                                        listOf(uri)
                                    )
                                )
                            }
                            uri != null
                        }
                    }

                    settings.displaySetting.pasteLongTextAsFile && transferableContent.hasMediaType(MediaType.Text) -> {
                        transferableContent.consume { item ->
                            val text = item.text?.toString()
                            if (text != null && text.length > settings.displaySetting.pasteLongTextThreshold) {
                                val document = filesManager.createChatTextFile(text)
                                state.addFiles(listOf(document))
                                true
                            } else {
                                false
                            }
                        }
                    }

                    else -> transferableContent
                }
            }
        }

        LaunchedEffect(state, completionProviders, isFocused) {
            if (!isFocused || completionProviders.isEmpty()) {
                completionList = null
                return@LaunchedEffect
            }

            snapshotFlow {
                if (state.textContent.composition != null) return@snapshotFlow null
                ChatCompletionContext(
                    text = state.textContent.text.toString(),
                    selection = state.textContent.selection,
                )
            }.collectLatest { context ->
                if (context == null) {
                    completionList = null
                    return@collectLatest
                }
                val lists = completionProviders.mapNotNull { provider ->
                    try {
                        provider.complete(context)
                            ?.takeIf { it.items.isNotEmpty() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
                val primary = lists.firstOrNull()
                completionList = primary?.let { list ->
                    val mergedItems = lists
                        .filter { it.replacementRange == list.replacementRange }
                        .flatMap { it.items }
                        .distinctBy { it.label to it.insertText }
                        .sortedWith(
                            compareByDescending<ChatCompletionItem> { it.sortScore }
                                .thenBy { it.label.length }
                                .thenBy { it.label.lowercase() }
                        )
                        .take(8)
                    list.copy(items = mergedItems)
                }
            }
        }

        completionList?.takeIf { it.items.isNotEmpty() }?.let { list ->
            CompletionPopup(
                completionList = list,
                onItemClick = { item ->
                    state.applyCompletion(list.replacementRange, item)
                    completionList = null
                },
            )
        }

        val fieldModifier = Modifier.fillMaxWidth()
            .testTag("chat_input")
            .focusRequester(focusRequester)
            .contentReceiver(receiveContentListener)
            .onFocusChanged {
                isFocused = it.isFocused
                state.composerFocused = it.isFocused
                onFieldFocusChanged(it.isFocused)
            }
        val keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = if (settings.displaySetting.sendOnEnter) ImeAction.Send else ImeAction.Default,
        )
        val sendAction = KeyboardActionHandler {
            // Enter may confirm a composing word (e.g. Pinyin). Read the live range at dispatch.
            if (shouldSendOnKeyboardAction(
                    sendOnEnter = settings.displaySetting.sendOnEnter,
                    empty = state.isEmpty(),
                    composing = state.textContent.composition != null,
                )
            ) {
                onSendMessage()
            }
        }
        val lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = if (LocalSoftwareSurface.current) 6 else 3)
        val quickAction: (@Composable () -> Unit)? = if (quickMessages.isEmpty()) {
            null
        } else {
            { QuickMessageButton(quickMessages = quickMessages, state = state) }
        }
        val expandAction: (@Composable () -> Unit)? = if (state.textContent.text.count { it == '\n' } < 2) {
            null
        } else {
            {
                IconButton(onClick = { isFullScreen = true }, modifier = Modifier.size(38.dp)) {
                    Icon(HugeIcons.ArrowUp01, "展开详细编辑")
                }
            }
        }
        val placeholder = if (LocalSoftwareSurface.current) {
            stringResource(R.string.chat_input_address_assistant, assistant.name.trim().ifBlank { "Aire" })
        } else {
            stringResource(R.string.chat_input_placeholder)
        }
        if (LocalSoftwareSurface.current) {
            val textStyle = paperComposerTextStyle(MaterialTheme.typography.bodyMedium)
            var selectionLayout by remember(state) { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
            val editorScroll = androidx.compose.foundation.rememberScrollState()
            var sliding by remember(state, isFocused) { mutableStateOf(false) }
            // A handle drag is owned by Android. Never display our lens over its magnifier.
            val lensVisible = sliding
            val lensOffset = state.textContent.selection.end
            val caretInk = cursorInk(me.rerere.rikkahub.ui.theme.LocalDarkMode.current)
            BasicTextField(
                state = state.textContent,
                scrollState = editorScroll,
                modifier = fieldModifier,
                onTextLayout = { layout -> selectionLayout = layout() },
                lineLimits = lineLimits,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = sendAction,
                cursorBrush = SolidColor(if (lensVisible) Color.Transparent else caretInk),
                textStyle = textStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                decorator = { editor ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = ComposerButtonSize),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        quickAction?.invoke()
                        Box(
                            Modifier.weight(1f).padding(horizontal = ComposerTextInset, vertical = 6.dp)
                                .captureOrigin(LocalBubbleMotion.current, text = true)
                                .testTag("chat.cursor.track")
                                .drawWithCache {
                                    val caret = if (lensVisible && isFocused) selectionLayout?.let {
                                        it.getCursorRect(lensOffset.coerceIn(0, it.layoutInput.text.length))
                                            .translate(Offset(0f, -editorScroll.value.toFloat()))
                                    } else null
                                    onDrawWithContent {
                                        drawContent()
                                        if (caret != null && caret.bottom > 0f && caret.top < size.height) {
                                            val x = caret.center.x.coerceIn(0f, size.width)
                                            drawLine(caretInk, Offset(x, caret.top.coerceAtLeast(0f)),
                                                Offset(x, caret.bottom.coerceAtMost(size.height)), 2.dp.toPx(),
                                                cap = androidx.compose.ui.graphics.StrokeCap.Round)
                                        }
                                    }
                                }
                                .cursorSlide(state.textContent, isFocused, { selectionLayout }, { editorScroll.value }) {
                                    sliding = it
                                }
                                .drawWithCache {
                                    val selection = state.textContent.selection
                                    val layout = selectionLayout
                                    val path = if (selection.collapsed || layout == null ||
                                        selection.max > layout.layoutInput.text.length || layout.lineCount > 6
                                    ) null else layout.getPathForRange(selection.min, selection.max)
                                    val sheen = Brush.verticalGradient(listOf(
                                        Color.White.copy(alpha = .32f), Color(0xffb9d7ff).copy(alpha = .1f),
                                        Color(0xffd7ecff).copy(alpha = .22f),
                                    ))
                                    onDrawBehind {
                                        if (path != null) {
                                            drawPath(path, sheen)
                                            drawPath(path, Color.White.copy(alpha = .42f),
                                                style = androidx.compose.ui.graphics.drawscope.Stroke(.8.dp.toPx()))
                                        }
                                    }
                                },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (state.textContent.text.isEmpty()) {
                                Text(
                                    placeholder,
                                    style = textStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            editor()
                            if (lensVisible && isFocused) selectionLayout?.let { layout ->
                                CursorGlass(layout, lensOffset, editorScroll.value, backdrop,
                                    state.textContent.selection)
                            }
                        }
                        expandAction?.invoke()
                    }
                },
            )
        } else {
            TextField(
                state = state.textContent,
                modifier = fieldModifier,
                shape = MaterialTheme.shapes.largeIncreased,
                placeholder = {
                    Text(
                        placeholder,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                lineLimits = lineLimits,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = sendAction,
                colors = TextFieldDefaults.colors().copy(
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
                trailingIcon = expandAction,
                leadingIcon = quickAction,
            )
        }
        if (isFullScreen) {
            FullScreenEditor(
                textState = state.textContent,
                placeholder = placeholder,
                onStickersClick = if (LocalSoftwareSurface.current) null else onStickersClick,
                onMoreClick = onMoreClick,
            ) {
                isFullScreen = false
            }
        }
        val reasoningState = state.editingReasoning
        if (isEditingReasoning && reasoningState != null) {
            FullScreenEditor(
                textState = reasoningState,
                placeholder = stringResource(R.string.chat_input_reasoning_placeholder)
            ) {
                isEditingReasoning = false
            }
        }
    }
}

@Composable
private fun CompletionPopup(
    completionList: ChatCompletionList,
    onItemClick: (ChatCompletionItem) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 280.dp),
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
        ) {
            items(
                items = completionList.items,
                key = { item -> "${item.label}:${item.insertText}" },
            ) { item ->
                Surface(
                    onClick = { onItemClick(item) },
                    modifier = Modifier.fillMaxWidth(),
                    color = Color.Transparent,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item.icon?.let { icon ->
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            item.detail?.let { detail ->
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun ChatInputState.applyCompletion(
    replacementRange: TextRange,
    item: ChatCompletionItem,
) {
    val textLength = textContent.text.length
    val start = replacementRange.min.coerceIn(0, textLength)
    val end = replacementRange.max.coerceIn(start, textLength)
    textContent.edit {
        replace(start, end, item.insertText)
        selection = TextRange(start + item.insertText.length)
    }
}

@Composable
private fun QuickMessageButton(
    quickMessages: List<QuickMessage>,
    state: ChatInputState,
) {
    var expanded by remember { mutableStateOf(false) }
    val hapticFeedback = LocalHapticFeedback.current
    IconButton(onClick = {
        expanded = !expanded
    }, modifier = Modifier.size(ComposerButtonSize)) {
        Icon(HugeIcons.Zap, "快捷消息")
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .widthIn(min = 200.dp, max = 360.dp)
        ) {
            quickMessages.forEach { quickMessage ->
                // 短按追加到输入框末尾，长按替换输入框内容
                Surface(
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClickLabel = "追加到草稿",
                            onLongClickLabel = "替换草稿",
                            onClick = {
                                state.appendText(quickMessage.content)
                                expanded = false
                            },
                            onLongClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                state.setMessageText(quickMessage.content)
                                expanded = false
                            },
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = quickMessage.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = quickMessage.content,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FullScreenEditor(
    textState: TextFieldState,
    placeholder: String,
    onStickersClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    onDone: () -> Unit
) {
    val focus = remember { FocusRequester() }
    Dialog(
        onDismissRequest = onDone,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().testTag("chat.editor.fullscreen"),
            shape = RectangleShape,
        ) {
            Column(
                modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(8.dp),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LaunchedEffect(focus) { focus.requestFocus() }
                IconButton(onClick = onDone) {
                    Icon(HugeIcons.ArrowDown01, contentDescription = "关闭详细编辑")
                }
                TextField(
                    state = textState,
                    modifier = Modifier
                        .focusRequester(focus)
                        .testTag("chat.editor.text")
                        .padding(bottom = 2.dp)
                        .weight(1f)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(32.dp),
                    placeholder = {
                        Text(placeholder)
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                    ),
                    colors = TextFieldDefaults.colors().copy(
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
                )
                if (onStickersClick != null || onMoreClick != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        onStickersClick?.let { openStickers ->
                            ActionIconButton(onClick = openStickers) {
                                Icon(HugeIcons.Smile, contentDescription = "表情包")
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        onMoreClick?.let { openMore ->
                            ActionIconButton(onClick = openMore, modifier = Modifier.testTag("chat.editor.more")) {
                                Icon(HugeIcons.Add01, contentDescription = stringResource(R.string.more_options))
                            }
                        }
                    }
                }
            }
        }
    }
}
