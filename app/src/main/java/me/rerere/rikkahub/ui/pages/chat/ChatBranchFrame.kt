package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.Canvas
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import me.rerere.rikkahub.ui.components.message.ForkBottom
import me.rerere.rikkahub.ui.components.message.ForkBubbleAnchor
import me.rerere.rikkahub.ui.components.message.ForkLeft
import me.rerere.rikkahub.ui.components.message.ForkRight
import me.rerere.rikkahub.ui.components.message.ForkTop
import me.rerere.rikkahub.ui.components.message.LocalForkBubble
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.BranchEndpoint
import me.rerere.rikkahub.data.model.BranchSwitch
import me.rerere.rikkahub.ui.components.message.branchBubbleFill
import me.rerere.rikkahub.ui.components.message.restingBubbleCorner
import me.rerere.rikkahub.ui.components.message.chatBubbleShape
import me.rerere.rikkahub.ui.hooks.ChatInputState
import kotlin.uuid.Uuid

/** Unsent drafts stay with their route, in memory, for the lifetime of the chat host. */
internal class ChatBranchDrafts(
    private val savedState: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle(),
) : androidx.lifecycle.ViewModel() {
    private val drafts = mutableMapOf<Uuid, ChatInputState>()
    private val readingPositions = mutableMapOf<Pair<Uuid, Boolean>, ReadingPosition>()

    // The host outlives a transient NavDisplay destination during axis navigation.
    fun positionFor(id: Uuid, unified: Boolean): ReadingPosition =
        readingPositions.getOrPut(id to unified) {
            val key = "reading.$id.$unified"
            val saved = savedState.get<Array<String?>>(key)
            ReadingPosition { message, source, offset, viewportY ->
                savedState[key] = arrayOf(message, source, offset.toString(), viewportY?.toString())
            }.apply {
                if (saved != null && saved.size >= 3) record(saved[0], saved[1],
                    saved[2]?.toIntOrNull() ?: 0, saved.getOrNull(3)?.toIntOrNull())
            }
        }

    private var keyboardTarget: Uuid? = null
    // The destination ViewModel owns the live input. Keep it only if a share replaces its route.
    private var currentInput: Pair<Uuid, java.lang.ref.WeakReference<ChatInputState>>? = null

    fun keepDisplacedDraft(chatId: String) {
        val (id, input) = currentInput ?: return
        if (id.toString() == chatId) input.get()?.let { leave(id, it, null) }
    }

    fun leave(id: Uuid, input: ChatInputState, resumeTypingIn: Uuid?) {
        keyboardTarget = resumeTypingIn
        if (!input.isEmpty() || input.isEditing() || input.replyReference != null) drafts[id] = input
        else drafts.remove(id)
    }

    fun enter(id: Uuid, current: ChatInputState): ChatInputState {
        val input = drafts.remove(id) ?: current
        currentInput = id to java.lang.ref.WeakReference(input)
        input.resumeTypingOnAttach = keyboardTarget == id
        keyboardTarget = null
        return input
    }
}

internal class ChatBranchUi(
    val switches: Map<Uuid, BranchSwitch>,
    val slide: () -> Float,
    val openActions: (String) -> Unit,
    val joined: List<me.rerere.rikkahub.data.model.BranchMetadata> = emptyList(),
    val archivedInto: Uuid? = null,
    val slidingFrom: Uuid? = null,
    val aligning: Boolean = false,
    val awaitingLayout: Boolean = false,
    val switch: (Uuid, BranchEndpoint) -> Unit,
)

internal val LocalChatBranchUi = staticCompositionLocalOf { ChatBranchUi(emptyMap(), { 0f }, {}) { _, _ -> } }

@Composable
internal fun ChatBranchFrame(
    nodeId: Uuid,
    role: MessageRole,
    bubbleOpacity: Float,
    showControl: Boolean,
    inMovingBranch: Boolean = true,
    draft: ForkPreview? = null,
    content: @Composable () -> Unit,
) {
    val ui = LocalChatBranchUi.current
    val branch = ui.switches[nodeId]?.takeIf { showControl }
    val user = role == MessageRole.USER
    val row = Modifier.fillMaxWidth().graphicsLayer { translationX = if (inMovingBranch) size.width * ui.slide() * (if (user) 1f else -1f) else 0f }
    if (draft != null) {
        Column(row.testTag("chat.branch.draft").padding(horizontal = 16.dp)) {
            if (!user) content()
            BranchDraft(draft, bubbleOpacity)
        }
        return
    }
    if (branch == null) {
        Column(row.testTag("chat.node.$nodeId").padding(horizontal = 16.dp)) { content() }
        return
    }
    val fill = branchBubbleFill(role, bubbleOpacity)
    val outline = if (user) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = chatBubbleShape(role, restingBubbleCorner())
    val next = branch.nextTitle.ifBlank { "主线" }
    val anchor = remember(branch.partId) { ForkBubbleAnchor(branch.partId) }
    Layout(modifier = row.clipToBounds(), content = {
        Column(Modifier.fillMaxWidth().testTag("chat.node.$nodeId").absolutePadding(
            left = if (user) 16.dp else 48.dp, right = if (user) 48.dp else 16.dp,
        )) { CompositionLocalProvider(LocalForkBubble provides anchor) { content() } }
        Text(
            text = branch.currentTitle.ifBlank { "主线" }, modifier = Modifier.testTag("chat.branch.title")
                .clickable(role = Role.Button) { ui.openActions(branch.currentTitle) }.padding(vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Canvas(Modifier) {
            val bubble = shape.createOutline(size, layoutDirection, this)
            drawOutline(bubble, fill)
            drawOutline(bubble, outline.copy(alpha = 0.7f), style = Stroke(
                width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
            ))
        }
        Box(Modifier.testTag("chat.branch.switch.$nodeId").semantics { contentDescription = "切换到$next" }
            .clickable(role = Role.Button) { ui.switch(nodeId, branch.next) })
    }) { children, constraints ->
        val contentBox = children[0].measure(constraints)
        val width = contentBox.width
        val label = children[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val measured = contentBox[ForkTop] != AlignmentLine.Unspecified
        val inset = 16.dp.roundToPx()
        val hit = 48.dp.roundToPx().coerceAtMost(width)
        val top = if (measured) contentBox[ForkTop] else label.height
        val right = if (measured) contentBox[ForkRight] else width - inset
        val bubbleWidth = if (measured) right - contentBox[ForkLeft] else width / 2
        val bubbleHeight = if (measured) contentBox[ForkBottom] - top else hit
        val ghost = children[2].measure(Constraints.fixed(bubbleWidth, bubbleHeight))
        val button = children[3].measure(Constraints.fixed(hit, maxOf(hit, bubbleHeight)))
        val bodyTop = label.height
        layout(width, contentBox.height + bodyTop) {
            contentBox.place(0, bodyTop)
            val labelX = if (user) right - label.width else right - bubbleWidth
            val bubbleTop = if (measured) bodyTop + top else bodyTop
            label.place(labelX.coerceIn(0, width - label.width), 0)
            ghost.place(if (user) width - inset else inset - ghost.width, bubbleTop)
            button.place(if (user) width - hit else 0, bubbleTop)
        }
    }
}

internal class ForkPreview(val owner: Uuid, val message: Uuid, val input: ChatInputState,
    val sending: Boolean, val cancel: () -> Unit)
internal val LocalForkPreview = staticCompositionLocalOf<ForkPreview?> { null }

@Composable
private fun BranchDraft(draft: ForkPreview, opacity: Float) {
    val settings = LocalSettings.current.displaySetting
    val accent = MaterialTheme.colorScheme.primary
    val motion = rememberInfiniteTransition(label = "branch")
    val phase = motion.animateFloat(0f, 6.2831855f,
        infiniteRepeatable(tween(1650, easing = LinearEasing)), label = "orbit")
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.align(Alignment.End).clickable(enabled = !draft.sending, role = Role.Button, onClick = draft.cancel)
            .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.size(22.dp)) {
                val r = size.width * .40f
                drawCircle(accent.copy(alpha = .32f), r, style = Stroke(1.dp.toPx()))
                drawCircle(accent, r * .53f)
                drawCircle(accent, r * .23f, center + Offset(kotlin.math.cos(phase.value) * r, kotlin.math.sin(phase.value) * r))
            }
            Text(if (draft.sending) "正在生成分支…" else "即将产生分支…  ×",
                color = accent, style = MaterialTheme.typography.labelMedium)
        }
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(draft.input.textContent.text.toString().ifBlank { if (draft.sending) "发送中…" else "…" },
                Modifier.weight(1f, fill = false).widthIn(max = 320.dp).animateContentSize()
                    .background(branchBubbleFill(MessageRole.USER, opacity), chatBubbleShape(MessageRole.USER, restingBubbleCorner()))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyLarge)
            if (settings.showUserAvatar) UIAvatar(name = settings.userNickname, value = settings.userAvatar,
                modifier = Modifier.size(28.dp), loading = false)
        }
        Canvas(Modifier.size(54.dp, 32.dp).background(branchBubbleFill(MessageRole.ASSISTANT, opacity),
            chatBubbleShape(MessageRole.ASSISTANT, restingBubbleCorner()))) {
            repeat(3) { i ->
                val pulse = (1f + kotlin.math.sin(phase.value * 2f - i * 1.2f)) / 2f
                drawCircle(accent.copy(alpha = .36f + .58f * pulse), 3.dp.toPx(),
                    Offset(size.width * (.30f + .20f * i), center.y + (1f - 2f * pulse) * 2.dp.toPx()))
            }
        }
    }
}
