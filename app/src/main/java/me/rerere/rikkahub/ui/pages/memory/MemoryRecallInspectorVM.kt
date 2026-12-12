package me.rerere.rikkahub.ui.pages.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.model.MemoryAccessMode
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryRecallCandidate
import me.rerere.rikkahub.data.model.MemoryRecallFeedback
import me.rerere.rikkahub.data.model.MemoryRecallResult
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository

data class RecallInspectionCandidate(
    val rank: Int,
    val statement: String,
    val sourceSummary: String?,
    val totalScore: Double,
    val lexicalScore: Double,
    val activationScore: Double,
    val importanceScore: Double,
    val relationScore: Double,
    val stateAtSelection: MemoryAtomState?,
    val filteredReason: String?,
    val injected: Boolean,
    val tokenCost: Int,
)

data class RecallInspection(
    val traceId: String,
    val query: String,
    val createdAt: Long,
    val tokenBudget: Int,
    val injectedContent: String,
    val injectedTokens: Int,
    val destination: String,
    val mode: MemoryAccessMode,
    val feedback: String?,
    val candidates: List<RecallInspectionCandidate>,
) {
    val canFeedback: Boolean
        get() = mode != MemoryAccessMode.SIMULATION && mode != MemoryAccessMode.PASSIVE_SURFACE
}

class MemoryRecallInspectorVM(
    private val memoryId: String,
    private val repository: AtomicMemoryRepository,
) : ViewModel() {
    val recentTraces = repository.observeRecentTraces(memoryId)

    private val _inspection = MutableStateFlow<RecallInspection?>(null)
    val inspection = _inspection.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running = _running.asStateFlow()

    fun simulate(query: String, tokenBudget: Int = 4_000) {
        if (query.isBlank() || _running.value) return
        viewModelScope.launch {
            _running.value = true
            try {
                _inspection.value = repository.simulate(
                    memoryId = memoryId,
                    query = query,
                    tokenBudget = tokenBudget,
                ).toInspection()
            } finally {
                _running.value = false
            }
        }
    }

    fun inspect(trace: MemoryRecallTraceEntity) {
        viewModelScope.launch {
            _inspection.value = trace.toInspection(repository.candidates(trace.id))
        }
    }

    fun feedback(feedback: MemoryRecallFeedback) {
        val selected = _inspection.value?.takeIf { it.canFeedback } ?: return
        viewModelScope.launch {
            repository.recordFeedback(selected.traceId, feedback)
            _inspection.value = _inspection.value?.copy(feedback = feedback.name)
        }
    }
}

private fun MemoryRecallResult.toInspection() = RecallInspection(
    traceId = traceId,
    query = query,
    createdAt = createdAt,
    tokenBudget = tokenBudget,
    injectedContent = injectedContent,
    injectedTokens = injectedTokens,
    destination = destination,
    mode = mode,
    feedback = null,
    candidates = candidates.map(MemoryRecallCandidate::toInspectionCandidate),
)

private fun MemoryRecallTraceEntity.toInspection(
    candidates: List<MemoryRecallCandidateEntity>,
) = RecallInspection(
    traceId = id,
    query = query,
    createdAt = createdAt,
    tokenBudget = tokenBudget,
    injectedContent = injectedContent,
    injectedTokens = injectedTokens,
    destination = destination,
    mode = runCatching { MemoryAccessMode.valueOf(mode) }.getOrDefault(MemoryAccessMode.LEGACY_RECALL),
    feedback = feedback,
    candidates = candidates.map(MemoryRecallCandidateEntity::toInspectionCandidate),
)

private fun MemoryRecallCandidate.toInspectionCandidate() = RecallInspectionCandidate(
    rank = rank,
    statement = atom.statement,
    sourceSummary = atom.sourceSummary,
    totalScore = totalScore,
    lexicalScore = lexicalScore,
    activationScore = activationScore,
    importanceScore = importanceScore,
    relationScore = relationScore,
    stateAtSelection = stateAtSelection,
    filteredReason = filteredReason?.name,
    injected = injected,
    tokenCost = tokenCost,
)

private fun MemoryRecallCandidateEntity.toInspectionCandidate() = RecallInspectionCandidate(
    rank = rank,
    statement = statement,
    sourceSummary = sourceSummary,
    totalScore = totalScore,
    lexicalScore = lexicalScore,
    activationScore = activationScore,
    importanceScore = importanceScore,
    relationScore = relationScore ?: 0.0,
    stateAtSelection = stateAtSelection?.let { value ->
        runCatching { MemoryAtomState.valueOf(value) }.getOrNull()
    },
    filteredReason = filteredReason,
    injected = injected,
    tokenCost = tokenCost,
)
