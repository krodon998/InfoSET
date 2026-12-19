package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.ContextBlockSnapshot
import me.rerere.rikkahub.data.model.ProjectContext
import kotlin.uuid.Uuid

/** Current source and previous transport must remain distinguishable after a settings edit. */
internal data class ContextPreview(
    val conversation: Uuid? = null,
    val project: ProjectContext? = null,
    val blocks: List<ContextBlockSnapshot> = emptyList(),
) {
    val projectText: String by lazy {
        if (conversation == null || project == null) "" else
            project.projectItems(conversation.toString()).flatMap { it.messages }.joinToString("\n") { it.toText() }
    }

    fun report(slot: ContextSlot, details: Boolean = false): String {
        if (conversation == null) return "尚未选中当前助手的会话"
        if (blocks.isEmpty()) return "此会话暂无聊天请求快照"
        val layer = blocks.firstOrNull { block -> block.items.any { it.slotId == slot.id } }
            ?: blocks.firstOrNull { it.kind == slot.sourceType.defaultLayerKind().name }
            ?: return "上次请求未包含该层"
        val rows = layer.items.filter { it.slotId == slot.id ||
            (it.slotId == null && slot.managedBy == ContextSlotManager.SYSTEM) }
        val dropped = layer.droppedCandidates.filter {
            slot.managedBy == ContextSlotManager.SYSTEM || it.id == "context-slot:${slot.id}" ||
                it.id == slot.id.replace("prompt-injection:", "project-injection:")
        }
        val mapped = rows.filter { it.providerTarget != null }
        val status = when {
            !layer.enabled -> "未启用或未激活"
            rows.isEmpty() -> "未选入"
            mapped.isEmpty() -> "无投影目标"
            else -> "选入 ${mapped.size} 项 · 约 ${mapped.sumOf { it.estimatedTokens }} token"
        }
        return buildString {
            append("上次 CHAT · $status")
            if (dropped.isNotEmpty()) append(" · 舍弃 ${dropped.size}")
            if (!details) return@buildString
            append("\n来源 ${layer.source} · 层预算 ${layer.tokenBudget?.toString() ?: "随总预算"}")
            if (layer.selectionReason.isNotBlank()) append("\n${layer.selectionReason}")
            for (item in rows) {
                append("\n\n${item.source} · ${item.mappedRole.orEmpty()} → ${item.providerTarget ?: "未映射"}")
                append("\n${item.insertionPoint ?: "层顺序 ${layer.insertionOrder}"} · ${item.estimatedTokens} token")
                if (item.depth > 0) append(" · 深度 ${item.depth}")
                item.scope?.let { append("\n作用域 $it") }
                if (item.providerTarget?.contains("degraded", ignoreCase = true) == true) append(" · 已降级")
                if (item.content.isNotBlank()) append("\n${item.content}")
            }
            dropped.groupingBy { it.reason }.eachCount().forEach { (reason, count) ->
                append("\n舍弃 $count · $reason")
            }
        }
    }
}
