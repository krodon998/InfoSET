package me.rerere.rikkahub.data.runtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.StreamChunk
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.ai.tools.findForbiddenMemoryContent
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.repository.memoryId

internal fun manualLedgerTaskKeys(owner: String, activeGalaxies: Iterable<String>): Set<String> {
    fun ledger(path: String) = "ledger/$owner/$path"
    return buildSet {
        add(ledger(me.rerere.rikkahub.data.ai.MEMORY_TOTAL_PATH))
        add(ledger(me.rerere.rikkahub.data.ai.MEMORY_DECISION_PATH))
        activeGalaxies.forEach { add(ledger(me.rerere.rikkahub.data.ai.galaxyLedgerPath(it))) }
    }
}

internal data class MemoryWorkKey(val owner: String, val library: String, val task: String)
internal data class MemoryWorkText(val role: String, val body: String, val clipped: Boolean)
internal enum class MemoryWorkPhase { REQUEST, STREAMING, RESPONSE, FAILED }
internal data class MemoryWorkSnapshot(
    val key: MemoryWorkKey,
    val attempt: String,
    val stage: String,
    val model: String,
    val request: List<MemoryWorkText>,
    val response: String = "",
    val responseClipped: Boolean = false,
    val phase: MemoryWorkPhase = MemoryWorkPhase.REQUEST,
    val streaming: Boolean,
    val updatedAt: Long,
)
internal data class MemoryWorkLease(val key: MemoryWorkKey, val attempt: String)

/** Bounded process-local view of real, already-approved memory dispatch values.
 * Never persisted, exported, replayed into narration, or used as a work-state authority. */
internal object MemoryWorkObserver {
    private const val LIMIT = 16000
    private const val RESPONSE_LIMIT = 12000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val store = MutableStateFlow<Map<MemoryWorkKey, MemoryWorkSnapshot>>(emptyMap())
    val snapshots = store.asStateFlow()
    private val sensitive = Regex("(?i)\\b(?:bearer\\s+[a-z0-9._-]{12,}|sk-[a-z0-9_-]{12,}|(?:access[_ -]?token|api[_ -]?key|password)\\s*[:=]\\s*[\\w.-]{8,})")

    fun authorised(settings: Settings, key: MemoryWorkKey): Boolean =
        settings.assistantId.toString() == key.owner && settings.assistants.any {
            it.id.toString() == key.owner && it.memoryId == key.library && it.enableMemory &&
                it.atomizationModelEnabled && !it.isSecretary
        }

    private fun safe(body: String): String =
        if (sensitive.containsMatchIn(body) || findForbiddenMemoryContent(body) != null)
            "[本机已隐藏凭证或识别号码]" else body

    private fun preview(input: List<UIMessage>): List<MemoryWorkText> {
        var remaining = LIMIT
        return input.takeLast(24).mapNotNull { message ->
            if (remaining <= 0) return@mapNotNull null
            val text = message.parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
            if (text.isBlank()) return@mapNotNull null
            val body = safe(text.take(remaining))
            val clipped = text.length > remaining
            remaining -= body.length
            MemoryWorkText(message.role.name, body, clipped)
        }
    }

    fun begin(settings: Settings, tag: UsageTag, attempt: String, stage: String, model: String,
        input: List<UIMessage>, streaming: Boolean): MemoryWorkLease? {
        if (tag.source != UsageSource.MEMORY) return null
        val task = tag.memoryTask?.takeIf(String::isNotBlank) ?: return null
        val owner = tag.assistantId?.toString() ?: return null
        val library = settings.assistants.firstOrNull { it.id.toString() == owner }?.memoryId ?: return null
        val key = MemoryWorkKey(owner, library, task)
        if (!authorised(settings, key)) return null
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val rows = store.value.filter { (k, row) -> authorised(settings, k) &&
                (row.phase == MemoryWorkPhase.REQUEST || row.phase == MemoryWorkPhase.STREAMING || now - row.updatedAt < 120_000) }
            store.value = rows.entries.sortedByDescending { it.value.updatedAt }.take(11)
                .associate { it.key to it.value } + (key to MemoryWorkSnapshot(
                    key, attempt, stage, model, preview(input), streaming = streaming, updatedAt = now,
                ))
        }
        return MemoryWorkLease(key, attempt)
    }

    private fun modify(lease: MemoryWorkLease?, settings: Settings, transform: (MemoryWorkSnapshot) -> MemoryWorkSnapshot) {
        if (lease == null) return
        synchronized(lock) {
            val row = store.value[lease.key] ?: return
            if (row.attempt != lease.attempt) return
            if (!authorised(settings, lease.key)) {
                store.value = store.value - lease.key
                return
            }
            store.value = store.value + (lease.key to transform(row).copy(updatedAt = System.currentTimeMillis()))
        }
    }

    fun delta(lease: MemoryWorkLease?, settings: Settings, chunk: StreamChunk) {
        if (chunk !is StreamChunk.TextDelta) return
        modify(lease, settings) { row ->
            val text = row.response + chunk.text
            row.copy(response = safe(text.take(RESPONSE_LIMIT)), responseClipped = row.responseClipped ||
                text.length > RESPONSE_LIMIT, phase = MemoryWorkPhase.STREAMING)
        }
    }

    fun finish(lease: MemoryWorkLease?, settings: Settings, message: UIMessage? = null, failed: Boolean = false) {
        modify(lease, settings) { row ->
            val text = message?.parts?.filterIsInstance<UIMessagePart.Text>()?.joinToString("\n") { it.text }
            row.copy(response = text?.let { safe(it.take(RESPONSE_LIMIT)) } ?: row.response,
                responseClipped = text?.let { it.length > RESPONSE_LIMIT } ?: row.responseClipped,
                phase = if (failed) MemoryWorkPhase.FAILED else MemoryWorkPhase.RESPONSE)
        }
        if (lease != null) scope.launch {
            delay(120_000)
            synchronized(lock) {
                val row = store.value[lease.key]
                if (row?.attempt == lease.attempt) store.value = store.value - lease.key
            }
        }
    }

    fun current(rows: Map<MemoryWorkKey, MemoryWorkSnapshot>, settings: Settings,
        owner: String, library: String, tasks: Set<String>): MemoryWorkSnapshot? {
        val selected = rows.values.filter {
            it.key.owner == owner && it.key.library == library && it.key.task in tasks && authorised(settings, it.key)
        }
        val live = selected.filter { it.phase == MemoryWorkPhase.REQUEST || it.phase == MemoryWorkPhase.STREAMING }
        return if (live.isNotEmpty()) live.singleOrNull() else selected.maxByOrNull { it.updatedAt }
    }
}
