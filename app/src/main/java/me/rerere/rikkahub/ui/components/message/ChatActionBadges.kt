package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import kotlin.math.*

internal enum class ChatActionKind(val label: String) {
    Thinking("思考"), Reading("查看"), Writing("写入／创作"),
    Memory("记忆"), Scheduling("安排时间"), Tool("工具")
}
internal data class ChatActionBadge(
    val kind: ChatActionKind, val secretary: Boolean, val count: Int,
    val active: Boolean, val needsAttention: Boolean,
)

private fun JsonObject?.string(key: String) = (this?.get(key) as? JsonPrimitive)?.contentOrNull

private fun UIMessagePart.Tool.secretaryAction(): Boolean {
    val args = inputAsJson() as? JsonObject
    return toolName == DIRECTORY && args.string("action") in setOf("delegate_read", "delegate_execute") ||
        toolName == "delegate_read" ||
        metadata.string("actor") == "secretary"
}

internal fun classifyChatAction(toolName: String, action: String?): ChatActionKind {
    if (toolName == "delegate_read" || toolName == DIRECTORY && action == "delegate_read") return ChatActionKind.Reading
    if (toolName == DIRECTORY && action in setOf("search", "describe", "catalog")) return ChatActionKind.Reading
    if (toolName.startsWith("memory_")) {
        return if (toolName in setOf("memory_write", "memory_atom_write", "memory_append", "memory_atom_commit", "memory_atom_batch", "memory_str_replace", "memory_delete"))
            ChatActionKind.Writing else ChatActionKind.Memory
    }
    if (toolName in setOf("recent_chats", "conversation_search", "conversation_read", "search_web", "web_search", "web_search_call", "scrape_web", "scrape_webpage", "get_screen_time", "workspace_read_file", "use_skill")) return ChatActionKind.Reading
    if (toolName in setOf("mailbox_write_letter", "workspace_write_file", "workspace_edit_file", "infoset_create_skill", "text_to_speech")) return ChatActionKind.Writing
    if (toolName in setOf("calendar_query", "calendar_create", "get_time_info", "infoset_tasks", "infoset_schedule", "infoset_timer")) return ChatActionKind.Scheduling
    if (toolName in setOf("infoset_reading", "github_project_files", "infoset_diary", "infoset_mailbox", "infoset_habitat", "infoset_moment", "infoset_now")) {
        if (action?.startsWith("read") == true || action?.startsWith("get") == true ||
            action?.startsWith("list") == true || action in setOf("search", "history", "compare", "inspect")) return ChatActionKind.Reading
        if (action?.startsWith("write") == true || action?.startsWith("create") == true ||
            action?.startsWith("update") == true || action?.startsWith("add") == true ||
            action in setOf("reply", "edit", "post", "set_progress")) return ChatActionKind.Writing
    }
    return ChatActionKind.Tool
}

internal fun groupChatActionBadges(steps: List<ThinkingStep>, live: Boolean): List<ChatActionBadge> {
    data class Action(val kind: ChatActionKind, val secretary: Boolean, val active: Boolean, val attention: Boolean)
    val attention = setOf(ToolPhase.Failed, ToolPhase.Denied, ToolPhase.NeedsReview,
        ToolPhase.Pending, ToolPhase.Cancelled, ToolPhase.CancelRequested, ToolPhase.Unfinished)
    val actions = steps.mapNotNull { step ->
        when (step) {
            is ThinkingStep.ReasoningStep -> Action(ChatActionKind.Thinking, step.reasoning.metadata.string("actor") == "secretary",
                live && step.reasoning.finishedAt == null, false)
            is ThinkingStep.ToolStep -> {
                val tool = step.tool
                val effective = tool.forToolDisplay()
                val args = effective.inputAsJson() as? JsonObject
                val line = tool.toolLine(live)
                val target = tool.delegatedExecution()
                val kind = if (target == null) classifyChatAction(effective.toolName, args.string("action"))
                    else classifyChatAction(target.first, target.second.string("action"))
                Action(kind, tool.secretaryAction(),
                    line.phase.active, line.phase in attention)
            }
            is ThinkingStep.ServerToolStep -> {
                val tool = step.tool
                val line = tool.toolLine(live)
                Action(classifyChatAction(tool.toolName, (tool.input as? JsonObject).string("action")),
                    tool.metadata.string("actor") == "secretary", line.phase.active, line.phase in attention)
            }
            is ThinkingStep.NoticeStep -> null
        }
    }
    return actions.groupBy { it.kind to it.secretary }.map { (key, entries) ->
        ChatActionBadge(key.first, key.second, entries.size, entries.any { it.active }, entries.any { it.attention })
    }
}

/** A foldable run attaches to the immediately following text only, not the first
 * text in the message. Approval and interactive cards stay at their actual position. */
internal fun chronologicalBadgeTargets(blocks: List<MessagePartBlock>): Map<Int, Int> =
    blocks.indices.mapNotNull { index ->
        val actions = blocks[index] as? MessagePartBlock.ThinkingBlock ?: return@mapNotNull null
        val destination = blocks.getOrNull(index + 1) as? MessagePartBlock.ContentBlock ?: return@mapNotNull null
        if (destination.part !is UIMessagePart.Text || !actions.steps.all { it.canFoldTool() }) return@mapNotNull null
        index to destination.index
    }.toMap()

@Composable
internal fun CompactChatActionBadges(
    badges: List<ChatActionBadge>, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier,
) {
    if (badges.isEmpty()) return
    val attentionColor = MaterialTheme.colorScheme.error
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val gold = if (muted.red + muted.green + muted.blue < 1.5f) Color(0xff916522) else Color(0xffe5c477)
    Row(
        modifier = modifier.testTag("chat.actionBadges").clickable(onClick = onToggle)
            .semantics { contentDescription = if (expanded) "收起动作回执" else "查看动作回执" },
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val shown = badges.take(4)
        shown.forEach { badge ->
            val ink = if (badge.secretary) muted else gold
            Row(
                Modifier.semantics {
                    contentDescription = (if (badge.secretary) "秘书" else "Aire") + " · " + badge.kind.label +
                        " · ${badge.count} 次" + (if (badge.needsAttention) " · 需查看" else if (badge.active) " · 进行中" else "")
                },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ChatActionGlyph(badge.kind, ink, badge.active)
                if (badge.count > 1) Text(badge.count.toString(), color = ink, style = MaterialTheme.typography.labelSmall)
                if (badge.needsAttention) Text("!", color = attentionColor, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (badges.size > shown.size) Text("+${badges.size-shown.size}", color = if (badges.drop(shown.size).any { it.needsAttention }) attentionColor else muted,
            style = MaterialTheme.typography.labelSmall)
        if (expanded) Text("收起", color = muted, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ChatActionGlyph(kind: ChatActionKind, color: Color, active: Boolean) {
    val env = Infoset.env
    val animate = active && !env.reducedMotion && !env.lowGpu && !env.thermalSevere && env.active
    val progress = if (animate) {
        val transition = rememberInfiniteTransition(label = "Action")
        transition.animateFloat(initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1650, easing = LinearEasing)), label = "Glyph").value
    } else 0f
    Canvas(Modifier.size(19.dp)) {
        val u = size.minDimension / 24f
        val stroke = 1.45f*u
        fun point(x: Float, y: Float) = Offset(x*u, y*u)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, point(x1,y1), point(x2,y2), strokeWidth=stroke, cap=StrokeCap.Round)
        fun outline(p: Path) = drawPath(p, color, style=Stroke(stroke, cap=StrokeCap.Round))
        when (kind) {
            ChatActionKind.Thinking -> {
                outline(Path().apply {
                    moveTo(12*u, 19*u); cubicTo(5*u, 21*u, 3*u, 16*u, 5*u, 13*u)
                    cubicTo(1*u,9*u,7*u,4*u,10*u,7*u); quadraticTo(12*u,2*u,14*u,7*u)
                    cubicTo(21*u,3*u,24*u,12*u,19*u,13*u); cubicTo(22*u,18*u,16*u,21*u,12*u,19*u); close()
                }); line(12f,8f,12f,18f)
                if (animate) repeat(3) { i ->
                    val t = (progress+i/3f)%1f
                    drawCircle(color, (1f-t*.6f)*u, point(10f+i*3f, 6f-5f*t), alpha=1f-t)
                }
            }
            ChatActionKind.Reading -> {
                val blink = if (animate && progress > .72f) max(.12f,abs(progress-.86f)/.14f) else 1f
                scale(1f,blink, pivot=center) {
                    outline(Path().apply {
                        moveTo(2*u,12*u); quadraticTo(12*u,1*u,22*u,12*u)
                        quadraticTo(12*u,23*u,2*u,12*u); close()
                    })
                    drawCircle(color, 3.1f*u, center, style=Stroke(stroke))
                }
            }
            ChatActionKind.Writing -> {
                val shift = if (animate) 2f*sin(progress*2f*PI.toFloat()) else 0f
                translate(shift*u,0f) {
                    outline(Path().apply {
                        moveTo(5*u,19*u); lineTo(7*u,13*u); lineTo(17*u,3*u)
                        lineTo(21*u,7*u); lineTo(11*u,17*u); close()
                    })
                }
                line(3f,21f,if(animate) 3f+17f*progress else 20f,21f)
            }
            ChatActionKind.Memory -> {
                val swell = if (animate) 1f+.12f*sin(progress*2f*PI.toFloat()) else 1f
                rotate(if(animate) progress*90f else 0f, center) {
                    scale(swell,swell,pivot=center) {
                        outline(Path().apply {
                            moveTo(12*u,2*u); quadraticTo(13.7f*u,10.3f*u,22*u,12*u)
                            quadraticTo(13.7f*u,13.7f*u,12*u,22*u)
                            quadraticTo(10.3f*u,13.7f*u,2*u,12*u)
                            quadraticTo(10.3f*u,10.3f*u,12*u,2*u); close()
                        })
                    }
                }
            }
            ChatActionKind.Scheduling -> {
                drawCircle(color, 9f*u, center, style=Stroke(stroke))
                rotate(if(animate) progress*360f else 0f, center) {
                    line(12f,12f,12f,6f); line(12f,12f,17f,14f)
                }
            }
            ChatActionKind.Tool -> {
                rotate(if(animate) 15f*sin(progress*2f*PI.toFloat()) else 0f, center) {
                    outline(Path().apply {
                        moveTo(19*u,3*u); quadraticTo(12*u,0*u,11*u,9*u)
                        lineTo(3*u,17*u); quadraticTo(2*u,22*u,7*u,21*u)
                        lineTo(15*u,13*u); quadraticTo(23*u,13*u,22*u,6*u)
                        lineTo(17*u,10*u); lineTo(14*u,7*u); close()
                    })
                }
            }
        }
    }
}
