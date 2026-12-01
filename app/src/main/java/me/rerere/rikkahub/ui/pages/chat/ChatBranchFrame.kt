package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Size
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.BranchEndpoint
import me.rerere.rikkahub.data.model.BranchSwitch
import me.rerere.rikkahub.ui.components.message.chatBubbleShape
import kotlin.uuid.Uuid

/** Unsent drafts stay with their route, in memory, for the lifetime of the chat host. */
internal class ChatBranchDrafts : androidx.lifecycle.ViewModel() {
    private val drafts = mutableMapOf<Uuid, me.rerere.rikkahub.ui.hooks.ChatInputState>()

    fun leave(id: Uuid, input: me.rerere.rikkahub.ui.hooks.ChatInputState) {
        if (!input.isEmpty() || input.isEditing() || input.replyReference != null) drafts[id] = input
        else drafts.remove(id)
    }

    fun take(id: Uuid) = drafts.remove(id)
}

internal class ChatBranchUi(
    val switches: Map<Uuid, BranchSwitch>,
    val slide: () -> Float,
    val switch: (Uuid, BranchEndpoint) -> Unit,
)

internal val LocalChatBranchUi = staticCompositionLocalOf { ChatBranchUi(emptyMap(), { 0f }, { _, _ -> }) }

@Composable
internal fun ChatBranchFrame(
    nodeId: Uuid,
    role: MessageRole,
    bubbleOpacity: Float,
    showControl: Boolean,
    content: @Composable () -> Unit,
) {
    val ui = LocalChatBranchUi.current
    val branch = ui.switches[nodeId]?.takeIf { showControl }
    val user = role == MessageRole.USER
    Box(Modifier.fillMaxWidth().graphicsLayer { translationX = size.width * ui.slide() * if (user) 1f else -1f }) {
        Column(Modifier.fillMaxWidth().testTag("chat.node.$nodeId").absolutePadding(
            left = if (branch != null && !user) 48.dp else 16.dp,
            right = if (branch != null && user) 48.dp else 16.dp,
        )) {
            if (branch != null) Text(
                text = branch.currentTitle.ifBlank { "主线" },
                modifier = Modifier.align(Alignment.End).testTag("chat.branch.title"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            content()
        }
        if (branch != null) {
            val fill = if (user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
            val outline = if (user) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            val shape = chatBubbleShape(role)
            val name = branch.nextTitle.ifBlank { "主线" }
            Canvas(Modifier.align(if (user) androidx.compose.ui.AbsoluteAlignment.TopRight else androidx.compose.ui.AbsoluteAlignment.TopLeft)
                .padding(top = 18.dp).size(48.dp)
                .testTag("chat.branch.switch.$nodeId")
                .semantics { contentDescription = "切换到$name" }
                .clickable(role = Role.Button) { ui.switch(nodeId, branch.next) }) {
                val bubbleWidth = 112.dp.toPx()
                val exposed = 16.dp.toPx()
                val bubble = shape.createOutline(Size(bubbleWidth, size.height - 4.dp.toPx()), layoutDirection, this)
                clipRect {
                    translate(if (user) size.width - exposed else exposed - bubbleWidth, 2.dp.toPx()) {
                        drawOutline(bubble, fill.copy(alpha = bubbleOpacity))
                        drawOutline(bubble, outline.copy(alpha = 0.7f), style = Stroke(
                            width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                        ))
                    }
                }
            }
        }
    }
}
