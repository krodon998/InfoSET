package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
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
    val active: Boolean, val needsAttention: Boolean, val failed: Boolean = false,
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
    data class Action(val kind: ChatActionKind, val secretary: Boolean, val active: Boolean, val attention: Boolean, val failed: Boolean = false)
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
                    line.phase.active, line.phase in attention, line.phase == ToolPhase.Failed || line.phase == ToolPhase.Denied)
            }
            is ThinkingStep.ServerToolStep -> {
                val tool = step.tool
                val line = tool.toolLine(live)
                Action(classifyChatAction(tool.toolName, (tool.input as? JsonObject).string("action")),
                    tool.metadata.string("actor") == "secretary", line.phase.active, line.phase in attention, line.phase == ToolPhase.Failed || line.phase == ToolPhase.Denied)
            }
            is ThinkingStep.NoticeStep -> null
        }
    }
    // Only neighbours may coalesce: read → write → read must never become read ×2 → write.
    return buildList<ChatActionBadge> {
        for (action in actions) {
            val last = lastOrNull()
            if (last != null && last.kind == action.kind && last.secretary == action.secretary) {
                this[lastIndex] = last.copy(count = last.count + 1, active = last.active || action.active,
                    needsAttention = last.needsAttention || action.attention, failed = last.failed || action.failed)
            } else add(ChatActionBadge(action.kind, action.secretary, 1, action.active, action.attention, action.failed))
        }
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
private fun actionInk(secretary: Boolean): Color {
    val palette = MaterialTheme.colorScheme
    if (secretary) return palette.onSurfaceVariant
    return if (palette.surface.luminance() < .45f) Color(0xffdcc18d) else Color(0xff765724)
}

@Composable
internal fun OpenActionGlyph(step: ThinkingStep, live: Boolean) {
    val badge = remember(step, live) { groupChatActionBadges(listOf(step), live).single() }
    ChatActionGlyph(badge.kind, actionInk(badge.secretary), badge.active)
}

@Composable
internal fun CompactChatActionBadges(
    badges: List<ChatActionBadge>, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier,
) {
    if (badges.isEmpty()) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val warn = MaterialTheme.colorScheme.error
    val description = if (expanded) "收起动作回执" else "查看动作回执"
    val env = Infoset.env
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val focused by touches.collectIsFocusedAsState()
    val pressure = animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = if (still) snap() else spring(dampingRatio = .78f, stiffness = 440f),
        label = "Receipt touch",
    )
    val light = MaterialTheme.colorScheme.primary
    Row(
        // A compact stamp is not a separate glass button. Keep the ordinary
        // click recognizer (including focus, cancellation and minimum touch
        // target), but give just this control its own optical response.
        modifier = modifier.testTag("chat.actionBadges")
            .clickable(interactionSource = touches, indication = null,
                role = Role.Button, onClickLabel = description, onClick = onToggle)
            .semantics { contentDescription = description; stateDescription = if (expanded) "已展开" else "已收起" }
            // Reserve one unpainted chat line, comparable to a single-line
            // bubble; the 16dp pictograms remain centered instead of clinging
            // to the edge of the text below.
            .widthIn(min = 48.dp).heightIn(min = 36.dp)
            .drawWithContent {
                val depth = pressure.value.coerceIn(-.08f, 1f)
                val amount = depth.coerceAtLeast(0f)
                val glow = max(amount * .17f, if (focused) .22f else 0f)
                if (glow > .001f && size.minDimension > 0f) {
                    // A rimless, feathered pool of light behind the glyphs.
                    // It fades to zero before reaching the touch bounds;
                    // counters and labels are never overpainted or clipped.
                    val radius = size.height * .49f
                    scale(scaleX = size.width / size.height, scaleY = 1f, pivot = center) {
                        drawCircle(
                            Brush.radialGradient(listOf(light.copy(alpha = glow), Color.Transparent),
                                center = center, radius = radius),
                            radius = radius,
                        )
                    }
                }
                val lift = if (still) 1f else 1f - .025f * depth
                scale(scale = lift, pivot = center) { this@drawWithContent.drawContent() }
            }
            .padding(horizontal = 7.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val shown = badges.take(4)
        shown.forEach { badge ->
            val ink = actionInk(badge.secretary)
            Row(
                Modifier.semantics {
                    contentDescription = (if (badge.secretary) "秘书" else "Aire") + " · " + badge.kind.label +
                        " · ${badge.count} 次" + (if (badge.failed) " · 失败或被拒绝" else if (badge.needsAttention) " · 需查看" else "") +
                        (if (badge.active) " · 进行中" else "")
                },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                ChatActionGlyph(badge.kind, ink, badge.active)
                if (badge.count > 1) Text(badge.count.toString(), color = ink,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), maxLines = 1)
                if (badge.needsAttention) Canvas(Modifier.size(6.dp)) {
                    val r = size.width * .28f
                    if (badge.failed) {
                        val d = Offset(r, r)
                        drawLine(warn, center - d, center + d, 1.dp.toPx(), StrokeCap.Round)
                        drawLine(warn, center + Offset(-r, r), center + Offset(r, -r), 1.dp.toPx(), StrokeCap.Round)
                    } else drawCircle(warn, r, style = Stroke(width = 1.dp.toPx()))
                }
            }
        }
        val rest = badges.drop(shown.size)
        if (rest.isNotEmpty()) Text("+${rest.sumOf { it.count }}", color = if (rest.any { it.needsAttention }) warn else muted,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp))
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
    Canvas(Modifier.size(16.dp)) {
        val u = size.minDimension / 24f
        val stroke = 1.65f*u
        fun point(x: Float, y: Float) = Offset(x*u, y*u)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, point(x1,y1), point(x2,y2), strokeWidth=stroke, cap=StrokeCap.Round)
        fun outline(p: Path) = drawPath(p, color, style=Stroke(stroke, cap=StrokeCap.Round))
        when (kind) {
            ChatActionKind.Thinking -> {
                outline(Path().apply {
                    moveTo(12*u, 7*u); cubicTo(10*u, 2*u, 6*u, 5*u, 6*u, 8*u)
                    cubicTo(2*u,9*u,2*u,13*u,4*u,15*u); cubicTo(3*u,20*u,10*u,22*u,12*u,18*u)
                    cubicTo(15*u,22*u,21*u,19*u,20*u,15*u); cubicTo(23*u,12*u,21*u,8*u,18*u,8*u)
                    cubicTo(18*u,4*u,14*u,3*u,12*u,7*u); close()
                }); line(12f,7f,12f,17.5f)
                outline(Path().apply { moveTo(6*u,12*u); quadraticTo(9*u,12*u,9*u,15*u)
                    moveTo(17*u,11*u); quadraticTo(15*u,11*u,15*u,13*u) })
                if (animate) repeat(3) { i ->
                    val t = (progress+i/3f)%1f
                    drawCircle(color, (1f-t*.6f)*u, point(10f+i*3f, 6f-5f*t), alpha=1f-t)
                }
            }
            ChatActionKind.Reading -> {
                val blink = if (animate && progress > .72f) max(.12f,abs(progress-.86f)/.14f) else 1f
                scale(1f,blink, pivot=center) {
                    outline(Path().apply {
                        moveTo(2*u,12*u); cubicTo(7*u,5*u,16*u,4*u,22*u,12*u)
                        cubicTo(17*u,19*u,8*u,20*u,2*u,12*u); close()
                    })
                    drawCircle(color, 2.3f*u, center)
                }
            }
            ChatActionKind.Writing -> {
                val shift = if (animate) 2f*sin(progress*2f*PI.toFloat()) else 0f
                translate(shift*u,0f) {
                    outline(Path().apply {
                        moveTo(4*u,19*u); lineTo(7*u,13*u); lineTo(16.7f*u,3.3f*u)
                        quadraticTo(18*u,2*u,19.5f*u,3.5f*u); quadraticTo(21*u,5*u,19.7f*u,6.3f*u)
                        lineTo(10*u,16*u); close()
                    })
                }
                line(10f,20f,if(animate) 10f+10f*progress else 20f,20f)
            }
            ChatActionKind.Memory -> {
                val swell = if (animate) 1f+.08f*sin(progress*2f*PI.toFloat()) else 1f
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
                drawCircle(color, 8.3f*u, center, style=Stroke(stroke))
                rotate(if(animate) progress*360f else 0f, center) {
                    line(12f,12f,12f,6f); line(12f,12f,17f,14f)
                }
            }
            ChatActionKind.Tool -> {
                rotate(if(animate) 15f*sin(progress*2f*PI.toFloat()) else 0f, center) {
                    outline(Path().apply {
                        moveTo(19*u,4*u); cubicTo(14*u,2*u,10*u,6*u,11.6f*u,10.7f*u)
                        lineTo(4.8f*u,17.5f*u); quadraticTo(2.9f*u,20*u,5.5f*u,21*u)
                        quadraticTo(6.8f*u,21.4f*u,8*u,20*u); lineTo(14.8f*u,13.2f*u)
                        cubicTo(19*u,14.5f*u,22.7f*u,10.9f*u,21*u,6.5f*u)
                        lineTo(17.5f*u,10*u); lineTo(15*u,7.6f*u); close()
                    })
                }
            }
        }
    }
}
