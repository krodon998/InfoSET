package me.rerere.rikkahub.data.runtime

import android.content.Context
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.memoryStamp
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

internal class MemoryWork(val run: String) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MemoryWork>
}

/** One process-wide meter, injected into Runtime. No text, credentials or prompts are written. */
class MemoryMeter(context: Context) {
    private val disk = EncryptedSnapshotStore(File(context.noBackupFilesDir, "memory-meter"),
        MemorySpending.serializer(), compress = true)
    private val key = UUID.nameUUIDFromBytes("memory-spending-v1".toByteArray())
    private val lock = Mutex()
    internal val state = MutableStateFlow<MemorySpending?>(null)
    private val active = mutableSetOf<String>()

    private suspend fun change(register: String? = null, block: (MemorySpending) -> MemorySpending) = withContext(Dispatchers.IO) {
        lock.withLock {
            val persisted = state.value ?: try { disk.read(key) }
                catch (_: java.io.FileNotFoundException) { MemorySpending() }
            val old = persisted.recoverInterrupted(active)
            val next = block(old)
            if (next !== persisted) disk.write(key, next)
            if (register != null) active += register
            state.value = next
            next
        }
    }

    internal suspend fun load() = change { it }
    internal suspend fun configure(update: (MemoryLimits) -> MemoryLimits) =
        change { it.copy(limits = update(it.limits.copy(task = it.limits.dailyGoal)).also(MemoryLimits::validate)) }
    internal suspend fun reconcile(id: String, micros: Long) = change {
        check(id !in active) { "请求仍在进行" }
        it.reconcile(id, micros)
    }

    internal suspend fun startRoundAcknowledgingUnknown(ids: Set<String>) = change {
        check(ids.none(active::contains)) { "请求仍在进行" }
        it.startRoundAcknowledgingUnknown(ids, UUID.randomUUID().toString())
    }

    internal suspend fun before(
        task: String, stage: String, model: String, prompt: Int, max: Int,
        pricing: MemoryCostPolicy = MemoryCostPolicy(),
    ): String {
        val id = UUID.randomUUID().toString()
        val work = memoryStamp(currentCoroutineContext()[MemoryWork]?.run ?: task).take(32)
        change(register = id) { old ->
            val day = LocalDate.now()
            val earliest = day.minusDays(30).toString()
            val price = old.limits.prices[model]?.takeIf { it.valid() }
            val row = MemoryCharge(id, day.toString(), work, stage, model,
                price?.let { pricing.reserve(it, prompt, max) }, price, System.currentTimeMillis(), pricing = pricing)
            old.retainSince(earliest).reserve(row)
        }
        return id
    }

    internal suspend fun finish(id: String, usage: TokenUsage?, failed: Boolean,
                                actualModelMismatch: Boolean = false,
                                wireDiagnostic: MemoryWireDiagnostic? = null) = withContext(NonCancellable) {
        change {
            active.remove(id)
            it.finish(id, usage?.promptTokens, usage?.completionTokens, usage?.cachedTokens,
                usage?.reasoningTokens, failed, usage?.cacheWriteTokens,
                usage?.cacheWriteTtlUsage?.ttl30mTokens, usage?.cacheWriteTtlUsage?.ttl12hTokens,
                usage?.serviceTier, usage?.cacheReadReported, usage?.cacheWriteReported, actualModelMismatch,
                wireDiagnostic)
        }
    }

    internal suspend fun bounded(params: TextGenerationParams, provider: ProviderSetting): TextGenerationParams {
        if (!load().limits.anyCeiling) return params
        val max = listOfNotNull(params.maxTokens?.takeIf { it > 0 },
            params.model.maxOutputTokens?.takeIf { it > 0 }).minOrNull() ?: 8192
        val capped = params.enforceOutputTokenCap(provider, max, requireVerifiedTransport = true)
        return capped.copy(customBody = capped.customBody.filterNot { it.key.equals("n", ignoreCase = true) })
    }

    internal fun textInput(messages: List<UIMessage>, params: TextGenerationParams): Int {
        // Use UTF-8 length as a conservative estimate, including tool definitions.
        val count = messages.sumOf { it.parts.toString().toByteArray().size.toLong() + 24L } +
            params.tools.sumOf { it.name.length + it.description.length * 4L +
                it.parameters().toString().toByteArray().size + 128L } + 256L
        return count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
}
