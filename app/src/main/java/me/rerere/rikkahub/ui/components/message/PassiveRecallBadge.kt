package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.flow.collectLatest
import me.rerere.ai.ui.PassiveRecallUse
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAccessMode
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.memory.RecallInspection
import me.rerere.rikkahub.ui.pages.memory.RecallInspectionResult
import me.rerere.rikkahub.ui.pages.memory.toInspection
import org.koin.compose.koinInject

/** The message contains only actual request references. Never infer a trace from time or query. */
@Composable
internal fun PassiveRecallBadge(uses: List<PassiveRecallUse>, assistant: Assistant?, sourceConversation: String?) {
    val settings = LocalSettings.current
    val live = settings.assistants.firstOrNull { it.id == assistant?.id } ?: return
    if (!live.enableMemory) return
    val repository = koinInject<AtomicMemoryRepository>()
    val database = koinInject<AppDatabase>()
    val memoryId = live.memoryId
    val inspections by produceState<List<RecallInspection>>(emptyList(), uses, memoryId, sourceConversation) {
        database.invalidationTracker.createFlow("memory_atom", "memory_recall_trace", "memory_recall_candidate", "object_reference_edge")
            .collectLatest {
                // Refresh immediately on deletion/reclassification/revocation; don't expose stale text.
                value = emptyList()
                val scopes = repository.recallScopes(memoryId)
                value = uses.groupBy { it.traceId }.mapNotNull { (traceId, references) ->
                    val trace = repository.trace(traceId)?.takeIf {
                        it.memoryId == memoryId && it.mode == MemoryAccessMode.PASSIVE_SURFACE.name &&
                            it.destination == "PASSIVE_SURFACE" && it.injectedTokens > 0 &&
                            (sourceConversation == null || sourceConversation == it.conversationId)
                    } ?: return@mapNotNull null
                    val ids = references.flatMap { it.atomIds }.toSet()
                    val visible = repository.visibleAtomsById(memoryId, ids).associateBy { it.id }
                    val candidates = repository.candidates(traceId).filter { candidate ->
                        candidate.injected && candidate.atomId in ids &&
                            visible[candidate.atomId]?.statement == candidate.statement &&
                            scopes[candidate.atomId]?.let { scope ->
                                trace.conversationId != null && scope == "conversation:${trace.conversationId}"
                            } != false
                    }.map { it.copy(sourceSummary = null) }
                    if (candidates.isEmpty()) null else trace.copy(
                        query = "", injectedContent = candidates.joinToString("\n") { it.statement },
                        injectedTokens = candidates.sumOf { it.tokenCost }, feedback = null,
                    ).toInspection(candidates)
                }
            }
    }
    var opened by remember(uses, memoryId) { mutableStateOf(false) }
    if (inspections.isEmpty()) return
    val count = inspections.flatMap { it.candidates }.map { it.atomId }.distinct().size
    CompactChatActionBadges(
        listOf(ChatActionBadge(ChatActionKind.Memory, false, count, false, false)),
        expanded = opened, onToggle = { opened = !opened },
        modifier = Modifier.testTag("chat.passiveRecall"),
    )
    if (opened) Dialog(onDismissRequest = { opened = false }) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(16.dp)) {
                Text("本次请求实际召回", style = MaterialTheme.typography.titleMedium)
                inspections.forEach { RecallInspectionResult(it, onFeedback = {}) }
                TextButton(onClick = { opened = false }) { Text("关闭") }
            }
        }
    }
}
